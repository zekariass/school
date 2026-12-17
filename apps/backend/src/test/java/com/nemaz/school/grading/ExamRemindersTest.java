package com.nemaz.school.grading;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.grading.application.ExamReminders;
import com.nemaz.school.support.NotificationFanoutSupport;
import com.nemaz.school.tenancy.SettingScope;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The reminder a day before an online exam to the guardians of the students who sit it (M42 follow-up 2): who is told, what the text holds,
 * that each guardian is told once per exam and opening time, that a reschedule re-arms it and a cancellation takes it back.
 */
@IntegrationTest
class ExamRemindersTest extends ExamTestSupport {

	private static final String TYPE = "EXAM_GUARDIAN_REMINDER";

	@Autowired
	ExamReminders reminders;

	private List<Map<String, Object>> reminded(G g) {
		return this.jdbc.queryForList("select user_id, title, body, data::text as data, archived_at from notifications where school_id = ? and type_code = ? order by created_at",
				g.schoolId(), TYPE);
	}

	private List<Map<String, Object>> live(G g) {
		return reminded(g).stream().filter((n) -> n.get("archived_at") == null).toList();
	}

	private void awaitReminders(G g, int count) {
		await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(reminded(g)).hasSize(count));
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

	private boolean remindedFor(UUID quiz) {
		return this.jdbc.queryForObject("select guardian_reminded_for is not null from exam_sittings where quiz_id = ? and status = 'SCHEDULED'", Boolean.class, quiz);
	}

	@Test
	void guardiansAreRemindedOnceFromADayBeforeWithTheTitleAndATimeOnly() throws Exception {
		G g = e("exam-remind-day");
		UUID quiz = exam(g, 3 * 24 * 60);
		call(HttpMethod.POST, sitting(g, quiz) + "/access-code", g.lead(), null, 201);
		settleEvents(g);

		// more than a day before: nothing
		this.clock.advance(Duration.ofHours(47));
		this.reminders.remind();
		assertThat(reminded(g)).isEmpty();
		assertThat(remindedFor(quiz)).isFalse();

		// less than a day before: the guardians with an active, unrestricted link that allows academics, once, however often it runs
		this.clock.advance(Duration.ofHours(2));
		this.reminders.remind();
		this.reminders.remind();
		awaitReminders(g, 3);
		assertThat(reminded(g)).extracting((n) -> (UUID) n.get("user_id"))
			.containsExactlyInAnyOrder(g.gA1().userId(), g.gA1Second().userId(), g.gA2().userId());
		assertThat(reminded(g)).allSatisfy((n) -> {
			assertThat((String) n.get("title")).contains("Maths exam");
			assertThat((String) n.get("body")).contains("Maths exam").containsPattern("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}");
			assertThat((String) n.get("data")).contains("/family/exams");
			assertThat(n.toString()).doesNotContain(PAPER, "CANARY", "Ethiopia", "Abebe", "accessCode");
		});
		assertThat(remindedFor(quiz)).isTrue();
		// nobody else: not the students, the teachers, the admin, other schools' people, and no link that is restricted, without academics, revoked or pending
		assertThat(this.jdbc.queryForObject("""
				select count(*) from notifications where school_id = ? and type_code = ? and user_id in (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""", Integer.class, g.schoolId(), TYPE,
				g.gRestricted().userId(), g.gNoAcademics().userId(), g.gRevoked().userId(), g.gPending().userId(), g.studentA1().userId(), g.studentA2().userId(),
				g.studentB1().userId(), g.lead().userId(), g.co().userId(), g.admin().userId(), g.outsider().userId())).isZero();

		// a pass later, even after the exam has opened, tells nobody again
		this.clock.advance(Duration.ofHours(30));
		this.reminders.remind();
		assertThat(reminded(g)).hasSize(3);
	}

	@Test
	void aLinkThatChangedBeforeThePassIsNotTold() throws Exception {
		G g = e("exam-remind-link");
		UUID quiz = exam(g, 3 * 60);
		this.jdbc.update("update student_guardians set custody_restricted = true where guardian_id = ?", g.gA1Second().userId());
		this.jdbc.update("update student_guardians set can_receive_notifications = false where guardian_id = ?", g.gA2().userId());
		this.reminders.remind();
		awaitReminders(g, 1);
		assertThat(reminded(g)).extracting((n) -> (UUID) n.get("user_id")).containsExactly(g.gA1().userId());
		assertThat(remindedFor(quiz)).isTrue();
	}

	@Test
	void anExamScheduledLessThanADayAheadIsRemindedAtOnce() throws Exception {
		G g = e("exam-remind-soon");
		exam(g, 90);
		this.reminders.remind();
		awaitReminders(g, 3);
	}

