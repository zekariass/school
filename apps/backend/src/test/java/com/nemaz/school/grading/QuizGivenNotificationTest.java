package com.nemaz.school.grading;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** The "quiz given" notice: to the class's students once, generic, never to guardians and never for an exam. */
@IntegrationTest
class QuizGivenNotificationTest extends ExamTestSupport {

	@Autowired
	private ApplicationEventPublisher events;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@Test
	void openingAQuizTellsTheClassOnceWithTheSchoolNameOnly() throws Exception {
		G g = g("quiz-notice");
		UUID quiz = openQuiz(g, g.lead(), "title", "CANARY-QUIZ-TITLE");
		await().atMost(Duration.ofSeconds(20)).until(() -> !notices(g).isEmpty());
		settle(g.schoolId());

		// delivered again (at least once): nobody is told twice
		opened(g, quiz);
		settle(g.schoolId());

		List<Map<String, Object>> notices = notices(g);
		List<UUID> students = this.jdbc.queryForList("select student_id from class_students where class_id = ? and status = 'ACTIVE'", UUID.class, g.class1A());
		assertThat(students).isNotEmpty();
		assertThat(notices).extracting((n) -> (UUID) n.get("user_id")).containsExactlyInAnyOrderElementsOf(students);
		String school = this.jdbc.queryForObject("select name from schools where id = ?", String.class, g.schoolId());
		assertThat(notices).allSatisfy((n) -> {
			assertThat((String) n.get("body")).contains(school);
			assertThat((String) n.get("data")).contains("/quizzes");
			assertThat(n.toString()).doesNotContain("CANARY-QUIZ-TITLE", "Maths");
		});
	}

	@Test
	void anExamSittingIsNeverAnnounced() throws Exception {
		G g = e("quiz-notice-exam");
		UUID quiz = exam(g, 10);
		// even a stray event for it says nothing
		opened(g, quiz);
		settle(g.schoolId());
		assertThat(notices(g)).isEmpty();
	}

	private void opened(G g, UUID quiz) {
		new TransactionTemplate(this.transactionManager).executeWithoutResult((s) -> this.events.publishEvent(new QuizOpened(g.schoolId(), g.class1A(), quiz)));
	}

	private List<Map<String, Object>> notices(G g) {
		return this.jdbc.queryForList("select user_id, title, body, data::text as data from notifications where school_id = ? and type_code = 'QUIZ_GIVEN'",
				g.schoolId());
	}

}
