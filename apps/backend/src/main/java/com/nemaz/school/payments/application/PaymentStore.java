package com.nemaz.school.payments.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.payments.domain.PaymentMatch;
import com.nemaz.school.payments.domain.PaymentStatus;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Reads and writes of {@code payments} and {@code payment_transactions}. Callers own the transactions. */
@Component
class PaymentStore {

	private static final String COLUMNS = """
			id, payable_type, payable_id, school_id, country_code, payer_id, provider_code, amount_minor, currency_code, status,
			verification_status, merchant_reference, provider_reference, checkout_url, failure_reason, initiated_at, expires_at,
			completed_at, check_attempts""";

	private final JdbcClient jdbc;

	PaymentStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** One payment row. {@code toString} carries no reference or link. */
	record PaymentRow(UUID id, String payableType, UUID payableId, UUID schoolId, String countryCode, UUID payerId,
			String providerCode, long amountMinor, String currencyCode, PaymentStatus status, String verificationStatus,
			String merchantReference, String providerReference, String checkoutUrl, String failureReason, Instant initiatedAt,
			Instant expiresAt, Instant completedAt, int checkAttempts) {

		boolean mismatch() {
			return "MISMATCH".equals(this.verificationStatus);
		}

		/** Nothing automatic changes it any more: money confirmed, or a mismatch waiting for a person. */
		boolean final_() {
			return this.status.settled() || mismatch();
		}

		PaymentMatch.Expected expected() {
			return new PaymentMatch.Expected(this.merchantReference, this.providerReference, this.amountMinor, this.currencyCode);
		}

		@Override
		public String toString() {
			return "PaymentRow[" + this.id + " " + this.status + "]";
		}

	}

	Optional<PaymentRow> find(UUID id) {
		return this.jdbc.sql("select " + COLUMNS + " from payments where id = :id").param("id", id).query(PaymentStore::row).optional();
	}

	/**
	 * The row locked for the rest of the caller's transaction. {@code FOR NO KEY UPDATE} (M29): it serializes everybody who changes the
	 * payment (the verifier, a reversal, a discrepancy decision) exactly like {@code FOR UPDATE}, but lets an owner's insert of a row that
	 * references the payment (a fee allocation, a receipt, a platform invoice payment: their foreign keys take {@code FOR KEY SHARE}) go on.
	 * With {@code FOR UPDATE} a reversal (payment, then the owner's rows) and an owner's settlement (its rows, then the payment's key share)
	 * deadlocked.
	 */
	Optional<PaymentRow> lock(UUID id) {
		return this.jdbc.sql("select " + COLUMNS + " from payments where id = :id for no key update")
			.param("id", id)
			.query(PaymentStore::row)
			.optional();
	}

	Optional<PaymentRow> findLive(String payableType, UUID payableId) {
		return this.jdbc.sql("select " + COLUMNS
				+ " from payments where payable_type = :type and payable_id = :payable and status in ('INITIATED', 'PENDING')")
			.param("type", payableType)
			.param("payable", payableId)
			.query(PaymentStore::row)
			.optional();
	}

	Optional<PaymentRow> findByIdempotencyKey(String key) {
		return this.jdbc.sql("select " + COLUMNS + " from payments where idempotency_key = :key")
			.param("key", key)
			.query(PaymentStore::row)
			.optional();
	}

	Optional<UUID> findIdByMerchantReference(String providerCode, String merchantReference) {
		return this.jdbc.sql("select id from payments where provider_code = :provider and merchant_reference = :ref")
			.param("provider", providerCode)
			.param("ref", merchantReference)
			.query(UUID.class)
			.optional();
	}

	/** Inserts a new INITIATED payment; false when a unique rule (live payable, key, reference) already holds a row. */
	boolean insert(PaymentRow row, String idempotencyKey, Instant nextCheckAt) {
		int inserted = this.jdbc.sql("""
				insert into payments (id, payable_type, payable_id, school_id, country_code, payer_id, provider_code, amount_minor,
				                      currency_code, status, verification_status, merchant_reference, idempotency_key, initiated_at,
				                      expires_at, next_check_at)
				values (:id, :type, :payable, :school, :country, :payer, :provider, :amount, :currency, 'INITIATED', 'PENDING', :ref,
				        :key, :initiated, :expires, :next)
				on conflict do nothing""")
			.param("id", row.id())
			.param("type", row.payableType())
			.param("payable", row.payableId())
			.param("school", row.schoolId())
			.param("country", row.countryCode())
			.param("payer", row.payerId())
			.param("provider", row.providerCode())
			.param("amount", row.amountMinor())
			.param("currency", row.currencyCode())
			.param("ref", row.merchantReference())
			.param("key", idempotencyKey)
			.param("initiated", Timestamp.from(row.initiatedAt()))
			.param("expires", Timestamp.from(row.expiresAt()))
			.param("next", Timestamp.from(nextCheckAt))
			.update();
		return inserted == 1;
	}

