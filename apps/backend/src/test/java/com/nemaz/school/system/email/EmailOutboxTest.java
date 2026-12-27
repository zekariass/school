package com.nemaz.school.system.email;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.support.AuthTestSupport;
import com.nemaz.school.system.EmailOutbox;
import com.nemaz.school.system.EmailOutbox.OutboxEmail;
import com.nemaz.school.system.EmailOutbox.Queued;
import com.nemaz.school.system.EmailResult;
import com.nemaz.school.system.EmailTemplate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/**
 * The durable e-mail queue: first attempt after commit, retry with a back-off, maximum age and attempts, idempotency, the
 * undeliverable list, two workers, the retention purge, and that a final row keeps neither the address nor the arguments.
 */
@IntegrationTest
class EmailOutboxTest extends AuthTestSupport {

	@Autowired
	EmailOutbox outbox;

	@Autowired
	EmailOutboxService service;

	@Autowired
	EmailSuppressions suppressions;

	@BeforeEach
	void clean() {
		this.messages.resetEmail();
		this.jdbc.update("delete from email_outbox");
		this.jdbc.update("delete from email_suppressions");
	}

	@AfterEach
	void restore() {
		this.messages.resetEmail();
		this.clock.reset();
		this.jdbc.update("delete from email_outbox");
		this.jdbc.update("delete from email_suppressions");
	}

	private static String address() {
		return "outbox-" + Ids.newId().toString().substring(24) + "@example.org";
	}

	private OutboxEmail welcome(String key, String to, String language) {
		return new OutboxEmail(key, EmailTemplate.GUARDIAN_WELCOME, List.of("Hope School"), to, null, language, "TEST", null);
	}

	private Map<String, Object> row(String key) {
		return this.jdbc.queryForMap("select * from email_outbox where dedupe_key = ?", key);
	}

	private void awaitStatus(String key, String status) {
		await().atMost(Duration.ofSeconds(10)).until(() -> status.equals(row(key).get("status")));
	}

	@Test
	void aQueuedMessageIsSentAfterCommitInTheRecipientsLanguageAndLeavesNoAddressBehind() {
		String to = address();
		String key = "t:" + Ids.newId();

		assertThat(this.outbox.enqueue(welcome(key, to, "am"))).isEqualTo(Queued.QUEUED);

		awaitStatus(key, "SENT");
		assertThat(this.messages.emailsTo(to)).singleElement().satisfies((mail) -> {
			assertThat(mail.subject()).contains("Hope School").isNotEqualTo("Hope School added you on School");
			assertThat(mail.html()).contains("lang=\"am\"");
			assertThat(mail.reference()).isEqualTo(row(key).get("id").toString());
		});
		Map<String, Object> done = row(key);
		assertThat(done.get("to_address")).isNull();
		assertThat(done.get("args").toString()).isEqualTo("[]");
		assertThat(done.get("finished_at")).isNotNull();
		assertThat(done.get("provider_message_id")).isEqualTo("recorded");
	}

	@Test
	void queuingTheSameKeyTwiceSendsOneMessage() {
		String to = address();
		String key = "t:" + Ids.newId();

		assertThat(this.outbox.enqueue(welcome(key, to, "en"))).isEqualTo(Queued.QUEUED);
		assertThat(this.outbox.enqueue(welcome(key, to, "en"))).isEqualTo(Queued.DUPLICATE);

		awaitStatus(key, "SENT");
		this.service.dispatchDue();
		assertThat(this.messages.emailsTo(to)).hasSize(1);
		assertThat(this.jdbc.queryForObject("select count(*) from email_outbox where dedupe_key = ?", Integer.class, key)).isEqualTo(1);
	}

