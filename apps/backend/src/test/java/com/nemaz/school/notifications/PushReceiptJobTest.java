package com.nemaz.school.notifications;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.notifications.application.DeliveryRetryJob;
import com.nemaz.school.notifications.application.PushReceiptJob;
import com.nemaz.school.notifications.domain.PushReceiptSource;
import com.nemaz.school.notifications.domain.PushReceiptSource.Receipt;
import com.nemaz.school.notifications.domain.PushReceiptSource.ReceiptUnavailableException;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/** Expo delivery receipts: DELIVERED, dead devices, rate limits, credential errors, missing receipts, purge. */
@IntegrationTest
class PushReceiptJobTest extends NotificationTestSupport {

	@Autowired
	PushReceiptJob job;

	@Autowired
	DeliveryRetryJob retry;

	@Autowired
	Clock clock;

	/** A source with scripted receipts that remembers what it was asked. */
	private static final class Scripted implements PushReceiptSource {

		final Map<String, Receipt> receipts = new HashMap<>();

		final List<List<String>> asked = new ArrayList<>();

		RuntimeException failure;

		@Override
		public Map<String, Receipt> fetch(List<String> ticketIds) {
			this.asked.add(List.copyOf(ticketIds));
			if (this.failure != null) {
				throw this.failure;
			}
			Map<String, Receipt> out = new HashMap<>();
			ticketIds.forEach((id) -> {
				if (this.receipts.containsKey(id)) {
					out.put(id, this.receipts.get(id));
				}
			});
			return out;
		}

	}

	/** One SENT Expo delivery, sent {@code age} ago, on a fresh device of a fresh user; returns the delivery id. */
	private record Seed(UUID delivery, UUID device, UUID notification, String ticket) {
	}

	private Seed seed(Duration age) {
		UUID user = user("en", null);
		UUID notification = notifyOne("TEST_NOTIFICATION", user);
		awaitDeliveries(notification); // NO_DEVICE: nothing is pushed yet
		String token = device(user);
		UUID device = deviceId(token);
		UUID delivery = Ids.newId();
		String ticket = "ticket-" + Ids.newId();
		Instant sentAt = this.clock.instant().minus(age);
		this.jdbc.update("""
				insert into notification_deliveries (id, notification_id, channel, push_device_id, provider, provider_message_id,
				                                     status, attempt_count, queued_at, sent_at, last_attempt_at)
				values (?, ?, 'PUSH', ?, 'EXPO', ?, 'SENT', 1, ?, ?, ?)""", delivery, notification, device, ticket,
				Timestamp.from(sentAt), Timestamp.from(sentAt), Timestamp.from(sentAt));
		return new Seed(delivery, device, notification, ticket);
	}

	private Map<String, Object> row(Seed seed) {
		return this.jdbc.queryForMap("select * from notification_deliveries where id = ?", seed.delivery());
	}

	@Test
	void theScheduledRunDoesNothingWithoutAnExpoProvider() {
		// the tests run with the log provider: there are no receipts to read, and that is not an error
		assertThat(this.job.pollReceipts()).isZero();
	}

	@Test
	void anOkReceiptMakesTheDeliveryDelivered() {
		Seed seed = seed(Duration.ofMinutes(20));
		Scripted source = new Scripted();
		source.receipts.put(seed.ticket(), new Receipt(true, null));

		this.job.poll(source);

		assertThat(source.asked.getFirst()).contains(seed.ticket());
		assertThat(row(seed)).containsEntry("status", "DELIVERED").containsEntry("receipt_state", "OK");
		assertThat(row(seed).get("delivered_at")).isNotNull();
		// settled: never asked again
		Scripted again = new Scripted();
		this.job.poll(again);
		assertThat(again.asked.stream().flatMap(List::stream)).doesNotContain(seed.ticket());
	}

	@Test
	void aPushYoungerThanFifteenMinutesIsNotAskedYet() {
		Seed seed = seed(Duration.ofMinutes(5));
		Scripted source = new Scripted();
		source.receipts.put(seed.ticket(), new Receipt(true, null));

		this.job.poll(source);

		assertThat(source.asked.stream().flatMap(List::stream)).doesNotContain(seed.ticket());
		assertThat(row(seed)).containsEntry("status", "SENT");
	}

	@Test
	void deviceNotRegisteredFailsTheDeliveryForGoodAndRevokesTheDevice() {
		Seed seed = seed(Duration.ofMinutes(30));
		Scripted source = new Scripted();
		source.receipts.put(seed.ticket(), new Receipt(false, "DeviceNotRegistered"));

		this.job.poll(source);

		assertThat(row(seed)).containsEntry("status", "FAILED")
			.containsEntry("receipt_state", "ERROR")
			.containsEntry("last_error", "DeviceNotRegistered");
		assertThat(this.jdbc.queryForObject("select revoked_at is not null from push_devices where id = ?", Boolean.class,
				seed.device())).isTrue();
		// the retry job leaves a final failure alone
		assertThat(this.retry.retryDue()).isGreaterThanOrEqualTo(0);
		assertThat(this.pushes.sent()).isEmpty();
	}

	@Test
	void aRateLimitedPushIsSentAgainByTheRetryJob() {
		Seed seed = seed(Duration.ofMinutes(30));
		Scripted source = new Scripted();
		source.receipts.put(seed.ticket(), new Receipt(false, "MessageRateExceeded"));

		this.job.poll(source);

		Map<String, Object> failed = row(seed);
		assertThat(failed).containsEntry("status", "FAILED").containsEntry("last_error", "MessageRateExceeded");
		assertThat(failed.get("receipt_state")).isNull();
		// the back-off after the first attempt is one minute: make it due and let the retry job send it
		this.jdbc.update("update notification_deliveries set last_attempt_at = ? where id = ?",
				Timestamp.from(this.clock.instant().minus(Duration.ofMinutes(2))), seed.delivery());
		this.retry.retryDue();
		assertThat(row(seed)).containsEntry("status", "SENT");
		assertThat(row(seed).get("receipt_state")).isNull();
	}

