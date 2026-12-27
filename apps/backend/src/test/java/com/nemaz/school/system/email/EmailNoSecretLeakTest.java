package com.nemaz.school.system.email;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.notifications.NotificationRequest;
import com.nemaz.school.notifications.NotificationService;
import com.nemaz.school.support.AuthTestSupport;
import com.nemaz.school.system.EmailOutbox;
import com.nemaz.school.system.EmailOutbox.OutboxEmail;
import com.nemaz.school.system.EmailResult;
import com.nemaz.school.system.EmailTemplate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The canary of the e-mail machinery: a sign-in code, an address in full and the text of a message never reach a log line, an
 * audit row, an event of the event registry or the outbox, whatever the provider answers.
 */
@IntegrationTest
class EmailNoSecretLeakTest extends AuthTestSupport {

	@Autowired
	EmailOutbox outbox;

	@Autowired
	NotificationService notifications;

	private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

	private Logger root;

	@BeforeEach
	void capture() {
		this.messages.resetEmail();
		this.root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
		this.logs.start();
		this.root.addAppender(this.logs);
	}

	@AfterEach
	void release() {
		this.root.detachAppender(this.logs);
		this.messages.resetEmail();
	}

	private String allLogs() {
		StringBuilder out = new StringBuilder();
		for (ILoggingEvent event : List.copyOf(this.logs.list)) {
			out.append(event.getFormattedMessage()).append('\n');
			if (event.getThrowableProxy() != null) {
				out.append(event.getThrowableProxy().getMessage()).append('\n');
			}
		}
		return out.toString();
	}

	private int rowsMentioning(String table, String column, String needle) {
		return this.jdbc.queryForObject("select count(*) from " + table + " where cast(" + column + " as text) ilike ?", Integer.class,
				"%" + needle + "%");
	}

	@Test
	void aSignInCodeAndItsAddressStayOutOfLogsAuditEventsAndTheOutboxWhateverTheProviderAnswers() throws Exception {
		String email = "leak-" + Ids.newId().toString().substring(24) + "@example.org";
		user(null, email, "ACTIVE", true);
		this.messages.script(EmailResult.transientFailure("zeptomail_http_503"), EmailResult.rejectedAddress("zeptomail_invalid_address"));

		postJson("/api/v1/auth/otp/request", Map.of("email", email));
		await().during(Duration.ofMillis(1500)).atMost(Duration.ofSeconds(5)).until(() -> true);
		// a second request is delivered normally: this one has a code to look for
		postJson("/api/v1/auth/otp/request", Map.of("email", email));
		String code = this.messages.awaitCode(email);
		postJson("/api/v1/auth/otp/verify", Map.of("email", email, "code", code));

		assertThat(allLogs()).doesNotContain(code).doesNotContain(email);
		assertThat(rowsMentioning("audit_logs", "metadata", code)).isZero();
		assertThat(rowsMentioning("audit_logs", "metadata", email)).isZero();
		assertThat(rowsMentioning("audit_logs", "changes", email)).isZero();
		assertThat(rowsMentioning("event_publication", "serialized_event", code)).isZero();
		assertThat(rowsMentioning("event_publication", "serialized_event", email)).isZero();
		assertThat(rowsMentioning("email_outbox", "args", code)).isZero();
		assertThat(this.jdbc.queryForObject("select count(*) from email_outbox where template in ('SIGN_IN_CODE', 'INVITATION_CODE')",
				Integer.class)).isZero();
	}

	@Test
	void aQueuedMessageKeepsItsAddressAndTextOutOfLogsEventsAndAudit() {
		String email = "leak-" + Ids.newId().toString().substring(24) + "@example.org";
		UUID user = this.personas.createUser("leak-user", "ACTIVE");
		this.jdbc.update("update users set email = ?, email_verified_at = now() where id = ?", email, user);
		this.jdbc.update("insert into notification_preferences (user_id, type_code, channel, enabled) values (?, 'NEW_POST', 'EMAIL', true)", user);
		this.messages.script(EmailResult.transientFailure("zeptomail_http_500"), EmailResult.rejectedMessage("zeptomail_http_422"));

		this.notifications.notify(NotificationRequest.to("NEW_POST", user).args("Leakchild Zebra", "Teacher").build());
		await().atMost(Duration.ofSeconds(10)).until(() -> this.jdbc.queryForObject(
				"select count(*) from email_outbox where user_id = ? and attempts >= 1", Integer.class, user) == 1);
		this.clock.advance(Duration.ofMinutes(2));
		this.jdbc.update("update email_outbox set next_attempt_at = now() - interval '1 minute' where user_id = ?", user);

		String logged = allLogs();
		assertThat(logged).doesNotContain(email).doesNotContain("Leakchild Zebra");
		assertThat(rowsMentioning("audit_logs", "metadata", email)).isZero();
		assertThat(rowsMentioning("audit_logs", "metadata", "Leakchild")).isZero();
		assertThat(rowsMentioning("event_publication", "serialized_event", email)).isZero();
		// the notification event carries ids only
		assertThat(rowsMentioning("event_publication", "serialized_event", "Leakchild")).isZero();
	}

	@Test
	void everyRecordThatCarriesAnAddressOrATextPrintsNothing() {
		OutboxEmail mail = new OutboxEmail("k", EmailTemplate.NOTIFICATION, List.of("Secret title", "Secret body", "link"),
				"someone@example.org", UUID.randomUUID(), "en", "T", null);

		assertThat(mail.toString()).doesNotContain("someone").doesNotContain("Secret");
		assertThat(new com.nemaz.school.system.EmailMessage("someone@example.org", "Secret title", "Secret 123456", "<p>x</p>", "r").toString())
			.doesNotContain("someone").doesNotContain("Secret").doesNotContain("123456");
		assertThat(EmailResult.rejectedAddress("zeptomail_invalid_address").toString()).doesNotContain("@");
	}

}