	@Test
	void aTransientFailureIsRetriedAfterTheBackOffAndNotBefore() {
		String to = address();
		String key = "t:" + Ids.newId();
		this.messages.script(EmailResult.transientFailure("zeptomail_http_503"));

		this.outbox.enqueue(welcome(key, to, "en"));

		await().atMost(Duration.ofSeconds(10)).until(() -> ((Number) row(key).get("attempts")).intValue() == 1
				&& "zeptomail_http_503".equals(row(key).get("last_error")));
		assertThat(row(key).get("status")).isEqualTo("PENDING");
		assertThat(this.messages.emailsTo(to)).isEmpty();
		// not due yet: the back-off after the first failure is a minute
		assertThat(this.service.dispatchDue()).isZero();
		this.clock.advance(Duration.ofMinutes(2));
		assertThat(this.service.dispatchDue()).isEqualTo(1);
		assertThat(row(key).get("status")).isEqualTo("SENT");
		assertThat(this.messages.emailsTo(to)).hasSize(1);
		assertThat(((Number) row(key).get("attempts")).intValue()).isEqualTo(2);
	}

	@Test
	void aMessageOlderThanTheMaximumAgeIsGivenUpAndForgotten() {
		String to = address();
		String key = "t:" + Ids.newId();
		this.messages.script(EmailResult.transientFailure("zeptomail_http_503"));
		this.outbox.enqueue(welcome(key, to, "en"));
		await().atMost(Duration.ofSeconds(10)).until(() -> ((Number) row(key).get("attempts")).intValue() == 1);

		this.clock.advance(Duration.ofHours(25));
		this.service.dispatchDue();

		Map<String, Object> done = row(key);
		assertThat(done.get("status")).isEqualTo("EXPIRED");
		assertThat(done.get("to_address")).isNull();
		assertThat(this.messages.emailsTo(to)).isEmpty();
	}

	@Test
	void afterTheMaximumNumberOfAttemptsTheMessageIsDead() {
		String to = address();
		String key = "t:" + Ids.newId();
		for (int i = 0; i < 8; i++) {
			this.messages.script(EmailResult.transientFailure("zeptomail_http_500"));
		}
		this.outbox.enqueue(welcome(key, to, "en"));
		await().atMost(Duration.ofSeconds(10)).until(() -> ((Number) row(key).get("attempts")).intValue() == 1);

		// the back-offs are 1 min, 5 min, 30 min, 2 h, then 6 h: make each retry due at once so the age limit is not what ends it
		for (int i = 0; i < 7; i++) {
			this.jdbc.update("update email_outbox set next_attempt_at = now() - interval '1 minute' where dedupe_key = ?", key);
			this.service.dispatchDue();
		}

		Map<String, Object> done = row(key);
		assertThat(done.get("status")).isEqualTo("DEAD");
		assertThat(done.get("last_error").toString()).startsWith("max_attempts:");
		assertThat(((Number) done.get("attempts")).intValue()).isEqualTo(8);
		assertThat(done.get("to_address")).isNull();
		assertThat(this.messages.emailsTo(to)).isEmpty();
	}

	@Test
	void anAddressTheProviderRefusesIsDeadAtOnceAndNeverMailedAgain() {
		String to = address();
		String key = "t:" + Ids.newId();
		this.messages.script(EmailResult.rejectedAddress("zeptomail_invalid_address"));

		this.outbox.enqueue(welcome(key, to, "en"));

		awaitStatus(key, "DEAD");
		assertThat(this.outbox.undeliverable(to)).isTrue();
		assertThat(this.outbox.undeliverable(to.toUpperCase())).isTrue();
		assertThat(this.jdbc.queryForObject("select reason from email_suppressions where address = ?", String.class, to))
			.isEqualTo("INVALID_ADDRESS");
		assertThat(this.outbox.enqueue(welcome("t:" + Ids.newId(), to, "en"))).isEqualTo(Queued.UNDELIVERABLE);
		assertThat(this.jdbc.queryForObject("select count(*) from email_outbox", Integer.class)).isEqualTo(1);
	}

