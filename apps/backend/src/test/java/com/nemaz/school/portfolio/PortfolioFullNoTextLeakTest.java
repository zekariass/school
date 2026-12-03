package com.nemaz.school.portfolio;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Rule book "Never in logs, events, audit or notifications", extended to the full portfolio (P10 to P13): the text of a collection
 * (title, description, review note) and of a feedback (text, rubric comments, the rubric's own words and the scores) exists in the
 * portfolio tables and nowhere else. Every kind of write carries its own canary.
 */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class PortfolioFullNoTextLeakTest extends PortfolioFullTestSupport {

	private static final List<String> CANARIES = List.of("CANARY-COLL-TITLE", "CANARY-COLL-DESC", "CANARY-COLL-EDIT", "CANARY-COLL-NOTE",
			"CANARY-COLL-ARCHIVE", "CANARY-FB-BODY", "CANARY-FB-EDIT", "CANARY-FB-RUBRIC-COMMENT", "CANARY-FB-BAD", "CANARY-RUBRIC-TITLE");

	@Test
	void collectionAndFeedbackTextIsNeverInAuditEventsNotificationsOrLogs(CapturedOutput output) throws Exception {
		Pf p = pff("fleak");
		cap(p, "CLASS");
		grant(p.guardian1(), p.s1());
		List<UUID> objectives = curriculum(p);
		UUID item = approved(p, p.student1(), "work", "GUARDIANS");
		UUID id = id(post(collections(p), p.student1(), body("title", "CANARY-COLL-TITLE", "description", "CANARY-COLL-DESC", "itemIds", List.of(item),
				"classId", p.classId()), 201));
		call(HttpMethod.PATCH, collection(p, id), p.student1(), body("title", "CANARY-COLL-EDIT title"), 200);
		post(collection(p, id) + "/submit", p.student1(), null, 200);
		awaitNotifications(p.lead().userId(), "PORTFOLIO_COLLECTION_SUBMITTED", 1);
		post(collection(p, id) + "/review", p.lead(), body("decision", "REQUEST_CHANGES", "note", "CANARY-COLL-NOTE one"), 200);
		awaitNotifications(p.student1().userId(), "PORTFOLIO_COLLECTION_REVIEWED", 1);
		post(collection(p, id) + "/submit", p.student1(), null, 200);
		awaitNotifications(p.lead().userId(), "PORTFOLIO_COLLECTION_SUBMITTED", 2);
		post(collection(p, id) + "/review", p.lead(), body("decision", "APPROVE", "note", "CANARY-COLL-NOTE two"), 200);
		awaitNotifications(p.student1().userId(), "PORTFOLIO_COLLECTION_REVIEWED", 2);
		get(collection(p, id), p.admin());
		get(collection(p, id), p.guardian1());
		post(collection(p, id) + "/archive", p.student1(), body("note", "CANARY-COLL-ARCHIVE"), 200);
		post(collection(p, id) + "/unarchive", p.lead(), body("note", "CANARY-COLL-ARCHIVE again"), 200);
		post(collection(p, id) + "/reopen", p.student1(), null, 200);
		UUID deleted = id(post(collections(p), p.student1(), body("title", "CANARY-COLL-TITLE deleted", "itemIds", List.of(item)), 201));
		call(HttpMethod.DELETE, collection(p, deleted), p.student1(), null, 204);
		// feedback with a rubric whose own words carry a canary
		Rubric rubric = rubric(p.schoolId(), p.lead(), "PRIVATE");
		this.jdbc.update("update assessment_rubrics set title = 'CANARY-RUBRIC-TITLE' where id = ?", rubric.id());
		this.jdbc.update("update rubric_criteria set title = 'CANARY-RUBRIC-TITLE criterion' where id = ?", rubric.c1());
		List<Object> scores = List.of(body("criterionId", rubric.c1(), "levelId", rubric.levels1().get(2), "comment", "CANARY-FB-RUBRIC-COMMENT"),
				body("criterionId", rubric.c2(), "levelId", rubric.levels2().get(1)));
		UUID feedback = id(feedback(p, item, p.lead(), body("body", "CANARY-FB-BODY", "rubricId", rubric.id(), "scores", scores), 201));
		awaitNotifications(p.student1().userId(), "PORTFOLIO_FEEDBACK", 1);
		call(HttpMethod.PATCH, p.item(item) + "/feedback/" + feedback, p.lead(), body("body", "CANARY-FB-EDIT", "rubricId", rubric.id(), "scores", scores), 200);
		get(p.item(item) + "/feedback", p.guardian1());
		// a refused write with a canary in it must not log it either
		call(HttpMethod.POST, p.item(item) + "/feedback", p.lead(), body("body", "CANARY-FB-BAD", "rubricId", rubric.id(), "scores", scores.subList(0, 1)), 400);
		call(HttpMethod.PUT, p.item(item) + "/objectives", p.lead(), body("objectiveIds", objectives), 200);
		UUID retracted = id(feedback(p, item, p.lead(), body("body", "CANARY-FB-BODY retracted"), 201));
		call(HttpMethod.DELETE, p.item(item) + "/feedback/" + retracted, p.lead(), null, 204);
		call(HttpMethod.PUT, p.item(item) + "/featured?scope=SCHOOL", p.admin(), null, 200);
		// sanity: the canaries do exist where they belong
		assertThat(this.jdbc.queryForObject("select count(*) from portfolio_collections where title like '%CANARY-COLL-EDIT%'", Integer.class)).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select count(*) from portfolio_collection_approvals where note like '%CANARY-COLL%'", Integer.class)).isGreaterThanOrEqualTo(4);
		assertThat(this.jdbc.queryForObject("select count(*) from portfolio_feedback_scores where comment like '%CANARY-FB-RUBRIC-COMMENT%'", Integer.class)).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select count(*) from portfolio_feedback where body like '%CANARY-FB-EDIT%'", Integer.class)).isEqualTo(1);
		call(HttpMethod.DELETE, p.item(item), p.lead(), null, 204);

		List<String> audit = this.jdbc.queryForList("select coalesce(metadata::text, '') || coalesce(changes::text, '') from audit_logs where school_id = ?",
				String.class, p.schoolId());
		assertThat(String.join("\n", audit)).doesNotContain("CANARY");
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where school_id = ? and action like 'portfolio.collection.%'", Integer.class, p.schoolId()))
			.isGreaterThan(8);
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where school_id = ? and action like 'portfolio.feedback.%'", Integer.class, p.schoolId()))
			.isGreaterThanOrEqualTo(4);
		List<String> events = this.jdbc.queryForList("select serialized_event from event_publication where event_type like 'com.nemaz.school.portfolio.%'", String.class);
		assertThat(events).isNotEmpty();
		assertThat(String.join("\n", events)).doesNotContain("CANARY");
		List<String> notes = this.jdbc.queryForList("select title || ' ' || coalesce(body, '') || ' ' || coalesce(data::text, '') from notifications where school_id = ?",
				String.class, p.schoolId());
		assertThat(notes).isNotEmpty();
		assertThat(String.join("\n", notes)).doesNotContain("CANARY");
		for (String canary : CANARIES) {
			assertThat(output.getAll()).as("log contains " + canary).doesNotContain(canary);
		}
		// the curriculum tag rows carry ids only
		assertThat(String.join("\n", this.jdbc.queryForList("select coalesce(metadata::text, '') from audit_logs where action like 'curriculum.%'", String.class)))
			.doesNotContain("CANARY");
	}

}