	/** The checkout opened: PENDING with the provider's reference and link (only from INITIATED). */
	int markCheckoutOpened(UUID id, String providerReference, String checkoutUrl, Instant now) {
		return this.jdbc.sql("""
				update payments set status = 'PENDING', provider_reference = coalesce(provider_reference, :providerRef),
				       checkout_url = :url, updated_at = :now, version = version + 1
				where id = :id and status = 'INITIATED'""")
			.param("id", id)
			.param("providerRef", providerReference)
			.param("url", checkoutUrl)
			.param("now", Timestamp.from(now))
			.update();
	}

	void markSucceeded(UUID id, String providerReference, Instant now) {
		this.jdbc.sql("""
				update payments set status = 'SUCCEEDED', verification_status = 'VERIFIED', completed_at = :now, failure_reason = null,
				       provider_reference = coalesce(provider_reference, :providerRef), checkout_url = null, next_check_at = null,
				       last_checked_at = :now, updated_at = :now, version = version + 1
				where id = :id""")
			.param("id", id)
			.param("providerRef", providerReference)
			.param("now", Timestamp.from(now))
			.update();
	}

	void markMismatch(UUID id, String reason, Instant now) {
		this.jdbc.sql("""
				update payments set verification_status = 'MISMATCH', failure_reason = :reason, checkout_url = null, next_check_at = null,
				       last_checked_at = :now, updated_at = :now, version = version + 1
				where id = :id""").param("id", id).param("reason", reason).param("now", Timestamp.from(now)).update();
	}

	void markEnded(UUID id, PaymentStatus status, String reason, Instant now) {
		this.jdbc.sql("""
				update payments set status = :status, failure_reason = :reason, checkout_url = null, next_check_at = null,
				       last_checked_at = :now, updated_at = :now, version = version + 1
				where id = :id""")
			.param("id", id)
			.param("status", status.name())
			.param("reason", reason)
			.param("now", Timestamp.from(now))
			.update();
	}

	/** Nothing to conclude yet: when to ask again. */
	void scheduleNextCheck(UUID id, Instant now, Instant next) {
		this.jdbc.sql("""
				update payments set last_checked_at = :now, next_check_at = :next, check_attempts = check_attempts + 1
				where id = :id""").param("id", id).param("now", Timestamp.from(now)).param("next", Timestamp.from(next)).update();
	}

	void addTransaction(UUID paymentId, String type, String trigger, String providerTransactionRef, String providerStatus,
			Long amountMinor, String currencyCode, String outcome) {
		this.jdbc.sql("""
				insert into payment_transactions (payment_id, transaction_type, triggered_by, provider_transaction_ref, provider_status,
				                                  amount_minor, currency_code, outcome)
				values (:payment, :type, :trigger, :txRef, :status, :amount, :currency, :outcome)""")
			.param("payment", paymentId)
			.param("type", type)
			.param("trigger", trigger)
			.param("txRef", truncate(providerTransactionRef, 200))
			.param("status", providerStatus)
			.param("amount", amountMinor)
			.param("currency", (currencyCode != null && currencyCode.length() == 3) ? currencyCode : null)
			.param("outcome", outcome)
			.update();
	}

	static String truncate(String value, int max) {
		return (value == null || value.length() <= max) ? value : value.substring(0, max);
	}

	private static PaymentRow row(ResultSet rs, int i) throws SQLException {
		return new PaymentRow(Rows.uuid(rs, "id"), rs.getString("payable_type"), Rows.uuid(rs, "payable_id"),
				Rows.uuid(rs, "school_id"), rs.getString("country_code"), Rows.uuid(rs, "payer_id"), rs.getString("provider_code"),
				rs.getLong("amount_minor"), rs.getString("currency_code"), PaymentStatus.valueOf(rs.getString("status")),
				rs.getString("verification_status"), rs.getString("merchant_reference"), rs.getString("provider_reference"),
				rs.getString("checkout_url"), rs.getString("failure_reason"), Rows.instant(rs, "initiated_at"),
				Rows.instant(rs, "expires_at"), Rows.instant(rs, "completed_at"), rs.getInt("check_attempts"));
	}

}