	@Test
	void aRescheduleReArmsTheReminderAndTakesTheOldOneBack() throws Exception {
		G g = e("exam-remind-move");
		UUID quiz = exam(g, 3 * 60);
		this.reminders.remind();
		awaitReminders(g, 3);

		// moved far away: the reminder says a time that is no longer true, so it leaves the inbox; nothing new until a day before
		call(HttpMethod.PUT, sitting(g, quiz), g.lead(), schedule(5 * 24 * 60), 200);
		settleEvents(g);
		await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(live(g)).isEmpty());
		this.reminders.remind();
		assertThat(reminded(g)).hasSize(3);

		// within a day of the new time: a new reminder with the new time, once
		this.clock.advance(Duration.ofDays(4).plusHours(1));
		this.reminders.remind();
		this.reminders.remind();
		awaitReminders(g, 6);
		assertThat(live(g)).hasSize(3);

		// moved again while the reminder stands: the job takes the old one back and tells again
		call(HttpMethod.PUT, sitting(g, quiz), g.lead(), schedule(3 * 60), 200);
		this.reminders.remind();
		awaitReminders(g, 9);
		settleEvents(g);
		assertThat(live(g)).hasSize(3);
	}

	@Test
	void aChangeThatKeepsTheOpeningTimeSendsNothingNew() throws Exception {
		G g = e("exam-remind-same");
		UUID quiz = exam(g, 3 * 60);
		this.reminders.remind();
		awaitReminders(g, 3);
		Instant opens = this.jdbc.queryForObject("select opens_at from exam_sittings where quiz_id = ?", java.sql.Timestamp.class, quiz).toInstant();
		// the same opening time, a different duration: not a new moment
		Map<String, Object> body = schedule(3 * 60);
		body.put("opensAt", opens.toString());
		body.put("closesAt", opens.plus(Duration.ofMinutes(100)).toString());
		call(HttpMethod.PUT, sitting(g, quiz), g.lead(), body, 200);
		settleEvents(g);
		this.reminders.remind();
		assertThat(live(g)).hasSize(3);
	}

	@Test
	void aCancelledExamIsNeverRemindedAndAReminderAlreadySentIsTakenBack() throws Exception {
		G g = e("exam-remind-cancel");
		UUID early = exam(g, 3 * 60);
		this.reminders.remind();
		awaitReminders(g, 3);
		call(HttpMethod.POST, sitting(g, early) + "/cancel", g.lead(), null, 204);
		settleEvents(g);
		await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(live(g)).isEmpty());

		G other = e("exam-remind-cancel-first");
		UUID quiz = exam(other, 4 * 60);
		call(HttpMethod.POST, sitting(other, quiz) + "/cancel", other.lead(), null, 204);
		this.reminders.remind();
		assertThat(reminded(other)).isEmpty();
	}

	@Test
	void nothingIsSentWhileExamsAreOffAndAnOpenOrClosedExamIsNotReminded() throws Exception {
		G g = e("exam-remind-off");
		UUID quiz = exam(g, 3 * 60);
		this.configuration.setFeatureOverride("exams", SettingScope.school(g.schoolId()), false, null, this.personas.platformAdmin().userId());
		this.reminders.remind();
		assertThat(reminded(g)).isEmpty();
		assertThat(remindedFor(quiz)).as("not marked as told").isFalse();
		this.configuration.setFeatureOverride("exams", SettingScope.school(g.schoolId()), true, null, this.personas.platformAdmin().userId());
		this.reminders.remind();
		awaitReminders(g, 3);

		G open = e("exam-remind-open");
		UUID started = exam(open, 10);
		this.clock.advance(Duration.ofMinutes(11));
		this.reminders.remind();
		assertThat(reminded(open)).as("it opened before the pass").isEmpty();
		assertThat(started).isNotNull();

		G closed = e("exam-remind-closed");
		UUID ended = exam(closed, 0);
		call(HttpMethod.POST, quizzes(closed, closed.class1A()) + "/" + ended + "/close", closed.lead(), null, 200);
		this.reminders.remind();
		assertThat(reminded(closed)).isEmpty();
	}

	@Test
	void theQuietHoursAndThePersonsOwnChoiceAreTheTypesFlags() {
		assertThat(this.jdbc.queryForMap("select defer_in_quiet_hours, user_can_disable, urgent_overrides_preferences from notification_types where code = ?", TYPE))
			.containsEntry("defer_in_quiet_hours", true)
			.containsEntry("user_can_disable", true)
			.containsEntry("urgent_overrides_preferences", false);
	}

}
