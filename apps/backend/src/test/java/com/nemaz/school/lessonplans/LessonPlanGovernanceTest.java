package com.nemaz.school.lessonplans;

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
import com.nemaz.school.governance.RetainedReason;
import com.nemaz.school.governance.RetentionPurge;
import com.nemaz.school.tenancy.SettingScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Lesson planning in the data-governance framework (M21a): the export holds the person's own writing only, an erasure removes
 * their plans (a school under a hold keeps them; a review written on a colleague's plan stays with it) and the retention purge
 * follows the policy and the holds.
 */
@IntegrationTest
class LessonPlanGovernanceTest extends LessonPlanTestSupport {

	@Autowired
	List<PersonalDataHook> hooks;

	@Autowired
	List<RetentionPurge> purges;

	@Autowired
	CacheManager caches;

	@AfterEach
	void restore() {
		try {
			this.settings.clear("governance.retention.enabled", SettingScope.platform(), this.personas.platformAdmin().userId());
		}
		catch (RuntimeException ex) {
			// not set
		}
		this.jdbc.update("update legal_holds set released_at = greatest(now(), placed_at), released_by = placed_by where released_at is null");
		this.caches.getCache("school-configuration").clear();
	}

	private PersonalDataHook hook() {
		return this.hooks.stream().filter((h) -> h.module().equals("lessonplans")).findFirst().orElseThrow();
	}

	private RetentionPurge purge() {
		return this.purges.stream().filter((p) -> p.module().equals("lessonplans")).findFirst().orElseThrow();
	}

	private boolean exists(UUID plan) {
		return this.jdbc.queryForObject("select exists (select 1 from lesson_plans where id = ?)", Boolean.class, plan);
	}

	private ErasureResult erase(UUID person, Set<UUID> held) {
		return this.tx.execute((status) -> hook().erase(new ErasureContext(Ids.newId(), person, person, held)));
	}

	@Test
	void theExportHoldsThePersonsOwnWritingOnly() throws Exception {
		World w = world("lp-gov-export");
		UUID plan = submitted(w);
		review(w, w.admin(), plan, 1, "CHANGES_REQUESTED", "Colleague words about the plan", 200);
		ExportSection author = hook().export(new DataSubject(w.lead().userId()));
		String text = this.json.writeValueAsString(author.data());
		assertThat(author.module()).isEqualTo("lessonplans");
		assertThat(text).contains(plan.toString(), "Fractions", "Compare fractions")
			.doesNotContain("Colleague words", w.admin().userId().toString());
		String reviewer = this.json.writeValueAsString(hook().export(new DataSubject(w.admin().userId())).data());
		assertThat(reviewer).contains("Colleague words", plan.toString()).doesNotContain("Compare fractions", w.lead().userId().toString());
		assertThat(hook().export(new DataSubject(w.student())).isEmpty()).as("no student data in this module").isTrue();
	}

	@Test
	void anErasureRemovesThePlansAndKeepsAReviewOnAColleaguesPlan() throws Exception {
		World w = world("lp-gov-erase");
		UUID plan = submitted(w);
		review(w, w.admin(), plan, 1, "APPROVED", "Fine", 200);
		call(HttpMethod.POST, w.base() + "/lesson-plan-reviewers", w.admin(), body("userId", w.head().userId()), 201);

		ErasureResult reviewer = erase(w.admin().userId(), Set.of());
		assertThat(reviewer.retained()).containsExactly(RetainedReason.LEGAL_RECORD);
		assertThat(exists(plan)).isTrue();

		assertThat(erase(w.head().userId(), Set.of()).outcome()).isEqualTo(ErasureResult.Outcome.ERASED);

		ErasureResult held = erase(w.lead().userId(), Set.of(w.school()));
		assertThat(held.retained()).containsExactly(RetainedReason.LEGAL_HOLD);
		assertThat(exists(plan)).isTrue();

		assertThat(erase(w.lead().userId(), Set.of()).outcome()).isEqualTo(ErasureResult.Outcome.ERASED);
		assertThat(exists(plan)).isFalse();
		assertThat(this.jdbc.queryForObject("select count(*) from lesson_plan_revisions where lesson_plan_id = ?", Integer.class, plan)).isZero();
		assertThat(erase(w.lead().userId(), Set.of()).outcome()).as("idempotent").isEqualTo(ErasureResult.Outcome.NOTHING_HELD);
	}

	@Test
	void theRetentionPurgeFollowsThePolicyAndTheHolds() throws Exception {
		World w = world("lp-gov-retention");
		World heldSchool = world("lp-gov-retention-held");
		World heldAuthor = world("lp-gov-retention-author");
		UUID old = submitted(w);
		UUID recent = draft(w);
		UUID inHeldSchool = draft(heldSchool);
		UUID ofHeldAuthor = draft(heldAuthor);
		this.jdbc.update("update lesson_plans set updated_at = timestamptz '2000-01-01' where id in (?, ?, ?)", old, inHeldSchool, ofHeldAuthor);
		for (Object[] hold : new Object[][] { { "SCHOOL", heldSchool.school() }, { "USER", heldAuthor.lead().userId() } }) {
			this.jdbc.update("insert into legal_holds (id, target_type, target_id, reason_code, placed_by, placed_at) values (?, ?, ?, 'LITIGATION', ?, now())",
					Ids.newId(), hold[0], hold[1], this.personas.platformAdmin().userId());
		}
		purge().purgeExpired();
		assertThat(exists(old)).as("nothing goes while retention is off").isTrue();
		this.settings.set("governance.retention.enabled", SettingScope.platform(), this.json.valueToTree(true), this.personas.platformAdmin().userId());
		this.caches.getCache("school-configuration").clear();
		assertThat(purge().purgeExpired()).isGreaterThanOrEqualTo(1);
		assertThat(exists(old)).isFalse();
		assertThat(exists(recent)).isTrue();
		assertThat(exists(inHeldSchool)).isTrue();
		assertThat(exists(ofHeldAuthor)).isTrue();
		assertThat(purge().categories()).containsOnlyKeys("LESSON_PLANS");
	}

}
