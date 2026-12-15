package com.nemaz.school.grading;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.grading.application.ExamNotifications;
import com.nemaz.school.support.NotificationFanoutSupport;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpMethod;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The notices and the calendar entries of online exams (M42 follow-up): the students of the class are told, once, that an exam was
 * scheduled, moved or cancelled, that it opened and that it closed, with its title and a time and nothing else; and each exam is a
 * calendar item for exactly the people who may know of it.
 */
@IntegrationTest
class ExamNoticesTest extends ExamTestSupport {

	private static final String TITLE = "Maths exam";

	@Autowired
	ExamNotifications notices;

	@Autowired
	ApplicationEventPublisher events;

	@Autowired
	PlatformTransactionManager transactionManager;

	private List<Map<String, Object>> notices(G g, String type) {
		return this.jdbc.queryForList("select user_id, title, body, data::text as data from notifications where school_id = ? and type_code = ?", g.schoolId(), type);
	}

	private List<UUID> students(G g) {
		return this.jdbc.queryForList("select student_id from class_students where class_id = ? and status = 'ACTIVE'", UUID.class, g.class1A());
	}

	private void awaitNotices(G g, String type, int count) {
		await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(notices(g, type)).hasSize(count));
		NotificationFanoutSupport.awaitFanout(this.jdbc, g.schoolId(), "EXAM_%");
	}

	private void settleEvents(G g) {
		await("exam events").atMost(Duration.ofSeconds(30))
			.pollInterval(Duration.ofMillis(50))
			.until(() -> this.jdbc.queryForObject("""
					select count(*) from event_publication where completion_date is null and event_type like '%.grading.%'
					  and position(?::text in serialized_event::text) > 0""", Integer.class, g.schoolId().toString()) == 0);
		NotificationFanoutSupport.awaitFanout(this.jdbc, g.schoolId(), "EXAM_%");
	}

	// --- scheduled, moved, cancelled -----------------------------------------------------------------------------------------------

	@Test
	void schedulingMovingAndCancellingTellTheClassesStudentsOnceWithTheTitleAndATimeOnly() throws Exception {
		G g = e("exam-notice-change");
		UUID quiz = draftExam(g, g.lead());
		String code;
		call(HttpMethod.POST, sitting(g, quiz), g.lead(), schedule(60), 201);
		code = call(HttpMethod.POST, sitting(g, quiz) + "/access-code", g.lead(), null, 201).get("code").asString();
		awaitNotices(g, "EXAM_SCHEDULED", 2);

		List<Map<String, Object>> told = notices(g, "EXAM_SCHEDULED");
		assertThat(told).extracting((n) -> (UUID) n.get("user_id")).containsExactlyInAnyOrderElementsOf(students(g));
		assertThat(told).allSatisfy((n) -> {
			assertThat((String) n.get("title")).contains(TITLE);
			assertThat((String) n.get("body")).contains(TITLE).containsPattern("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}");
			assertThat((String) n.get("data")).contains("/exams");
			assertThat(n.toString()).doesNotContain(PAPER, code, code.replace("-", ""), "Ethiopia", "CANARY");
		});
		// not the class's guardians, teachers, other classes or the admin
		assertThat(this.jdbc.queryForObject("select count(*) from notifications where school_id = ? and type_code like 'EXAM_%' and user_id in (?, ?, ?, ?, ?, ?)",
				Integer.class, g.schoolId(), g.gA1().userId(), g.gA2().userId(), g.lead().userId(), g.co().userId(), g.studentB1().userId(), g.admin().userId()))
			.isZero();

		// moving it tells them again, once; the same times again tell nobody
		Map<String, Object> moved = schedule(90);
		call(HttpMethod.PUT, sitting(g, quiz), g.lead(), moved, 200);
		awaitNotices(g, "EXAM_RESCHEDULED", 2);
		moved.put("durationMinutes", 20);
		call(HttpMethod.PUT, sitting(g, quiz), g.lead(), moved, 200);
		settleEvents(g);
		assertThat(notices(g, "EXAM_RESCHEDULED")).hasSize(2);

		call(HttpMethod.POST, sitting(g, quiz) + "/cancel", g.lead(), null, 204);
		awaitNotices(g, "EXAM_CANCELLED", 2);
		assertThat(notices(g, "EXAM_SCHEDULED")).hasSize(2);
	}

	@Test
	void aChangeDeliveredAgainIsNotToldAgainButANewChangeIs() throws Exception {
		G g = e("exam-notice-replay");
		UUID quiz = exam(g, 60);
		awaitNotices(g, "EXAM_SCHEDULED", 2);
		UUID sitting = sittingId(quiz);
		UUID again = UUID.randomUUID();
		for (int i = 0; i < 2; i++) {
			publish(g, sitting, quiz, again, ExamSittingChanged.Kind.RESCHEDULED);
			settleEvents(g);
		}
		assertThat(notices(g, "EXAM_RESCHEDULED")).hasSize(2);
		publish(g, sitting, quiz, UUID.randomUUID(), ExamSittingChanged.Kind.RESCHEDULED);
		settleEvents(g);
		assertThat(notices(g, "EXAM_RESCHEDULED")).hasSize(4);
		// a cancellation that did not happen says nothing
		publish(g, sitting, quiz, UUID.randomUUID(), ExamSittingChanged.Kind.CANCELLED);
		settleEvents(g);
		assertThat(notices(g, "EXAM_CANCELLED")).isEmpty();
	}

	@Test
	void nothingIsSentWhileTheExamsFeatureIsOff() throws Exception {
		G g = e("exam-notice-off");
		UUID quiz = draftExam(g, g.lead());
		call(HttpMethod.POST, sitting(g, quiz), g.lead(), schedule(10), 201);
		awaitNotices(g, "EXAM_SCHEDULED", 2);
		this.configuration.setFeatureOverride("exams", SettingScope.school(g.schoolId()), false, null, this.personas.platformAdmin().userId());
		this.clock.advance(Duration.ofMinutes(11));
		this.notices.announce();
		publish(g, sittingId(quiz), quiz, UUID.randomUUID(), ExamSittingChanged.Kind.RESCHEDULED);
		settleEvents(g);
		assertThat(notices(g, "EXAM_OPENED")).isEmpty();
		assertThat(notices(g, "EXAM_RESCHEDULED")).isEmpty();
		assertThat(announcedAt(quiz, "opened_notified_at")).as("not marked as told").isFalse();
		// switched on again, the opening is still told (it is within the window)
		this.configuration.setFeatureOverride("exams", SettingScope.school(g.schoolId()), true, null, this.personas.platformAdmin().userId());
		this.notices.announce();
		awaitNotices(g, "EXAM_OPENED", 2);
		assertThat(announcedAt(quiz, "opened_notified_at")).isTrue();
	}

	private boolean announcedAt(UUID quiz, String column) {
		return this.jdbc.queryForObject("select " + column + " is not null from exam_sittings where quiz_id = ? and status = 'SCHEDULED'", Boolean.class, quiz);
	}

	// --- opened and closed -----------------------------------------------------------------------------------------------------------

	@Test
	void theOpeningAndTheClosingAreToldOnceEachWhateverTheNumberOfRuns() throws Exception {
		G g = e("exam-notice-clock");
		UUID quiz = exam(g, 10);
		call(HttpMethod.POST, sitting(g, quiz) + "/access-code", g.lead(), null, 201);
		awaitNotices(g, "EXAM_SCHEDULED", 2);
		this.notices.announce();
		assertThat(notices(g, "EXAM_OPENED")).as("not open yet").isEmpty();

		this.clock.advance(Duration.ofMinutes(11));
		this.notices.announce();
		this.notices.announce();
		awaitNotices(g, "EXAM_OPENED", 2);
		assertThat(announcedAt(quiz, "opened_notified_at")).isTrue();
		assertThat(announcedAt(quiz, "closed_notified_at")).isFalse();
		assertThat(notices(g, "EXAM_OPENED")).extracting((n) -> (UUID) n.get("user_id")).containsExactlyInAnyOrderElementsOf(students(g));
		assertThat(notices(g, "EXAM_OPENED")).allSatisfy((n) -> assertThat(n.toString()).contains(TITLE).doesNotContain(PAPER, "CANARY"));
		assertThat(notices(g, "EXAM_CLOSED")).isEmpty();

		this.clock.advance(Duration.ofMinutes(125));
		this.notices.announce();
		this.notices.announce();
		awaitNotices(g, "EXAM_CLOSED", 2);
		assertThat(notices(g, "EXAM_OPENED")).hasSize(2);
		assertThat(announcedAt(quiz, "closed_notified_at")).isTrue();
		assertThat(this.jdbc.queryForObject("select count(*) from notifications where school_id = ? and type_code like 'EXAM_%' and user_id in (?, ?, ?, ?)",
				Integer.class, g.schoolId(), g.gA1().userId(), g.lead().userId(), g.studentB1().userId(), g.admin().userId())).isZero();
	}

	@Test
	void anExamEndedEarlyIsToldAsClosedAndAnOldMomentIsNotTold() throws Exception {
		G g = e("exam-notice-early");
		UUID quiz = exam(g, 0);
		this.clock.advance(Duration.ofMinutes(1));
		this.notices.announce();
		awaitNotices(g, "EXAM_OPENED", 2);
		call(HttpMethod.POST, quizzes(g, g.class1A()) + "/" + quiz + "/close", g.lead(), null, 200);
		this.notices.announce();
		awaitNotices(g, "EXAM_CLOSED", 2);

		// a job that was off for a day does not tell last week's news
		G late = e("exam-notice-stale");
		exam(late, 5);
		awaitNotices(late, "EXAM_SCHEDULED", 2);
		this.clock.advance(Duration.ofHours(30));
		this.notices.announce();
		assertThat(notices(late, "EXAM_OPENED")).isEmpty();
		assertThat(notices(late, "EXAM_CLOSED")).isEmpty();
	}

	@Test
	void aCancelledSittingIsNeverAnnouncedAsOpenOrClosed() throws Exception {
		G g = e("exam-notice-cancelled");
		UUID quiz = exam(g, 10);
		call(HttpMethod.POST, sitting(g, quiz) + "/cancel", g.lead(), null, 204);
		this.clock.advance(Duration.ofMinutes(11));
		this.notices.announce();
		this.clock.advance(Duration.ofMinutes(125));
		this.notices.announce();
		assertThat(this.jdbc.queryForObject("select count(*) from notifications where school_id = ? and type_code in ('EXAM_OPENED', 'EXAM_CLOSED')", Integer.class,
				g.schoolId())).isZero();
	}

	// --- the calendar ------------------------------------------------------------------------------------------------------------------

	private List<JsonNode> calendar(Persona who, String query) throws Exception {
		String from = this.clock.instant().minus(Duration.ofDays(1)).toString();
		String to = this.clock.instant().plus(Duration.ofDays(20)).toString();
		JsonNode page = get("/api/v1/calendar?from=" + from + "&to=" + to + "&sources=EXAM_SITTING" + query, who);
		List<JsonNode> items = new ArrayList<>();
		page.get("items").forEach(items::add);
		return items;
	}

	@Test
	void anExamIsACalendarItemForThoseWhoMayKnowOfItAndOtherwiseForNoOne() throws Exception {
		G g = e("exam-calendar");
		UUID quiz = exam(g, 60);
		UUID sitting = sittingId(quiz);
		call(HttpMethod.POST, sitting(g, quiz) + "/access-code", g.lead(), null, 201);

		// before it opens: the students, the guardians of those students, and those who manage it
		for (Persona who : List.of(g.studentA1(), g.studentA2(), g.lead(), g.admin())) {
			List<JsonNode> items = calendar(who, "");
			assertThat(items).as(who.toString()).hasSize(1);
			JsonNode item = items.getFirst();
			assertThat(item.get("id").asString()).isEqualTo("EXAM_SITTING:" + sitting);
			assertThat(item.get("source").asString()).isEqualTo("EXAM_SITTING");
			assertThat(item.get("kind").asString()).isEqualTo("EXAM");
			assertThat(item.get("title").asString()).isEqualTo(TITLE);
			assertThat(item.get("allDay").asBoolean()).isFalse();
			assertThat(Duration.between(Instant.parse(item.get("startAt").asString()), Instant.parse(item.get("endAt").asString())).toMinutes()).isEqualTo(120);
			assertThat(item.get("timeZone").asString()).isNotBlank();
			assertThat(item.toString()).doesNotContain(PAPER, "CANARY", "accessCode");
		}
		assertThat(calendar(g.gA1(), "&studentId=" + g.a1())).hasSize(1);
		assertThat(calendar(g.gA1Second(), "")).as("without a filter a guardian sees their children's").hasSize(1);
		assertThat(calendar(g.gA2(), "&studentId=" + g.a2())).hasSize(1);
		for (Persona none : List.of(g.co(), g.mathsTeacher(), g.englishTeacher(), g.assistant(), g.teacherB(), g.studentB1(), g.gRestricted(), g.gNoAcademics(),
				g.gRevoked(), g.gPending(), g.outsider(), g.otherAdmin())) {
			assertThat(calendar(none, "")).as(none + " before it opens").isEmpty();
		}
		assertThat(failureOfChild(g.gRestricted(), g.a1())).isEqualTo(404);
		assertThat(calendar(g.gNoAcademics(), "&studentId=" + g.a1())).isEmpty();
		assertThat(failureOfChild(g.gA1(), g.a2())).as("not their child").isEqualTo(404);

		// once open the class's co-teacher and the subject's teacher know of it, an English teacher and an assistant still do not
		this.clock.advance(Duration.ofMinutes(61));
		assertThat(calendar(g.co(), "")).hasSize(1);
		assertThat(calendar(g.mathsTeacher(), "")).hasSize(1);
		for (Persona none : List.of(g.englishTeacher(), g.assistant(), g.teacherB(), g.studentB1(), g.outsider(), g.otherAdmin())) {
			assertThat(calendar(none, "")).as(none + " after it opens").isEmpty();
		}
		// outside the window it is not there
		assertThat(this.mvcGet("/api/v1/calendar?from=" + this.clock.instant().plus(Duration.ofDays(3)) + "&to=" + this.clock.instant().plus(Duration.ofDays(5))
				+ "&sources=EXAM_SITTING", g.studentA1())).isEmpty();
	}

	@Test
	void aCancelledExamAndASchoolWithoutExamsHaveNoCalendarItem() throws Exception {
		G g = e("exam-calendar-gone");
		UUID quiz = exam(g, 60);
		assertThat(calendar(g.studentA1(), "")).hasSize(1);
		call(HttpMethod.POST, sitting(g, quiz) + "/cancel", g.lead(), null, 204);
		assertThat(calendar(g.studentA1(), "")).isEmpty();
		call(HttpMethod.POST, sitting(g, quiz), g.lead(), schedule(60), 201);
		assertThat(calendar(g.studentA1(), "")).hasSize(1);
		this.configuration.setFeatureOverride("exams", SettingScope.school(g.schoolId()), false, null, this.personas.platformAdmin().userId());
		assertThat(calendar(g.studentA1(), "")).isEmpty();
		assertThat(calendar(g.lead(), "")).isEmpty();
	}

	private int failureOfChild(Persona who, UUID child) throws Exception {
		return statusOf(HttpMethod.GET, "/api/v1/calendar?from=" + this.clock.instant().minus(Duration.ofDays(1)) + "&to=" + this.clock.instant().plus(Duration.ofDays(2))
				+ "&sources=EXAM_SITTING&studentId=" + child, who, null);
	}

	private JsonNode mvcGet(String url, Persona who) throws Exception {
		return get(url, who).get("items");
	}

	private void publish(G g, UUID sitting, UUID quiz, UUID eventId, ExamSittingChanged.Kind kind) {
		new TransactionTemplate(this.transactionManager)
			.executeWithoutResult((s) -> this.events.publishEvent(new ExamSittingChanged(eventId, g.schoolId(), g.class1A(), sitting, quiz, kind)));
	}

}
