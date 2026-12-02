package com.nemaz.school.idcards;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.attendance.QrTestSupport;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;
import com.nemaz.school.idcards.application.IdCardRetention;
import com.nemaz.school.support.IdCardsSwitch;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;
import com.nemaz.school.tenancy.application.PlatformConfigurationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The ID cards module's part of the M21a checklist: the data-subject hook (a person's own cards in an export, never a credential or
 * somebody else's card; an erasure ends the cards and their credentials and leaves a school under a legal hold alone) and the
 * retention purge (off until governance switches it on, past each school's own period, never a live card, never a held person or school).
 */
@IntegrationTest
class IdCardGovernanceTest extends QrTestSupport {

	@Autowired
	PlatformConfigurationService configuration;

	@Autowired
	List<PersonalDataHook> hooks;

	@Autowired
	IdCardRetention retention;

	@Autowired
	SettingsService settings;

	@Autowired
	CacheManager caches;

	private final List<UUID> holds = new java.util.ArrayList<>();

	@AfterEach
	void restore() {
		try {
			this.settings.clear("governance.retention.enabled", SettingScope.platform(), this.personas.platformAdmin().userId());
		}
		catch (RuntimeException ex) {
			// not set
		}
		this.caches.getCache("school-configuration").clear();
		this.holds.forEach((id) -> this.jdbc.update(
				"update legal_holds set released_at = greatest(now(), placed_at), released_by = placed_by where id = ? and released_at is null", id));
		this.jdbc.update("delete from retention_policies where scope_type = 'SCHOOL' and data_category = 'ID_CARDS'");
	}

	private PersonalDataHook hook() {
		return this.hooks.stream().filter((h) -> h.module().equals("idcards")).findFirst().orElseThrow();
	}

	private Setup school(String label) throws Exception {
		Setup s = setup(label);
		IdCardsSwitch.on(this.jdbc, this.configuration, this.personas, s.schoolId());
		methods(s, ALL_METHODS.toArray(String[]::new));
		atNoon();
		call(HttpMethod.POST, s.api() + "/id-card-templates", s.admin(), Map.of("name", "Pupil card"), 201);
		return s;
	}

	private String issue(Setup s, UUID student, String path) throws Exception {
		return call(HttpMethod.POST, s.api() + "/students/" + student + "/id-cards" + path, s.admin(), null, 201).get("qrPayload").asString();
	}

	@Test
	void anExportHoldsThePersonsOwnCardsOnly() throws Exception {
		Setup s = school("Card export school");
		String token = issue(s, s.s1(), "");
		issue(s, s.s2(), "");
		issue(s, s.s1(), "/reissue");
		ExportSection export = hook().export(new DataSubject(s.s1()));
		assertThat(export.module()).isEqualTo("idcards");
		@SuppressWarnings("unchecked")
		List<Map<String, Object>> cards = (List<Map<String, Object>>) export.data().get("cards");
		assertThat(cards).hasSize(2);
		assertThat(cards).extracting((c) -> c.get("status")).containsExactly("REPLACED", "ACTIVE");
		assertThat(cards.getFirst()).containsKeys("id", "schoolId", "kind", "cardNumber", "issuedAt", "validUntil", "endedAt", "endedReason");
		String text = export.data().toString();
		assertThat(text).doesNotContain(token).doesNotContain(s.s2().toString()).doesNotContain("credential").doesNotContain("token");
		assertThat(hook().export(new DataSubject(s.s3())).isEmpty()).isTrue();
	}

	@Test
	void anErasureEndsTheCardsAndTheirCredentialsAndLeavesAHeldSchoolAlone() throws Exception {
		Setup s = school("Card erase school");
		String token = issue(s, s.s1(), "");
		String other = issue(s, s.s2(), "");
		ErasureResult result = hook().erase(new ErasureContext(UUID.randomUUID(), s.s1(), s.s1(), Set.of()));
		assertThat(result.outcome()).isEqualTo(ErasureResult.Outcome.ERASED);
		assertThat(count("select count(*) from id_cards where student_id = ?", s.s1())).isZero();
		assertThat(count("select count(*) from attendance_credentials where student_id = ? and revoked_at is null", s.s1())).isZero();
		assertThat(scan(s, s.lead(), token, 409).get("result").asString()).isEqualTo("REJECTED_REVOKED");
		// the credential row stays (revoked) without its card link; a classmate's card is untouched
		assertThat(this.jdbc.queryForObject("select id_card_id is null from attendance_credentials where student_id = ?", Boolean.class, s.s1())).isTrue();
		assertThat(scan(s, s.lead(), other, 200).get("result").asString()).isEqualTo("ACCEPTED");
		assertThat(count("select count(*) from id_cards where student_id = ?", s.s2())).isEqualTo(1);
		// idempotent: a second run finds nothing
		assertThat(hook().erase(new ErasureContext(UUID.randomUUID(), s.s1(), s.s1(), Set.of())).outcome()).isEqualTo(ErasureResult.Outcome.NOTHING_HELD);
		// a school under a legal hold keeps its cards
		ErasureResult held = hook().erase(new ErasureContext(UUID.randomUUID(), s.s2(), s.s2(), Set.of(s.schoolId())));
		assertThat(held.outcome()).isEqualTo(ErasureResult.Outcome.RETAINED);
		assertThat(held.retained()).containsExactly(RetainedReason.LEGAL_HOLD);
		assertThat(count("select count(*) from id_cards where student_id = ?", s.s2())).isEqualTo(1);
		assertThat(count("select count(*) from attendance_credentials where student_id = ? and revoked_at is null", s.s2())).isEqualTo(1);
	}

	private UUID oldCard(Setup s, UUID student, String status, int endedDaysAgo, Integer validUntilDaysAgo) {
		UUID template = this.jdbc.queryForObject("select id from id_card_templates where school_id = ? limit 1", UUID.class, s.schoolId());
		UUID id = Ids.newId();
		Instant ended = Instant.now().minus(Duration.ofDays(endedDaysAgo));
		this.jdbc.update("""
				insert into id_cards (id, school_id, subject_type, student_id, template_id, card_no, status, issued_by, issued_at, valid_until, revoked_at,
				                      revoked_reason)
				values (?, ?, 'STUDENT', ?, ?, ?, ?, ?, ?, cast(? as date), ?, ?)""", id, s.schoolId(), student, template, "OLD-" + id.toString().substring(24), status,
				s.admin().userId(), Timestamp.from(ended.minus(Duration.ofDays(30))),
				(validUntilDaysAgo != null) ? java.time.LocalDate.now().minusDays(validUntilDaysAgo).toString() : null,
				"REVOKED".equals(status) || "REPLACED".equals(status) ? Timestamp.from(ended) : null,
				"REVOKED".equals(status) || "REPLACED".equals(status) ? "LOST" : null);
		return id;
	}

	private boolean exists(UUID card) {
		return count("select count(*) from id_cards where id = ?", card) == 1;
	}

	@Test
	void retentionRemovesEndedCardsPastThePolicyOnlyWhenSwitchedOnAndNeverForAHeldPersonOrSchool() throws Exception {
		Setup s = school("Card retention school");
		Setup heldSchool = school("Card retention held school");
		UUID revokedOld = oldCard(s, s.s1(), "REVOKED", 90, null);
		UUID replacedRecent = oldCard(s, s.s1(), "REPLACED", 5, null);
		UUID expiredOld = oldCard(s, s.s2(), "ACTIVE", 100, 90);
		UUID expiredRecent = oldCard(s, s.s3(), "ACTIVE", 10, 3);
		UUID liveFarFuture = oldCard(s, this.personas.newStudent(s.schoolId(), "Retention live"), "ACTIVE", 0, -300);
		UUID heldPerson = oldCard(s, this.personas.newStudent(s.schoolId(), "Retention held"), "REVOKED", 90, null);
		UUID inHeldSchool = oldCard(heldSchool, heldSchool.s1(), "REVOKED", 90, null);
		this.jdbc.update("insert into retention_policies (scope_type, school_id, data_category, retention_days, action) values ('SCHOOL', ?, 'ID_CARDS', 30, 'DELETE')", s.schoolId());
		this.jdbc.update("insert into retention_policies (scope_type, school_id, data_category, retention_days, action) values ('SCHOOL', ?, 'ID_CARDS', 30, 'DELETE')", heldSchool.schoolId());
		UUID heldStudent = this.jdbc.queryForObject("select student_id from id_cards where id = ?", UUID.class, heldPerson);
		hold("USER", heldStudent);
		hold("SCHOOL", heldSchool.schoolId());

		// switched off: nothing happens
		assertThat(this.retention.purgeExpired()).isZero();
		assertThat(exists(revokedOld)).isTrue();

		this.settings.set("governance.retention.enabled", SettingScope.platform(), this.json.valueToTree(true), this.personas.platformAdmin().userId());
		this.caches.getCache("school-configuration").clear();
		assertThat(this.retention.purgeExpired()).isEqualTo(2);
		assertThat(exists(revokedOld)).isFalse();
		assertThat(exists(expiredOld)).isFalse();
		assertThat(exists(replacedRecent)).isTrue();
		assertThat(exists(expiredRecent)).isTrue();
		assertThat(exists(liveFarFuture)).isTrue();
		assertThat(exists(heldPerson)).isTrue();
		assertThat(exists(inHeldSchool)).isTrue();
		// idempotent
		assertThat(this.retention.purgeExpired()).isZero();
		// the platform default (placeholder, long) applies to a school without its own policy
		assertThat(this.retention.categories()).containsOnlyKeys("ID_CARDS");
		assertThat(this.jdbc.queryForObject("select retention_days from retention_policies where scope_type = 'PLATFORM' and data_category = 'ID_CARDS'", Integer.class))
			.isGreaterThan(365);
	}

	private void hold(String type, UUID target) {
		UUID id = Ids.newId();
		this.jdbc.update("insert into legal_holds (id, target_type, target_id, reason_code, placed_by, placed_at) values (?, ?, ?, 'LITIGATION', ?, now())", id, type,
				target, this.personas.platformAdmin().userId());
		this.holds.add(id);
	}

}
