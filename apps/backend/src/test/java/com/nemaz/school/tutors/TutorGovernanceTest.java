package com.nemaz.school.tutors;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tutors.application.TutorRetention;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * M21a rules for the tutors module: the export holds only the person's own tutor data (never a reviewer's note or identity, never
 * another tutor), erasure leaves nothing of a tutor (a suspended tutor's records are kept for an operator) and the retention of
 * rejected requests respects the switch, the period and legal holds.
 */
@IntegrationTest
class TutorGovernanceTest extends TutorTestSupport {

	@Autowired
	List<PersonalDataHook> hooks;

	@Autowired
	TutorRetention retention;

	@Autowired
	CacheManager caches;

	private final java.util.ArrayList<UUID> holds = new java.util.ArrayList<>();

	@AfterEach
	void restore() {
		clearSetting(SettingScope.platform());
		try {
			this.settings.clear("governance.retention.enabled", SettingScope.platform(), this.personas.platformAdmin().userId());
		}
		catch (RuntimeException ex) {
			// not set
		}
		this.holds.forEach((id) -> this.jdbc.update(
				"update legal_holds set released_at = greatest(now(), placed_at), released_by = placed_by where id = ? and released_at is null", id));
		this.caches.getCache("school-configuration").clear();
	}

	private PersonalDataHook hook() {
		return this.hooks.stream().filter((h) -> h.module().equals("tutors")).findFirst().orElseThrow();
	}

	private ErasureContext context(Persona p) {
		return new ErasureContext(Ids.newId(), p.userId(), p.userId(), Set.of());
	}

	private void retentionOn() {
		this.settings.set("governance.retention.enabled", SettingScope.platform(), this.json.valueToTree(true), this.personas.platformAdmin().userId());
		this.caches.getCache("school-configuration").clear();
	}

	/** A tutor whose single request was REJECTED {@code days} ago. */
	private Submitted rejected(String label, int days) throws Exception {
		Submitted s = submitted(label);
		call(org.springframework.http.HttpMethod.POST, REVIEW + "/verification-requests/" + s.requestId() + "/decision", reviewer(label + "-r"),
				map("decision", "REJECT", "reasonCode", "NOT_ELIGIBLE", "note", "INTERNAL-NOTE"), 200);
		this.jdbc.update("update tutor_verification_requests set reviewed_at = now() - make_interval(days => ?) where id = ?", days, s.requestId());
		return s;
	}

	private boolean requestExists(UUID id) {
		return this.jdbc.queryForObject("select exists (select 1 from tutor_verification_requests where id = ?)", Boolean.class, id);
	}

	@Test
	void theExportHoldsOnlyThePersonsOwnTutorData() throws Exception {
		Submitted s = submitted("export-tutor");
		Submitted other = submitted("export-other");
		call(org.springframework.http.HttpMethod.POST, TUTORS + "/me/qualifications", s.tutor(), map("type", "DEGREE", "title", "My degree"), 201);
		call(org.springframework.http.HttpMethod.POST, REVIEW + "/verification-requests/" + s.requestId() + "/decision", reviewer("export-r"),
				map("decision", "NEEDS_INFO", "reasonCode", "UNREADABLE", "note", "SECRET-REVIEWER-NOTE"), 200);
		ExportSection section = hook().export(new DataSubject(s.tutor().userId()));
		String text = section.data().toString();
		assertThat(section.module()).isEqualTo("tutors");
		assertThat(text).contains("My degree", "NATIONAL_ID", "UNREADABLE").doesNotContain("SECRET-REVIEWER-NOTE")
			.doesNotContain(other.tutor().userId().toString()).doesNotContain(other.requestId().toString());
		assertThat(hook().export(new DataSubject(this.personas.newUser("export-nobody").userId())).isEmpty()).isTrue();
	}

	@Test
	void erasureLeavesNothingOfATutorAndKeepsASuspendedOne() throws Exception {
		Submitted s = submitted("erase-tutor");
		UUID loose = readyDocument(s.tutor());
		call(org.springframework.http.HttpMethod.POST, TUTORS + "/me/qualifications", s.tutor(), map("type", "DEGREE", "title", "T", "documentMediaId", loose), 201);
		ErasureResult result = hook().erase(context(s.tutor()));
		assertThat(result.outcome()).isEqualTo(ErasureResult.Outcome.ERASED);
		for (String table : List.of("tutor_profiles where user_id", "tutor_qualifications where tutor_id", "tutor_verification_requests where tutor_id",
				"tutor_subjects where tutor_id", "tutor_languages where tutor_id")) {
			assertThat(this.jdbc.queryForObject("select count(*) from " + table + " = ?", Integer.class, s.tutor().userId())).as(table).isZero();
		}
		assertThat(this.jdbc.queryForList("select status from media where id in (?, ?)", String.class, s.media(), loose)).containsOnly("DELETED");
		// idempotent
		assertThat(hook().erase(context(s.tutor())).outcome()).isEqualTo(ErasureResult.Outcome.NOTHING_HELD);
		// a suspended tutor's records are kept
		Submitted bad = submitted("erase-suspended");
		call(org.springframework.http.HttpMethod.POST, REVIEW + "/" + bad.tutor().userId() + "/suspend", reviewer("erase-r"), map("reasonCode", "OTHER"), 204);
		ErasureResult kept = hook().erase(context(bad.tutor()));
		assertThat(kept.outcome()).isEqualTo(ErasureResult.Outcome.RETAINED);
		assertThat(requestExists(bad.requestId())).isTrue();
	}

	@Test
	void rejectedRequestsArePurgedOnlyWhenRetentionIsOnOldEnoughAndNotHeld() throws Exception {
		Submitted old = rejected("ret-old", 400);
		Submitted young = rejected("ret-young", 10);
		Submitted held = rejected("ret-held", 400);
		Submitted verified = verified("ret-verified");
		this.jdbc.update("update tutor_verification_requests set reviewed_at = now() - interval '400 days' where id = ?", verified.requestId());
		// the switch is off: nothing happens
		assertThat(this.retention.purgeExpired()).isZero();
		assertThat(requestExists(old.requestId())).isTrue();
		retentionOn();
		UUID hold = Ids.newId();
		this.jdbc.update("insert into legal_holds (id, target_type, target_id, reason_code, placed_by, placed_at) values (?, 'USER', ?, 'LITIGATION', ?, now())", hold,
				held.tutor().userId(), this.personas.platformAdmin().userId());
		this.holds.add(hold);
		assertThat(this.retention.purgeExpired()).isGreaterThanOrEqualTo(1);
		assertThat(requestExists(old.requestId())).isFalse();
		assertThat(this.jdbc.queryForObject("select status from media where id = ?", String.class, old.media())).isEqualTo("DELETED");
		assertThat(requestExists(young.requestId())).isTrue();
		assertThat(requestExists(held.requestId())).isTrue();
		assertThat(this.jdbc.queryForObject("select status from media where id = ?", String.class, held.media())).isEqualTo("READY");
		assertThat(requestExists(verified.requestId())).isTrue();
		// a second run finds nothing more of it
		assertThat(this.retention.purgeExpired()).isZero();
	}

}
