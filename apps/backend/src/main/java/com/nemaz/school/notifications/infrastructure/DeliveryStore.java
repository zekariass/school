package com.nemaz.school.notifications.infrastructure;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.common.id.Ids;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

/** {@code notification_deliveries}: one row per push device (or one per notification when there is none). */
@Component
public class DeliveryStore {

	public static final int MAX_ATTEMPTS = 3;

	private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
	};

	private static final String JOB_SELECT = """
			select d.id as delivery_id, d.notification_id, d.push_device_id, n.user_id, p.provider, p.push_token,
			       n.title, n.body, n.data::text as data, n.school_id, n.priority, d.attempt_count, p.web_p256dh, p.web_auth
			from notification_deliveries d
			join notifications n on n.id = d.notification_id
			join push_devices p on p.id = d.push_device_id
			where d.channel = 'PUSH' and p.revoked_at is null""";

	private final JdbcTemplate jdbc;

	private final NamedParameterJdbcTemplate named;

	private final JsonMapper json;

	DeliveryStore(JdbcTemplate jdbc, NamedParameterJdbcTemplate named, JsonMapper json) {
		this.jdbc = jdbc;
		this.named = named;
		this.json = json;
	}

	/** Creates the QUEUED row of a device; false when it already exists (redelivered event). */
	public boolean insertQueued(UUID notificationId, UUID deviceId, String provider, Instant now) {
		return insertQueued(notificationId, deviceId, provider, now, null);
	}

	/**
	 * Like {@link #insertQueued(UUID, UUID, String, Instant)}; with {@code notBefore} the push is held back (a
	 * notification inside the user's quiet hours) and goes out once that instant has passed ({@link #due}).
	 */
	public boolean insertQueued(UUID notificationId, UUID deviceId, String provider, Instant now, Instant notBefore) {
		return this.jdbc.update("""
				insert into notification_deliveries (id, notification_id, channel, push_device_id, provider, status, queued_at,
				                                     not_before)
				values (?, ?, 'PUSH', ?, ?, 'QUEUED', ?, ?)
				on conflict (notification_id, push_device_id) where push_device_id is not null do nothing""",
				Ids.newId(), notificationId, deviceId, provider, Timestamp.from(now),
				(notBefore != null) ? Timestamp.from(notBefore) : null) > 0;
	}

	/**
	 * Cancels the pushes of notifications of one source that are still held back (a withdrawn announcement must not wake
	 * anybody up after the fact). Pushes already sent are unaffected.
	 */
	public int suppressHeldBack(String sourceType, UUID sourceId, Instant now) {
		return this.jdbc.update("""
				update notification_deliveries d set status = 'SUPPRESSED', suppressed_reason = 'BLOCKED'
				from notifications n
				where n.id = d.notification_id and n.source_type = ? and n.source_id = ?
				  and d.status = 'QUEUED' and d.not_before is not null and d.not_before > ?""", sourceType, sourceId,
				Timestamp.from(now));
	}

	/** A SUPPRESSED row for a device (quiet hours) or, with a null device, for the whole notification. */
	public void insertSuppressed(UUID notificationId, UUID deviceId, String provider, String reason, Instant now) {
		if (deviceId != null) {
			this.jdbc.update("""
					insert into notification_deliveries (id, notification_id, channel, push_device_id, provider, status,
					                                     suppressed_reason, queued_at)
					values (?, ?, 'PUSH', ?, ?, 'SUPPRESSED', ?, ?)
					on conflict (notification_id, push_device_id) where push_device_id is not null do nothing""",
					Ids.newId(), notificationId, deviceId, provider, reason, Timestamp.from(now));
		}
		else {
			this.jdbc.update("""
					insert into notification_deliveries (id, notification_id, channel, status, suppressed_reason, queued_at)
					values (?, ?, 'PUSH', 'SUPPRESSED', ?, ?)
					on conflict (notification_id, channel) where push_device_id is null do nothing""", Ids.newId(),
					notificationId, reason, Timestamp.from(now));
		}
	}

	/**
	 * A SUPPRESSED row of the EMAIL channel for the whole notification (no address, an undeliverable address or the daily cap);
	 * unique per notification, so a redelivered event adds nothing. Sent e-mails are recorded by the e-mail outbox, not here.
	 */
	public void insertSuppressedEmail(UUID notificationId, String reason, Instant now) {
		this.jdbc.update("""
				insert into notification_deliveries (id, notification_id, channel, status, suppressed_reason, queued_at)
				values (?, ?, 'EMAIL', 'SUPPRESSED', ?, ?)
				on conflict (notification_id, channel) where push_device_id is null do nothing""", Ids.newId(), notificationId,
				reason, Timestamp.from(now));
	}

	/** QUEUED deliveries of these notifications whose device is still active and that are not held back. */
	public List<DeliveryJob> queuedFor(Collection<UUID> notificationIds, Instant now) {
		if (notificationIds.isEmpty()) {
			return List.of();
		}
		return this.named.query(JOB_SELECT
				+ " and d.status = 'QUEUED' and d.notification_id in (:ids) and (d.not_before is null or d.not_before <= :now)",
				new MapSqlParameterSource("ids", notificationIds).addValue("now", Timestamp.from(now)),
				(rs, i) -> job(rs));
	}

	/**
	 * Deliveries worth another attempt: QUEUED for over {@code queuedBefore} (the first attempt never
	 * finished), or FAILED with attempts left once the back-off (1 minute after the first failure, 5 after
	 * the second) has passed, or QUEUED and held back until a time that has now come (quiet hours). Notifications older
	 * than {@code freshAfter} (counted from the end of the hold for held-back pushes) are not worth a push any more.
	 */
	public List<DeliveryJob> due(Instant now, Instant queuedBefore, Instant freshAfter, int limit) {
		return this.named.query(JOB_SELECT + """
				 and coalesce(d.not_before, n.created_at) > :fresh and (
				   (d.status = 'QUEUED' and d.not_before is null and d.queued_at < :queuedBefore)
				   or (d.status = 'QUEUED' and d.not_before is not null and d.not_before <= :now)
				   or (d.status = 'FAILED' and d.receipt_state is null and d.attempt_count < :max and d.last_attempt_at +
				       case when d.attempt_count <= 1 then interval '1 minute' else interval '5 minutes' end <= :now))
				order by d.queued_at limit :limit""",
				new MapSqlParameterSource("fresh", Timestamp.from(freshAfter))
					.addValue("queuedBefore", Timestamp.from(queuedBefore))
					.addValue("max", MAX_ATTEMPTS)
					.addValue("now", Timestamp.from(now))
					.addValue("limit", limit),
				(rs, i) -> job(rs));
	}

	public void markSent(UUID deliveryId, String providerMessageId, Instant now) {
		this.jdbc.update("""
				update notification_deliveries set status = 'SENT', attempt_count = attempt_count + 1,
				  provider_message_id = ?, last_error = null, last_attempt_at = ?, sent_at = ?,
				  receipt_state = null, receipt_checked_at = null
				where id = ?""", providerMessageId, Timestamp.from(now), Timestamp.from(now), deliveryId);
	}

	public void markFailed(UUID deliveryId, String error, Instant now) {
		this.jdbc.update("""
				update notification_deliveries set status = 'FAILED', attempt_count = attempt_count + 1,
				  last_error = ?, last_attempt_at = ? where id = ?""", error, Timestamp.from(now), deliveryId);
	}

	/** Pending pushes of a device that now belongs to another user must not reach the new owner. */
	public int blockPendingOfDevice(UUID deviceId, UUID newOwnerId) {
		return this.jdbc.update("""
				update notification_deliveries d set status = 'SUPPRESSED', suppressed_reason = 'BLOCKED'
				from notifications n
				where n.id = d.notification_id and d.push_device_id = ? and n.user_id <> ?
				  and d.status in ('QUEUED', 'FAILED')""", deviceId, newOwnerId);
	}

	private DeliveryJob job(java.sql.ResultSet rs) throws java.sql.SQLException {
		String data = rs.getString("data");
		Map<String, Object> payload = new java.util.LinkedHashMap<>((data != null) ? this.json.readValue(data, MAP) : Map.of());
		// A push carries no inbox row, so the app learns the school here (a tap can then open the right school at once).
		UUID schoolId = rs.getObject("school_id", UUID.class);
		if (schoolId != null) {
			payload.putIfAbsent("schoolId", schoolId.toString());
		}
		return new DeliveryJob(rs.getObject("delivery_id", UUID.class), rs.getObject("notification_id", UUID.class),
				rs.getObject("push_device_id", UUID.class), rs.getObject("user_id", UUID.class),
				rs.getString("provider"), rs.getString("push_token"), rs.getString("title"), rs.getString("body"),
				payload, "URGENT".equals(rs.getString("priority")),
				rs.getInt("attempt_count"), rs.getString("web_p256dh"), rs.getString("web_auth"));
	}

	/** An Expo ticket whose receipt is due: {@code ticketId} is the id Expo gave when it accepted the push. */
	public record PendingReceipt(UUID deliveryId, UUID deviceId, String ticketId, Instant sentAt) {
	}

	/**
	 * Sent Expo pushes whose receipt can be read now: at least {@code minAge} old (Expo advises 15 minutes), not older than
	 * Expo keeps receipts ({@code maxAge}), not asked within {@code recheckAfter}. Oldest first.
	 */
	public List<PendingReceipt> pendingReceipts(Instant now, java.time.Duration minAge, java.time.Duration maxAge,
			java.time.Duration recheckAfter, int limit) {
		return this.jdbc.query("""
				select id, push_device_id, provider_message_id, sent_at from notification_deliveries
				where status = 'SENT' and provider = 'EXPO' and receipt_state is null and provider_message_id is not null
				  and sent_at <= ? and sent_at > ? and (receipt_checked_at is null or receipt_checked_at <= ?)
				order by sent_at limit ?""",
				(rs, i) -> new PendingReceipt(rs.getObject("id", UUID.class), rs.getObject("push_device_id", UUID.class),
						rs.getString("provider_message_id"), rs.getTimestamp("sent_at").toInstant()),
				Timestamp.from(now.minus(minAge)), Timestamp.from(now.minus(maxAge)),
				Timestamp.from(now.minus(recheckAfter)), limit);
	}

	/** Expo has not produced the receipt yet: asked again after the back-off. */
	public void markReceiptChecked(Collection<UUID> deliveryIds, Instant now) {
		if (deliveryIds.isEmpty()) {
			return;
		}
		this.named.update("update notification_deliveries set receipt_checked_at = :now where id in (:ids)",
				new MapSqlParameterSource("now", Timestamp.from(now)).addValue("ids", deliveryIds));
	}

	/** APNs or FCM accepted the push (receipt {@code ok}). */
	public void markDelivered(UUID deliveryId, Instant now) {
		this.jdbc.update("""
				update notification_deliveries set status = 'DELIVERED', delivered_at = ?, receipt_state = 'OK',
				  receipt_checked_at = ?, last_error = null
				where id = ? and status = 'SENT'""", Timestamp.from(now), Timestamp.from(now), deliveryId);
	}

	/** A final receipt error: FAILED and never sent again by the retry job. */
	public void markReceiptFailed(UUID deliveryId, String error, Instant now) {
		this.jdbc.update("""
				update notification_deliveries set status = 'FAILED', receipt_state = 'ERROR', receipt_checked_at = ?,
				  last_error = ? where id = ? and status = 'SENT'""", Timestamp.from(now), error, deliveryId);
	}

	/** A receipt error worth sending again (rate limited): FAILED with the retry back-off running. */
	public void markReceiptRetry(UUID deliveryId, String error, Instant now) {
		this.jdbc.update("""
				update notification_deliveries set status = 'FAILED', last_error = ?, last_attempt_at = ?,
				  receipt_checked_at = ? where id = ? and status = 'SENT'""", error, Timestamp.from(now),
				Timestamp.from(now), deliveryId);
	}

	/** Expo's receipt lifetime ended without a receipt: the push stays SENT (accepted, outcome unknown). */
	public int expireReceipts(Instant now, java.time.Duration maxAge) {
		return this.jdbc.update("""
				update notification_deliveries set receipt_state = 'EXPIRED', receipt_checked_at = ?
				where status = 'SENT' and provider = 'EXPO' and receipt_state is null and provider_message_id is not null
				  and sent_at <= ?""", Timestamp.from(now), Timestamp.from(now.minus(maxAge)));
	}

	/** Drops the ticket ids of pushes whose receipt was settled (or expired) more than {@code keep} ago. */
	public int purgeTicketIds(Instant now, java.time.Duration keep) {
		return this.jdbc.update("""
				update notification_deliveries set provider_message_id = null
				where provider = 'EXPO' and provider_message_id is not null and receipt_state is not null
				  and receipt_checked_at <= ?""", Timestamp.from(now.minus(keep)));
	}

	public record DeliveryJob(UUID deliveryId, UUID notificationId, UUID deviceId, UUID userId, String provider,
			String token, String title, String body, Map<String, Object> data, boolean urgent, int attemptCount,
			String webP256dh, String webAuth) {

		@Override
		public String toString() {
			return "DeliveryJob[" + this.deliveryId + ", " + this.provider + ", token redacted]";
		}

	}

}