	@Test
	void aMessageTheProviderRefusesForAnotherReasonIsDeadButTheAddressStaysUsable() {
		String to = address();
		String key = "t:" + Ids.newId();
		this.messages.script(EmailResult.rejectedMessage("zeptomail_http_422"));

		this.outbox.enqueue(welcome(key, to, "en"));

		awaitStatus(key, "DEAD");
		assertThat(this.outbox.undeliverable(to)).isFalse();
	}

	@Test
	void aSecretTemplateIsRefusedAndNothingIsWritten() {
		for (EmailTemplate secret : List.of(EmailTemplate.SIGN_IN_CODE, EmailTemplate.INVITATION_CODE, EmailTemplate.GUARDIAN_INVITATION)) {
			assertThatThrownBy(() -> this.outbox.enqueue(new OutboxEmail("t:" + Ids.newId(), secret, List.of("123456", "5", "x"),
					address(), null, "en", "TEST", null))).isInstanceOf(IllegalArgumentException.class);
		}
		assertThat(this.jdbc.queryForObject("select count(*) from email_outbox", Integer.class)).isZero();
	}

	@Test
	void withoutAProviderNothingIsQueuedAndTheCallerIsTold() {
		this.messages.setConfigured(false);

		assertThat(this.outbox.enqueue(welcome("t:" + Ids.newId(), address(), "en"))).isEqualTo(Queued.NOT_CONFIGURED);
		assertThat(this.outbox.enqueue(welcome("t:" + Ids.newId(), "not an address", "en"))).isEqualTo(Queued.NOT_CONFIGURED);
		this.messages.setConfigured(true);
		assertThat(this.outbox.enqueue(welcome("t:" + Ids.newId(), "not an address", "en"))).isEqualTo(Queued.INVALID);
		assertThat(this.jdbc.queryForObject("select count(*) from email_outbox", Integer.class)).isZero();
	}

	@Test
	void aRolledBackTransactionSendsNothing() {
		String to = address();
		String key = "t:" + Ids.newId();

		assertThatThrownBy(() -> this.tx.executeWithoutResult((status) -> {
			this.outbox.enqueue(welcome(key, to, "en"));
			throw new IllegalStateException("rollback");
		})).isInstanceOf(IllegalStateException.class);

		assertThat(this.jdbc.queryForObject("select count(*) from email_outbox where dedupe_key = ?", Integer.class, key)).isZero();
		assertThat(this.messages.nothingDelivered(to, Duration.ofMillis(500))).isTrue();
	}

	@Test
	void twoWorkersNeverSendTheSameMessageTwice() throws Exception {
		List<String> recipients = new ArrayList<>();
		this.messages.setConfigured(false);
		this.messages.setConfigured(true);
		// written directly (as if the first attempts had been interrupted), so that only the workers send them
		for (int i = 0; i < 60; i++) {
			String to = address();
			recipients.add(to);
			this.jdbc.update("""
					insert into email_outbox (id, dedupe_key, template, args, locale, to_address, status, next_attempt_at, expires_at)
					values (?, ?, 'GUARDIAN_WELCOME', '["Hope School"]'::jsonb, 'en', ?, 'PENDING', now() - interval '1 minute',
					        now() + interval '1 hour')""", Ids.newId(), "two:" + Ids.newId(), to);
		}
		ExecutorService pool = Executors.newFixedThreadPool(2);
		CountDownLatch go = new CountDownLatch(1);
		List<Future<Integer>> runs = new ArrayList<>();
		for (int i = 0; i < 2; i++) {
			runs.add(pool.submit(() -> {
				go.await();
				return this.service.dispatchDue();
			}));
		}
		go.countDown();
		int attempted = 0;
		for (Future<Integer> run : runs) {
			attempted += run.get();
		}
		pool.shutdown();

		assertThat(attempted).isEqualTo(60);
		for (String to : recipients) {
			assertThat(this.messages.emailsTo(to)).as(to).hasSize(1);
		}
		assertThat(this.jdbc.queryForObject("select count(*) from email_outbox where status = 'SENT'", Integer.class)).isEqualTo(60);
	}

