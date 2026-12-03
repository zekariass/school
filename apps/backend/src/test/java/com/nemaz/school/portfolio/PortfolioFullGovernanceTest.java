package com.nemaz.school.portfolio;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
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
import com.nemaz.school.portfolio.application.PortfolioRetention;
import com.nemaz.school.tenancy.SettingScope;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Data governance of the full portfolio (M21a hooks, rule book P10 to P13): the export holds the person's own collections and the
 * feedback they wrote, never feedback or scores about a child that somebody else wrote and never another person's collection; the
 * erasure removes the person's collections with their history and the text of the feedback they wrote, and leaves a school under a
 * legal hold alone; deleted collections go with the retention of deleted items.
 */
@IntegrationTest
class PortfolioFullGovernanceTest extends PortfolioFullTestSupport {

	@Autowired
	List<PersonalDataHook> hooks;

	@Autowired
	TransactionTemplate tx;

	@Autowired
	PortfolioRetention retention;

	@AfterEach
	void retentionOff() {
		try {
			this.settings.clear("governance.retention.enabled", SettingScope.platform(), this.personas.platformAdmin().userId());
		}
		catch (RuntimeException ex) {
			// not set
		}
		this.caches.getCache("school-configuration").clear();
	}

	private PersonalDataHook hook() {
		return this.hooks.stream().filter((h) -> h.module().equals("portfolio")).findFirst().orElseThrow();
	}

	private ErasureResult erase(UUID person, Set<UUID> heldSchools) {
		return this.tx.execute((s) -> hook().erase(new ErasureContext(Ids.newId(), person, person, heldSchools)));
	}

	@Test
	void theExportHoldsTheOwnCollectionsAndAuthoredFeedbackOnly() throws Exception {
		Pf p = pff("fg1");
		UUID item = approved(p, p.student1(), "work", "GUARDIANS");
		UUID mine = draftCollection(p, p.student1(), "CANARY-MY-COLLECTION", List.of(item));
		draftCollection(p, p.student2(), "CANARY-CLASSMATE-COLLECTION", List.of());
		Rubric rubric = rubric(p.schoolId(), p.lead(), "PRIVATE");
		feedback(p, item, p.lead(), body("body", "CANARY-LEAD-WORDS", "rubricId", rubric.id(), "scores", scores(rubric, 2, 2)), 201);
		ExportSection student = hook().export(new DataSubject(p.s1()));
		assertThat(student.data().toString()).contains("CANARY-MY-COLLECTION", mine.toString(), item.toString()).doesNotContain("CANARY-CLASSMATE", "CANARY-LEAD-WORDS", "Secure");
		ExportSection teacher = hook().export(new DataSubject(p.lead().userId()));
		assertThat(teacher.data().toString()).contains("CANARY-LEAD-WORDS", item.toString()).doesNotContain("CANARY-MY-COLLECTION", "Secure", "Ideas");
		assertThat(hook().export(new DataSubject(p.s3())).isEmpty()).isTrue();
		// a deleted collection is not exported
		call(HttpMethod.DELETE, collection(p, mine), p.student1(), null, 204);
		assertThat(hook().export(new DataSubject(p.s1())).data().toString()).doesNotContain("CANARY-MY-COLLECTION");
	}

	@Test
	void erasingAStudentRemovesTheirCollectionsAndTheFeedbackAboutTheirWork() throws Exception {
		Pf p = pff("fg2");
		UUID item = approved(p, p.student1(), "work", "GUARDIANS");
		UUID collection = approvedCollection(p, p.student1(), "term", List.of(item), "GUARDIANS");
		UUID other = draftCollection(p, p.student2(), "not mine", List.of());
		Rubric rubric = rubric(p.schoolId(), p.lead(), "PRIVATE");
		UUID feedback = id(feedback(p, item, p.lead(), body("body", "words", "rubricId", rubric.id(), "scores", scores(rubric, 1, 1)), 201));
		List<UUID> objectives = curriculum(p);
		call(HttpMethod.PUT, p.item(item) + "/objectives", p.lead(), body("objectiveIds", objectives), 200);
		assertThat(erase(p.s1(), Set.of()).outcome()).isEqualTo(ErasureResult.Outcome.ERASED);
		assertThat(count("select count(*) from portfolio_collections where id = ?", collection)).isZero();
		assertThat(count("select count(*) from portfolio_collection_approvals where collection_id = ?", collection)).isZero();
		assertThat(count("select count(*) from portfolio_collection_items where collection_id = ?", collection)).isZero();
		assertThat(count("select count(*) from portfolio_items where student_id = ?", p.s1())).isZero();
		assertThat(count("select count(*) from portfolio_feedback where id = ?", feedback)).isZero();
		assertThat(count("select count(*) from portfolio_feedback_scores where feedback_id = ?", feedback)).isZero();
		assertThat(count("select count(*) from curriculum_mappings where target_type = 'PORTFOLIO_ITEM' and target_id = ?", item)).isZero();
		assertThat(count("select count(*) from portfolios where student_id = ?", p.s1())).isZero();
		// the classmate's collection is untouched
		assertThat(count("select count(*) from portfolio_collections where id = ?", other)).isEqualTo(1);
		assertThat(erase(p.s1(), Set.of()).outcome()).isEqualTo(ErasureResult.Outcome.NOTHING_HELD);
	}

