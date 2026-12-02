package com.nemaz.school.library;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;
import com.nemaz.school.library.application.LibraryRetention;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * M21a checklist for the library: the data-subject hook exports only the person's own contributions and erases them (a moderation
 * evidence hold and a legal hold keep what they must), and the retention job removes old tombstones, releases evidence holds whose
 * case is gone and never touches a held school or person.
 */
@IntegrationTest
class LibraryGovernanceTest extends LibraryTestSupport {

	@Autowired
	List<PersonalDataHook> hooks;

	@Autowired
	LibraryRetention retention;

	@Autowired
	SettingsService settings;

	@Autowired
	JsonMapper mapper;

	private final List<UUID> holds = new ArrayList<>();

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
	}

	private PersonalDataHook hook() {
		return this.hooks.stream().filter((h) -> h.module().equals("library")).findFirst().orElseThrow();
	}

	private ErasureResult erase(UUID person, Set<UUID> heldSchools) {
		return this.tx.execute((status) -> hook().erase(new ErasureContext(UUID.randomUUID(), person, person, heldSchools)));
	}

	private void retentionOn() {
		this.settings.set("governance.retention.enabled", SettingScope.platform(), this.mapper.valueToTree(true), this.personas.platformAdmin().userId());
		this.caches.getCache("school-configuration").clear();
	}

	private void hold(String type, UUID target) {
		UUID id = Ids.newId();
		this.jdbc.update("insert into legal_holds (id, target_type, target_id, reason_code, placed_by, placed_at) values (?, ?, ?, 'LITIGATION', ?, now())",
				id, type, target, this.personas.platformAdmin().userId());
		this.holds.add(id);
	}

	private boolean exists(UUID resource) {
		return this.jdbc.queryForObject("select exists (select 1 from library_resources where id = ?)", Boolean.class, resource);
	}

	private void deletedDaysAgo(UUID resource, int days) {
		this.jdbc.update("update library_resources set deleted_at = now() - make_interval(days => ?) where id = ?", days, resource);
	}

	@Test
	void theHookIsRegisteredAndExportsOnlyThePersonsOwnContributions() throws Exception {
		Lib l = lib("gov-export");
		UUID mine = shared(l, l.teacher5(), "My notes", rule("GRADE_LEVEL", "gradeLevelId", l.grade5()));
		UUID theirs = shared(l, l.teacher6(), "Their notes", rule("GRADE_LEVEL", "gradeLevelId", l.grade6()));
		call(HttpMethod.POST, l.base() + "/collections", l.teacher5(), body("title", "My collection"), 201);
		call(HttpMethod.POST, l.base() + "/resources/" + mine + "/takedown", l.admin(), Map.of("reason", "SECRET-REASON"), 200);
		call(HttpMethod.POST, l.base() + "/resources/" + mine + "/reinstate", l.admin(), null, 200);
		ExportSection section = hook().export(new DataSubject(l.teacher5().userId()));
		assertThat(section.module()).isEqualTo("library");
		String json = this.mapper.writeValueAsString(section.data());
		assertThat(json).contains("My notes", "My collection", mine.toString());
		assertThat(json).doesNotContain("Their notes", theirs.toString(), "SECRET-REASON", l.s5A().userId().toString(), l.class5A().toString(), "takedown", "moderation");
		// people who only read contribute nothing
		for (Persona reader : List.of(l.s5A(), l.g5A(), l.s5B())) {
			assertThat(hook().export(new DataSubject(reader.userId())).isEmpty()).as(reader.name()).isTrue();
		}
		// a deleted resource is not exported
		call(HttpMethod.DELETE, l.base() + "/resources/" + mine, l.teacher5(), null, 204);
		assertThat(this.mapper.writeValueAsString(hook().export(new DataSubject(l.teacher5().userId())).data())).doesNotContain("My notes");
	}

	@Test
	void erasureRemovesTheirResourcesFilesTagsCollectionsAndRulesAndLeavesEverybodyElses() throws Exception {
		Lib l = lib("gov-erase");
		UUID file = uploadPdf(l.teacher5(), l.schoolId());
		UUID mine = create(l, l.teacher5(), body("title", "Mine", "resourceType", "PDF", "mediaId", file, "licenseType", "OWNED", "rightsConfirmed", true));
		rules(l, l.teacher5(), mine, rule("GRADE_LEVEL", "gradeLevelId", l.grade5()));
		publish(l, l.teacher5(), mine);
		UUID theirs = shared(l, l.teacher6(), "Theirs", rule("GRADE_LEVEL", "gradeLevelId", l.grade6()));
		UUID adminsOwn = shared(l, l.admin(), "School owned", rule("SCHOOL"));
		call(HttpMethod.POST, l.base() + "/collections", l.teacher5(), body("title", "Mine too"), 201);
		UUID others = id(call(HttpMethod.POST, l.base() + "/collections", l.admin(), body("title", "Admin collection", "visibility", "SCHOOL"), 201));
		call(HttpMethod.PUT, l.base() + "/collections/" + others + "/items", l.admin(), Map.of("resourceIds", List.of(mine, theirs)), 200);
		call(HttpMethod.PUT, l.base() + "/resources/" + adminsOwn + "/access", l.admin(), Map.of("rules", List.of(rule("SCHOOL"), rule("USER", "userId", l.teacher5().userId()))), 200);
		ErasureResult result = erase(l.teacher5().userId(), Set.of());
		assertThat(result.outcome()).isEqualTo(ErasureResult.Outcome.ERASED);
		assertThat(exists(mine)).isFalse();
		assertThat(this.jdbc.queryForObject("select status from media where id = ?", String.class, file)).isEqualTo("DELETED");
		assertThat(this.jdbc.queryForObject("select count(*) from resource_collections where owner_id = ?", Integer.class, l.teacher5().userId())).isZero();
		assertThat(this.jdbc.queryForObject("select count(*) from resource_access_rules where user_id = ?", Integer.class, l.teacher5().userId())).isZero();
		// the administrator's collection lost only the erased resource; the other teacher's resource is untouched
		assertThat(get(l.base() + "/collections/" + others, l.admin()).get("resources").size()).isEqualTo(1);
		assertThat(statusOf(HttpMethod.GET, l.base() + "/resources/" + theirs, l.s6A(), null)).isEqualTo(200);
		assertThat(statusOf(HttpMethod.GET, l.base() + "/resources/" + adminsOwn, l.s5A(), null)).isEqualTo(200);
		// a SCHOOL-owned resource the erased person created belongs to the school's library and stays
		UUID schoolsByAdmin = shared(l, l.admin(), "Made by the administrator for the school", rule("SCHOOL"));
		erase(l.admin().userId(), Set.of());
		assertThat(exists(schoolsByAdmin)).isTrue();
		assertThat(exists(adminsOwn)).isTrue();
		// idempotent
		assertThat(erase(l.teacher5().userId(), Set.of()).outcome()).isEqualTo(ErasureResult.Outcome.NOTHING_HELD);
		assertThat(erase(l.s5A().userId(), Set.of()).outcome()).isEqualTo(ErasureResult.Outcome.NOTHING_HELD);
	}

	@Test
	void anEvidenceHoldAndALegalHoldKeepWhatTheyMust() throws Exception {
		Lib l = lib("gov-keep");
		UUID reported = shared(l, l.teacher5(), "Reported", rule("GRADE_LEVEL", "gradeLevelId", l.grade5()));
		call(HttpMethod.POST, "/api/v1/moderation/reports", l.s5A(), body("targetType", "LIBRARY_RESOURCE", "targetId", reported, "reasonCode", "INAPPROPRIATE"), 201);
		UUID plain = shared(l, l.teacher5(), "Plain", rule("GRADE_LEVEL", "gradeLevelId", l.grade5()));
		ErasureResult result = erase(l.teacher5().userId(), Set.of());
		assertThat(result.outcome()).isEqualTo(ErasureResult.Outcome.PARTLY_RETAINED);
		assertThat(result.retained()).containsExactly(RetainedReason.MODERATION_EVIDENCE);
		assertThat(exists(plain)).isFalse();
		// the held one is out of every read but its text stays as evidence
		assertThat(exists(reported)).isTrue();
		assertThat(this.jdbc.queryForObject("select deleted_at is not null from library_resources where id = ?", Boolean.class, reported)).isTrue();
		assertThat(statusOf(HttpMethod.GET, l.base() + "/resources/" + reported, l.s5A(), null)).isEqualTo(404);
		// a school under a legal hold is left alone
		UUID kept = shared(l, l.teacher5(), "Held school", rule("GRADE_LEVEL", "gradeLevelId", l.grade5()));
		call(HttpMethod.POST, l.base() + "/collections", l.teacher5(), body("title", "Held collection"), 201);
		ErasureResult held = erase(l.teacher5().userId(), Set.of(l.schoolId()));
		assertThat(held.retained()).contains(RetainedReason.LEGAL_HOLD);
		assertThat(exists(kept)).isTrue();
		assertThat(this.jdbc.queryForObject("select count(*) from resource_collections where owner_id = ?", Integer.class, l.teacher5().userId())).isEqualTo(1);
	}

	@Test
	void retentionRemovesOldTombstonesOnlyWhileSwitchedOnAndNeverHeldData() throws Exception {
		Lib l = lib("gov-retention");
		UUID old = shared(l, l.teacher5(), "Old", rule("GRADE_LEVEL", "gradeLevelId", l.grade5()));
		UUID recent = shared(l, l.teacher5(), "Recent", rule("GRADE_LEVEL", "gradeLevelId", l.grade5()));
		UUID heldCreator = shared(l, l.teacher6(), "Held creator", rule("GRADE_LEVEL", "gradeLevelId", l.grade6()));
		UUID live = shared(l, l.teacher5(), "Live", rule("GRADE_LEVEL", "gradeLevelId", l.grade5()));
		for (UUID r : List.of(old, recent)) {
			call(HttpMethod.DELETE, l.base() + "/resources/" + r, l.teacher5(), null, 204);
		}
		call(HttpMethod.DELETE, l.base() + "/resources/" + heldCreator, l.teacher6(), null, 204);
		deletedDaysAgo(old, 400);
		deletedDaysAgo(recent, 10);
		deletedDaysAgo(heldCreator, 400);
		// off: nothing happens
		assertThat(this.retention.purgeExpired()).isZero();
		assertThat(exists(old)).isTrue();
		retentionOn();
		hold("USER", l.teacher6().userId());
		this.retention.purgeExpired();
		assertThat(exists(old)).as("older than the period").isFalse();
		assertThat(exists(recent)).as("inside the period").isTrue();
		assertThat(exists(heldCreator)).as("its creator is under a legal hold").isTrue();
		assertThat(exists(live)).isTrue();
		assertThat(this.retention.purgeExpired()).as("idempotent").isZero();
		// a held school is skipped too
		UUID inHeldSchool = shared(l, l.teacher5(), "In held school", rule("GRADE_LEVEL", "gradeLevelId", l.grade5()));
		call(HttpMethod.DELETE, l.base() + "/resources/" + inHeldSchool, l.teacher5(), null, 204);
		deletedDaysAgo(inHeldSchool, 400);
		hold("SCHOOL", l.schoolId());
		this.retention.purgeExpired();
		assertThat(exists(inHeldSchool)).isTrue();
	}

	@Test
	void retentionReleasesAnEvidenceHoldWhoseCaseIsGone() throws Exception {
		Lib l = lib("gov-evidence");
		UUID file = uploadPdf(l.teacher5(), l.schoolId());
		UUID r = create(l, l.teacher5(), body("title", "Evidence", "resourceType", "PDF", "mediaId", file, "licenseType", "OWNED", "rightsConfirmed", true));
		rules(l, l.teacher5(), r, rule("GRADE_LEVEL", "gradeLevelId", l.grade5()));
		publish(l, l.teacher5(), r);
		call(HttpMethod.POST, "/api/v1/moderation/reports", l.s5A(), body("targetType", "LIBRARY_RESOURCE", "targetId", r, "reasonCode", "INAPPROPRIATE"), 201);
		call(HttpMethod.DELETE, l.base() + "/resources/" + r, l.teacher5(), null, 204);
		retentionOn();
		this.retention.purgeExpired();
		assertThat(this.jdbc.queryForObject("select moderation_case_id is not null from library_resources where id = ?", Boolean.class, r)).as("the case still exists").isTrue();
		assertThat(this.jdbc.queryForObject("select status from media where id = ?", String.class, file)).isEqualTo("READY");
		// the case is removed by its own retention (simulated by pointing the hold at a case that does not exist)
		this.jdbc.update("update library_resources set moderation_case_id = ? where id = ?", UUID.randomUUID(), r);
		this.retention.purgeExpired();
		assertThat(this.jdbc.queryForObject("select moderation_case_id is null from library_resources where id = ?", Boolean.class, r)).isTrue();
		assertThat(this.jdbc.queryForObject("select status from media where id = ?", String.class, file)).isEqualTo("DELETED");
	}

}
