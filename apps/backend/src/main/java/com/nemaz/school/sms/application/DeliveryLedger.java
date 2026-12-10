package com.nemaz.school.sms.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.common.id.Ids;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The delivery attempts ledger ({@code sms_delivery_attempts}, append-only): one SEND row per provider call or per message that
 * never reached a provider, and RECEIPT rows from delivery-receipt webhooks. A row holds the country, the provider, the purpose,
 * a masked number and its prefix, a status, the provider's message id, an error CODE, the cost the provider reported and the
 * time. It never holds the code, the text or the full number.
 */
@Component
public class DeliveryLedger {

	/** Statuses of SEND rows that reached a provider. */
	public static final List<String> CALLED = List.of("ACCEPTED", "REJECTED", "FAILED_TRANSIENT", "FAILED_PROVIDER");

	/** One SEND row to write. */
	public record Send(String countryCode, String providerId, String purpose, String phoneMasked, String numberPrefix, String status,
			String providerRef, String errorCode, String cost, Integer attemptNo) {
	}

	/** A SEND row as read back. */
	public record Attempt(UUID id, String countryCode, String providerId, String purpose, String status, String providerRef,
			String errorCode, Instant occurredAt) {
	}

	/** Counts per provider, country and status. */
	@Schema(name = "SmsStatusCount")
	public record StatusCount(@NotNull String providerId, @NotNull String countryCode, @NotNull String eventType,
			@NotNull String status, @NotNull long count) {
	}

	/** Counts of one error code per provider and country. */
	@Schema(name = "SmsErrorCount")
	public record ErrorCount(@NotNull String providerId, @NotNull String countryCode, @NotNull String errorCode, @NotNull long count) {
	}

	private final JdbcClient jdbc;

	private final Clock clock;

	DeliveryLedger(JdbcClient jdbc, Clock clock) {
		this.jdbc = jdbc;
		this.clock = clock;
	}

	/** Appends a SEND row and returns its id. {@code id} may be given when the provider was handed it as the client reference. */
	public UUID recordSend(UUID id, Send send) {
		UUID rowId = (id != null) ? id : Ids.newId();
		this.jdbc.sql("""
				insert into sms_delivery_attempts (id, event_type, occurred_at, country_code, provider_id, purpose, phone_masked,
				                                   number_prefix, status, provider_ref, error_code, cost_text, attempt_no)
				values (:id, 'SEND', :now, :country, :provider, :purpose, :masked, :prefix, :status, :ref, :error, :cost, :no)""")
			.param("id", rowId)
			.param("now", Timestamp.from(this.clock.instant()))
			.param("country", send.countryCode())
			.param("provider", send.providerId())
			.param("purpose", send.purpose())
			.param("masked", send.phoneMasked())
			.param("prefix", send.numberPrefix())
			.param("status", send.status())
			.param("ref", send.providerRef())
			.param("error", send.errorCode())
			.param("cost", send.cost())
			.param("no", send.attemptNo())
			.update();
		return rowId;
	}

	/** Appends a RECEIPT row for a SEND row; false when that receipt was already recorded (a replay). */
	public boolean recordReceipt(Attempt attempt, String status, String errorCode) {
		return this.jdbc.sql("""
				insert into sms_delivery_attempts (event_type, attempt_id, occurred_at, country_code, provider_id, purpose, status,
				                                   provider_ref, error_code)
				values ('RECEIPT', :attempt, :now, :country, :provider, :purpose, :status, :ref, :error)
				on conflict (attempt_id, status) where event_type = 'RECEIPT' do nothing""")
			.param("attempt", attempt.id())
			.param("now", Timestamp.from(this.clock.instant()))
			.param("country", attempt.countryCode())
			.param("provider", attempt.providerId())
			.param("purpose", attempt.purpose())
			.param("status", status)
			.param("ref", attempt.providerRef())
			.param("error", errorCode)
			.update() == 1;
	}

	public Optional<Attempt> findSend(UUID id) {
		return this.jdbc.sql("""
				select id, country_code, provider_id, purpose, status, provider_ref, error_code, occurred_at
				from sms_delivery_attempts where id = :id and event_type = 'SEND'""")
			.param("id", id)
			.query(DeliveryLedger::attempt)
			.optional();
	}

	/** The accepted SEND row a provider's message id belongs to. */
	public Optional<Attempt> findAcceptedByRef(String providerId, String providerRef) {
		return this.jdbc.sql("""
				select id, country_code, provider_id, purpose, status, provider_ref, error_code, occurred_at
				from sms_delivery_attempts
				where provider_id = :provider and provider_ref = :ref and event_type = 'SEND' and status = 'ACCEPTED'
				order by occurred_at desc limit 1""")
			.param("provider", providerId)
			.param("ref", providerRef)
			.query(DeliveryLedger::attempt)
			.optional();
	}

	/**
	 * Provider calls made for the country since {@code since} (accepted, rejected or failed: every one can be billed), of the given
	 * purposes or of all when {@code purposes} is null. The database side of the budget.
	 */
	public long callsSince(String countryCode, Instant since, List<String> purposes) {
		String sql = """
				select count(*) from sms_delivery_attempts
				where event_type = 'SEND' and status in ('ACCEPTED', 'REJECTED', 'FAILED_TRANSIENT', 'FAILED_PROVIDER')
				  and country_code = :country and occurred_at >= :since""" + ((purposes != null) ? " and purpose in (:purposes)" : "");
		JdbcClient.StatementSpec spec = this.jdbc.sql(sql).param("country", countryCode).param("since", Timestamp.from(since));
		if (purposes != null) {
			spec = spec.param("purposes", purposes);
		}
		Long n = spec.query(Long.class).single();
		return (n != null) ? n : 0;
	}

	public List<StatusCount> statusCounts(Instant since) {
		return this.jdbc.sql("""
				select coalesce(provider_id, '') as provider_id, coalesce(country_code, '') as country_code, event_type, status,
				       count(*) as n
				from sms_delivery_attempts where occurred_at >= :since
				group by 1, 2, 3, 4 order by 1, 2, 3, 4""")
			.param("since", Timestamp.from(since))
			.query((rs, i) -> new StatusCount(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getLong(5)))
			.list();
	}

	public List<ErrorCount> errorCounts(Instant since) {
		return this.jdbc.sql("""
				select coalesce(provider_id, '') as provider_id, coalesce(country_code, '') as country_code, error_code, count(*) as n
				from sms_delivery_attempts where occurred_at >= :since and error_code is not null
				group by 1, 2, 3 order by n desc, 1, 2, 3 limit 100""")
			.param("since", Timestamp.from(since))
			.query((rs, i) -> new ErrorCount(rs.getString(1), rs.getString(2), rs.getString(3), rs.getLong(4)))
			.list();
	}

	private static Attempt attempt(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		return new Attempt(rs.getObject("id", UUID.class), rs.getString("country_code"), rs.getString("provider_id"),
				rs.getString("purpose"), rs.getString("status"), rs.getString("provider_ref"), rs.getString("error_code"),
				rs.getTimestamp("occurred_at").toInstant());
	}

}