	@Test
	void erasingATeacherErasesTheTextOfTheirFeedbackNotTheChildsRecord() throws Exception {
		Pf p = pff("fg3");
		UUID item = approved(p, p.student1(), "work", "GUARDIANS");
		Rubric rubric = rubric(p.schoolId(), p.lead(), "PRIVATE");
		UUID feedback = id(feedback(p, item, p.lead(), body("body", "words", "rubricId", rubric.id(), "scores", scores(rubric, 1, 1)), 201));
		UUID coFeedback = id(feedback(p, item, p.co(), body("body", "co words"), 201));
		assertThat(erase(p.lead().userId(), Set.of()).outcome()).isEqualTo(ErasureResult.Outcome.ERASED);
		assertThat(this.jdbc.queryForObject("select status || coalesce(body, '-') from portfolio_feedback where id = ?", String.class, feedback)).isEqualTo("RETRACTED-");
		assertThat(count("select count(*) from portfolio_feedback_scores where feedback_id = ?", feedback)).isZero();
		assertThat(this.jdbc.queryForObject("select body from portfolio_feedback where id = ?", String.class, coFeedback)).isEqualTo("co words");
		assertThat(get(p.item(item) + "/feedback", p.student1()).get("items")).hasSize(1);
	}

	@Test
	void aSchoolUnderALegalHoldKeepsCollectionsAndFeedback() throws Exception {
		Pf p = pff("fg4");
		UUID item = approved(p, p.student1(), "work", "GUARDIANS");
		UUID collection = draftCollection(p, p.student1(), "kept", List.of(item));
		UUID feedback = id(feedback(p, item, p.lead(), body("body", "kept words"), 201));
		ErasureResult student = erase(p.s1(), Set.of(p.schoolId()));
		assertThat(student.retained()).contains(RetainedReason.LEGAL_HOLD);
		assertThat(count("select count(*) from portfolio_collections where id = ?", collection)).isEqualTo(1);
		ErasureResult teacher = erase(p.lead().userId(), Set.of(p.schoolId()));
		assertThat(teacher.retained()).contains(RetainedReason.LEGAL_HOLD);
		assertThat(this.jdbc.queryForObject("select body from portfolio_feedback where id = ?", String.class, feedback)).isEqualTo("kept words");
	}

	@Test
	void deletedCollectionsAreRemovedWithTheirHistoryAfterTheRetentionPeriodUnlessHeld() throws Exception {
		Pf p = pff("fg5");
		UUID item = approved(p, p.student1(), "work", "GUARDIANS");
		UUID old = draftCollection(p, p.student1(), "old", List.of(item));
		UUID recent = draftCollection(p, p.student1(), "recent", List.of(item));
		call(HttpMethod.DELETE, collection(p, old), p.student1(), null, 204);
		call(HttpMethod.DELETE, collection(p, recent), p.student1(), null, 204);
		this.jdbc.update("update portfolio_collections set deleted_at = ? where id = ?", Timestamp.from(Instant.now().minus(Duration.ofDays(900))), old);
		UUID heldSchoolOld = heldSchoolTombstone();
		this.settings.set("governance.retention.enabled", SettingScope.platform(), this.json.valueToTree(true), this.personas.platformAdmin().userId());
		this.caches.getCache("school-configuration").clear();
		assertThat(this.retention.purgeExpired()).isGreaterThanOrEqualTo(1);
		assertThat(count("select count(*) from portfolio_collections where id = ?", old)).isZero();
		assertThat(count("select count(*) from portfolio_collection_approvals where collection_id = ?", old)).as("history goes through the hatch").isZero();
		assertThat(count("select count(*) from portfolio_collections where id = ?", recent)).isEqualTo(1);
		assertThat(count("select count(*) from portfolio_collections where id = ?", heldSchoolOld)).as("held school").isEqualTo(1);
		this.jdbc.update("update legal_holds set released_at = greatest(now(), placed_at), released_by = placed_by where released_at is null and target_id = ?", heldSchoolOld);
	}

	/** A tombstone older than the period in a school under a legal hold. */
	private UUID heldSchoolTombstone() {
		UUID school = this.personas.newSchool("fg5-held");
		UUID student = this.personas.newStudent(school, "Held Kid");
		UUID portfolio = Ids.newId();
		this.jdbc.update("insert into portfolios (id, student_id, school_id) values (?, ?, ?)", portfolio, student, school);
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into portfolio_collections (id, portfolio_id, school_id, student_id, created_by, status, deleted_at, deleted_by)
				values (?, ?, ?, ?, ?, 'DRAFT', ?, ?)""", id, portfolio, school, student, student, Timestamp.from(Instant.now().minus(Duration.ofDays(900))), student);
		this.jdbc.update("""
				insert into legal_holds (id, target_type, target_id, reason_code, placed_by, placed_at) values (?, 'SCHOOL', ?, 'LITIGATION', ?, now())""",
				Ids.newId(), school, this.personas.platformAdmin().userId());
		return id;
	}

}
