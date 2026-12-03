package com.nemaz.school.portfolio;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;

import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** Rule book P3, P10, P11: the notifications of collections and feedback are generic, idempotent and sent to the right people only. */
@IntegrationTest
class PortfolioFullNotificationTest extends PortfolioFullTestSupport {

	@Autowired
	ApplicationEventPublisher publisher;

	@Autowired
	TransactionTemplate tx;

	private int count(Persona who, String type) {
		return notificationCount(who.userId(), type);
	}

	private List<Map<String, Object>> rows(Persona who, String type) {
		return this.jdbc.queryForList("select title, body, data::text as data, source_type from notifications where user_id = ? and type_code = ?",
				who.userId(), type);
	}

	@Test
	void aSubmittedCollectionTellsTheReviewersAndTheDecisionTellsTheStudentGenerically() throws Exception {
		Pf p = pff("fn1");
		UUID item = approved(p, p.student1(), "work", "GUARDIANS");
		UUID id = id(post(collections(p), p.student1(), body("title", "CANARY-COLLECTION-TITLE", "description", "CANARY-DESCRIPTION", "itemIds", List.of(item),
				"classId", p.classId()), 201));
		post(collection(p, id) + "/submit", p.student1(), null, 200);
		awaitNotifications(p.lead().userId(), "PORTFOLIO_COLLECTION_SUBMITTED", 1);
		awaitNotifications(p.co().userId(), "PORTFOLIO_COLLECTION_SUBMITTED", 1);
		post(collection(p, id) + "/review", p.lead(), body("decision", "REQUEST_CHANGES", "note", "CANARY-REVIEW-NOTE"), 200);
		awaitNotifications(p.student1().userId(), "PORTFOLIO_COLLECTION_REVIEWED", 1);
		post(collection(p, id) + "/submit", p.student1(), null, 200);
		post(collection(p, id) + "/review", p.lead(), body("decision", "APPROVE"), 200);
		awaitNotifications(p.student1().userId(), "PORTFOLIO_COLLECTION_REVIEWED", 2);
		awaitNotifications(p.lead().userId(), "PORTFOLIO_COLLECTION_SUBMITTED", 2);
		// nobody else: not the assistant, not the art teacher of a collection without a subject, not the guardian, not a classmate
		for (Persona nobody : List.of(p.assistant(), p.guardian1(), p.student2(), p.otherTeacher(), p.admin())) {
			assertThat(count(nobody, "PORTFOLIO_COLLECTION_SUBMITTED")).as(nobody.name()).isZero();
			assertThat(count(nobody, "PORTFOLIO_COLLECTION_REVIEWED")).as(nobody.name()).isZero();
		}
		String text = rows(p.student1(), "PORTFOLIO_COLLECTION_REVIEWED").toString() + rows(p.lead(), "PORTFOLIO_COLLECTION_SUBMITTED");
		assertThat(text).doesNotContain("CANARY").contains("/portfolio/collections/" + id);
	}