	@Test
	void aClaimedRowIsLeasedSoACrashedWorkerLeavesItDueAgainLater() {
		String to = address();
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into email_outbox (id, dedupe_key, template, args, locale, to_address, status, next_attempt_at, expires_at, attempts)
				values (?, ?, 'STAFF_WELCOME', '["Hope School"]'::jsonb, 'en', ?, 'PENDING', now() - interval '1 minute', now() + interval '12 hours', 1)""",
				id, "lease:" + id, to);
		// a worker that died after claiming moved next_attempt_at five minutes ahead; nothing else touches the row now
		this.jdbc.update("update email_outbox set next_attempt_at = now() + interval '5 minutes' where id = ?", id);

		assertThat(this.service.dispatchDue()).isZero();
		this.clock.advance(Duration.ofMinutes(6));
		assertThat(this.service.dispatchDue()).isEqualTo(1);
		assertThat(this.messages.emailsTo(to)).hasSize(1);
	}

	@Test
	void thePurgeDeletesFinishedRowsAndOldSuppressionsAndKeepsPendingOnes() {
		UUID oldDone = Ids.newId();
		UUID recentDone = Ids.newId();
		UUID pending = Ids.newId();
		this.jdbc.update("""
				insert into email_outbox (id, dedupe_key, template, locale, status, next_attempt_at, expires_at, finished_at)
				values (?, 'purge-old', 'GUARDIAN_WELCOME', 'en', 'SENT', now(), now(), now() - interval '40 days')""", oldDone);
		this.jdbc.update("""
				insert into email_outbox (id, dedupe_key, template, locale, status, next_attempt_at, expires_at, finished_at)
				values (?, 'purge-recent', 'GUARDIAN_WELCOME', 'en', 'SENT', now(), now(), now() - interval '2 days')""", recentDone);
		this.jdbc.update("""
				insert into email_outbox (id, dedupe_key, template, locale, to_address, status, next_attempt_at, expires_at)
				values (?, 'purge-pending', 'GUARDIAN_WELCOME', 'en', 'p@example.org', 'PENDING', now() + interval '1 hour', now() + interval '2 hours')""", pending);
		this.jdbc.update("""
				insert into email_suppressions (address, reason, source, last_event_at) values
				('old-bounce@example.org', 'HARD_BOUNCE', 'WEBHOOK', now() - interval '800 days'),
				('new-bounce@example.org', 'HARD_BOUNCE', 'WEBHOOK', now())""");

		assertThat(this.service.purge()).isEqualTo(2);

		assertThat(this.jdbc.queryForList("select dedupe_key from email_outbox order by dedupe_key", String.class))
			.containsExactly("purge-pending", "purge-recent");
		assertThat(this.suppressions.contains("old-bounce@example.org")).isFalse();
		assertThat(this.suppressions.contains("new-bounce@example.org")).isTrue();
	}

	@Test
	void theRecentCountFeedsTheDailyCap() {
		UUID user = this.personas.createUser("email-cap", "ACTIVE");
		for (int i = 0; i < 3; i++) {
			this.outbox.enqueue(new OutboxEmail("cap:" + Ids.newId(), EmailTemplate.NOTIFICATION, List.of("t", "b", "l"), address(), user,
					"en", "TEST", null));
		}
		assertThat(this.outbox.recentCount(user, EmailTemplate.NOTIFICATION, 24)).isEqualTo(3);
		assertThat(this.outbox.recentCount(user, EmailTemplate.GUARDIAN_WELCOME, 24)).isZero();
		this.clock.advance(Duration.ofHours(25));
		assertThat(this.outbox.recentCount(user, EmailTemplate.NOTIFICATION, 24)).isZero();
	}

}