	@Test
	void credentialErrorsAreFinalAndMismatchedSenderIdsToo() {
		Seed credentials = seed(Duration.ofMinutes(30));
		Seed sender = seed(Duration.ofMinutes(30));
		Seed big = seed(Duration.ofMinutes(30));
		Scripted source = new Scripted();
		source.receipts.put(credentials.ticket(), new Receipt(false, "InvalidCredentials"));
		source.receipts.put(sender.ticket(), new Receipt(false, "MismatchSenderId"));
		source.receipts.put(big.ticket(), new Receipt(false, "MessageTooBig"));

		this.job.poll(source);

		for (Seed seed : List.of(credentials, sender, big)) {
			assertThat(row(seed)).containsEntry("status", "FAILED").containsEntry("receipt_state", "ERROR");
			// the device is fine: the problem is the app's credentials or the message
			assertThat(this.jdbc.queryForObject("select revoked_at is null from push_devices where id = ?", Boolean.class,
					seed.device())).isTrue();
		}
		assertThat(row(credentials)).containsEntry("last_error", "InvalidCredentials");
		assertThat(row(sender)).containsEntry("last_error", "MismatchSenderId");
	}

	@Test
	void aMissingReceiptIsAskedAgainLaterAndExpiresAfterADay() {
		Seed waiting = seed(Duration.ofMinutes(30));
		Seed old = seed(Duration.ofHours(25));
		Scripted source = new Scripted();

		this.job.poll(source);

		assertThat(row(waiting)).containsEntry("status", "SENT");
		assertThat(row(waiting).get("receipt_checked_at")).isNotNull();
		assertThat(row(waiting).get("receipt_state")).isNull();
		// asked once, not again within the recheck interval
		Scripted soon = new Scripted();
		this.job.poll(soon);
		assertThat(soon.asked.stream().flatMap(List::stream)).doesNotContain(waiting.ticket());
		// past Expo's receipt lifetime: given up, still SENT (accepted, outcome unknown)
		assertThat(source.asked.stream().flatMap(List::stream)).doesNotContain(old.ticket());
		assertThat(row(old)).containsEntry("status", "SENT").containsEntry("receipt_state", "EXPIRED");
	}

	@Test
	void aFailedReceiptRequestLeavesEverythingForTheNextRun() {
		Seed seed = seed(Duration.ofMinutes(30));
		Scripted source = new Scripted();
		source.failure = new ReceiptUnavailableException("expo_receipts_http_429", true);

		this.job.poll(source);

		assertThat(row(seed)).containsEntry("status", "SENT");
		assertThat(row(seed).get("receipt_checked_at")).isNull();
		Scripted next = new Scripted();
		next.receipts.put(seed.ticket(), new Receipt(true, null));
		this.job.poll(next);
		assertThat(row(seed)).containsEntry("status", "DELIVERED");
	}

	@Test
	void settledTicketIdsAreDroppedAfterThreeDays() {
		Seed seed = seed(Duration.ofMinutes(30));
		Scripted source = new Scripted();
		source.receipts.put(seed.ticket(), new Receipt(true, null));
		this.job.poll(source);
		assertThat(row(seed).get("provider_message_id")).isEqualTo(seed.ticket());

		this.jdbc.update("update notification_deliveries set receipt_checked_at = ? where id = ?",
				Timestamp.from(this.clock.instant().minus(Duration.ofDays(4))), seed.delivery());
		this.job.poll(new Scripted());

		assertThat(row(seed).get("provider_message_id")).isNull();
		assertThat(row(seed)).containsEntry("status", "DELIVERED");
	}

	@Test
	void moreThanAThousandTicketsGoInSeveralRequests() {
		UUID user = user("en", null);
		UUID notification = notifyOne("TEST_NOTIFICATION", user);
		awaitDeliveries(notification);
		UUID device = deviceId(device(user));
		Instant sentAt = this.clock.instant().minus(Duration.ofHours(2));
		// 1,001 deliveries need 1,001 notifications (one delivery per notification and device): insert them in bulk
		this.jdbc.update("""
				insert into notifications (id, user_id, type_code, title, priority, created_at)
				select uuidv7(), ?, 'TEST_NOTIFICATION', 't', 'NORMAL', ? from generate_series(1, 1001)""", user,
				Timestamp.from(sentAt));
		this.jdbc.update("""
				insert into notification_deliveries (id, notification_id, channel, push_device_id, provider, provider_message_id,
				                                     status, attempt_count, queued_at, sent_at, last_attempt_at)
				select uuidv7(), n.id, 'PUSH', ?, 'EXPO', 'bulk-' || n.id, 'SENT', 1, ?, ?, ?
				from notifications n where n.user_id = ? and n.title = 't'""", device, Timestamp.from(sentAt),
				Timestamp.from(sentAt), Timestamp.from(sentAt), user);
		Scripted source = new Scripted();

		this.job.poll(source);

		assertThat(source.asked).hasSize(2);
		assertThat(source.asked.getFirst()).hasSize(PushReceiptSource.MAX_IDS);
		assertThat(source.asked.get(1)).hasSize(1);
	}

}