	@Test
	void feedbackTellsTheStudentOnlyAndNeverSaysWhatItSaid() throws Exception {
		Pf p = pff("fn2");
		UUID item = approved(p, p.student1(), "work", "GUARDIANS");
		Rubric rubric = rubric(p.schoolId(), p.lead(), "PRIVATE");
		UUID feedback = id(feedback(p, item, p.lead(), body("body", "CANARY-FEEDBACK-BODY", "rubricId", rubric.id(), "scores", scores(rubric, 2, 2)), 201));
		awaitNotifications(p.student1().userId(), "PORTFOLIO_FEEDBACK", 1);
		assertThat(count(p.guardian1(), "PORTFOLIO_FEEDBACK")).isZero();
		assertThat(count(p.lead(), "PORTFOLIO_FEEDBACK")).isZero();
		assertThat(rows(p.student1(), "PORTFOLIO_FEEDBACK").toString()).doesNotContain("CANARY", "Secure", "Ideas").contains("/portfolio/items/" + item);
		// a retracted feedback tells nobody, even when the event is delivered again
		call(org.springframework.http.HttpMethod.DELETE, p.item(item) + "/feedback/" + feedback, p.lead(), null, 204);
		this.tx.executeWithoutResult((s) -> this.publisher.publishEvent(new PortfolioFeedbackGiven(feedback, item, p.schoolId(), p.lead().userId())));
		await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(this.jdbc.queryForObject("""
				select count(*) from event_publication where completion_date is null and event_type like 'com.nemaz.school.portfolio.%'
				  and serialized_event like ?""", Integer.class, "%" + p.schoolId() + "%")).isZero());
		assertThat(count(p.student1(), "PORTFOLIO_FEEDBACK")).isEqualTo(1);
	}

	@Test
	void listenersAreIdempotentUnderRedelivery() throws Exception {
		Pf p = pff("fn3");
		UUID item = approved(p, p.student1(), "work", "GUARDIANS");
		UUID id = id(post(collections(p), p.student1(), body("title", "term", "itemIds", List.of(item), "classId", p.classId()), 201));
		post(collection(p, id) + "/submit", p.student1(), null, 200);
		post(collection(p, id) + "/review", p.lead(), body("decision", "APPROVE"), 200);
		UUID feedback = id(feedback(p, item, p.lead(), body("body", "Well done"), 201));
		awaitNotifications(p.lead().userId(), "PORTFOLIO_COLLECTION_SUBMITTED", 1);
		awaitNotifications(p.student1().userId(), "PORTFOLIO_COLLECTION_REVIEWED", 1);
		awaitNotifications(p.student1().userId(), "PORTFOLIO_FEEDBACK", 1);
		UUID submission = this.jdbc.queryForObject("select id from portfolio_collection_approvals where collection_id = ? and action = 'SUBMITTED'", UUID.class, id);
		UUID approval = this.jdbc.queryForObject("select id from portfolio_collection_approvals where collection_id = ? and action = 'APPROVED'", UUID.class, id);
		await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(this.jdbc.queryForObject("""
				select count(*) from event_publication where completion_date is null and event_type like 'com.nemaz.school.portfolio.%'
				  and serialized_event like ?""", Integer.class, "%" + p.schoolId() + "%")).isZero());
		int before = this.jdbc.queryForObject("""
				select count(*) from event_publication where completion_date is not null and event_type like 'com.nemaz.school.portfolio.%'
				  and serialized_event like ?""", Integer.class, "%" + p.schoolId() + "%");
		this.tx.executeWithoutResult((s) -> {
			for (int i = 0; i < 2; i++) {
				this.publisher.publishEvent(new PortfolioCollectionSubmitted(id, p.schoolId(), submission));
				this.publisher.publishEvent(new PortfolioCollectionReviewed(id, p.schoolId(), p.s1(), approval, "APPROVED"));
				this.publisher.publishEvent(new PortfolioFeedbackGiven(feedback, item, p.schoolId(), p.lead().userId()));
			}
		});
		await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(this.jdbc.queryForObject("""
				select count(*) from event_publication where completion_date is not null and event_type like 'com.nemaz.school.portfolio.%'
				  and serialized_event like ?""", Integer.class, "%" + p.schoolId() + "%")).isGreaterThanOrEqualTo(before + 6));
		assertThat(count(p.lead(), "PORTFOLIO_COLLECTION_SUBMITTED")).isEqualTo(1);
		assertThat(count(p.co(), "PORTFOLIO_COLLECTION_SUBMITTED")).isEqualTo(1);
		assertThat(count(p.student1(), "PORTFOLIO_COLLECTION_REVIEWED")).isEqualTo(1);
		assertThat(count(p.student1(), "PORTFOLIO_FEEDBACK")).isEqualTo(1);
	}

}
