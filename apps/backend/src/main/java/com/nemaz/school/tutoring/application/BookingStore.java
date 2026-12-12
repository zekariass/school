package com.nemaz.school.tutoring.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.tutoring.application.BookingModels.BookingStatus;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The rows of individual lessons (M46): bookings, the tutor's time blocks and refunds. Every status change goes through
 * {@link #move}, which checks {@link LessonMoney#mayMove} (409 {@code tutoring.invalid_state} otherwise) on a row the caller locked; the
 * database trigger refuses the same moves. Nothing here decides who may act: the services do, before they call it.
 */
@Component
class BookingStore {

	/** The source type of a booking's block of the tutor's time. */
	static final String BLOCK_SOURCE = "BOOKING";

	private final JdbcClient jdbc;

	BookingStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	record Booking(UUID id, UUID learnerId, UUID bookedBy, UUID tutorId, UUID serviceId, String mediaFormat, Instant startsAt, Instant endsAt,
			String timeZone, int bufferMinutes, int durationMinutes, long priceMinor, String currencyCode, String countryCode, Integer commissionBps,
			BookingStatus status, Instant holdExpiresAt, UUID paymentId, Instant confirmedAt, Instant startedAt, Instant completedAt, String settlement,
			Instant cancelledAt, UUID cancelledBy, String cancelledByRole, String cancelReason, Instant createdAt, int rescheduleCount, Instant freeCancelUntil) {
	}

	static final String COLUMNS = """
			b.id, b.learner_id, b.booked_by, b.tutor_id, b.service_id, b.media_format, b.starts_at, b.ends_at, b.time_zone, b.buffer_minutes,
			b.duration_minutes, b.price_minor, b.currency_code, b.country_code, b.commission_bps, b.status, b.hold_expires_at, b.payment_id,
			b.confirmed_at, b.started_at, b.completed_at, b.settlement, b.cancelled_at, b.cancelled_by, b.cancelled_by_role, b.cancel_reason,
			b.created_at, b.reschedule_count, b.free_cancel_until""";

	static Booking row(ResultSet rs, int i) throws SQLException {
		return new Booking(Rows.uuid(rs, "id"), Rows.uuid(rs, "learner_id"), Rows.uuid(rs, "booked_by"), Rows.uuid(rs, "tutor_id"),
				Rows.uuid(rs, "service_id"), rs.getString("media_format"), Rows.instant(rs, "starts_at"), Rows.instant(rs, "ends_at"),
				rs.getString("time_zone"), rs.getInt("buffer_minutes"), rs.getInt("duration_minutes"), rs.getLong("price_minor"),
				rs.getString("currency_code").trim(), rs.getString("country_code").trim(), Rows.integer(rs, "commission_bps"),
				BookingStatus.valueOf(rs.getString("status")), Rows.instant(rs, "hold_expires_at"), Rows.uuid(rs, "payment_id"),
				Rows.instant(rs, "confirmed_at"), Rows.instant(rs, "started_at"), Rows.instant(rs, "completed_at"), rs.getString("settlement"),
				Rows.instant(rs, "cancelled_at"), Rows.uuid(rs, "cancelled_by"), rs.getString("cancelled_by_role"), rs.getString("cancel_reason"),
				Rows.instant(rs, "created_at"), rs.getInt("reschedule_count"), Rows.instant(rs, "free_cancel_until"));
	}

	Optional<Booking> find(UUID id, boolean lock) {
		if (id == null) {
			return Optional.empty();
		}
		return this.jdbc.sql("select " + COLUMNS + " from tutoring_bookings b where b.id = :id" + (lock ? " for update" : ""))
			.param("id", id)
			.query(BookingStore::row)
			.optional();
	}

	List<Booking> list(String where, java.util.Map<String, Object> params) {
		var statement = this.jdbc.sql("select " + COLUMNS + " from tutoring_bookings b " + where);
		for (var e : params.entrySet()) {
			statement = statement.param(e.getKey(), e.getValue());
		}
		return statement.query(BookingStore::row).list();
	}

	/** The tutor's no-overlap rule (tutor_time_blocks). */
	static final String TUTOR_OVERLAP = "ex_tutor_time_blocks_overlap";

	/** The learner's no-overlap rule (tutoring_bookings). */
	static final String LEARNER_OVERLAP = "ex_tutoring_bookings_learner";

	/** Which exclusion constraint refused a statement (SQLSTATE 23P01), or null for any other failure. */
	static String exclusionViolated(Throwable failure) {
		for (Throwable t = failure; t != null; t = t.getCause()) {
			if (t instanceof SQLException sql && "23P01".equals(sql.getSQLState())) {
				String message = String.valueOf(sql.getMessage());
				if (message.contains(TUTOR_OVERLAP)) {
					return TUTOR_OVERLAP;
				}
				// M47: a learner's group sessions are in the learner blocks, which the bookings' trigger also writes
				if (message.contains(LEARNER_OVERLAP) || message.contains(GroupStore.LEARNER_BLOCK_OVERLAP)) {
					return LEARNER_OVERLAP;
				}
				return "unknown";
			}
		}
		return null;
	}

	/**
	 * Whether a statement was chosen as the victim of a deadlock (SQLSTATE 40P01). Two transactions that insert conflicting rows under an
	 * exclusion constraint at the same instant can each wait for the other; the database then aborts one, which lost the race exactly as if
	 * the constraint had refused it.
	 */
	static boolean deadlock(Throwable failure) {
		for (Throwable t = failure; t != null; t = t.getCause()) {
			if (t instanceof SQLException sql && "40P01".equals(sql.getSQLState())) {
				return true;
			}
		}
		return false;
	}

	static Timestamp ts(Instant instant) {
		return (instant == null) ? null : Timestamp.from(instant);
	}

	// --- creating ----------------------------------------------------------------------------------

	/** The tutor's time, widened by the service's buffer; throws the database's exclusion violation when it overlaps an active block. */
	void insertBlock(UUID bookingId, UUID tutorId, Instant from, Instant to, Instant expiresAt) {
		this.jdbc.sql("""
				insert into tutor_time_blocks (tutor_id, period, source_type, source_id, expires_at)
				values (:t, tstzrange(:from, :to, '[)'), :type, :id, :exp)""")
			.param("t", tutorId)
			.param("from", ts(from))
			.param("to", ts(to))
			.param("type", BLOCK_SOURCE)
			.param("id", bookingId)
			.param("exp", ts(expiresAt))
			.update();
	}

	void insertHold(UUID id, UUID learnerId, UUID bookedBy, UUID tutorId, UUID serviceId, String mediaFormat, Instant startsAt, int duration, String zone,
			int buffer, long price, String currency, String country, Instant holdExpiresAt, Instant now) {
		this.jdbc.sql("""
				insert into tutoring_bookings (id, learner_id, booked_by, tutor_id, service_id, media_format, starts_at, ends_at, time_zone, buffer_minutes,
				                               duration_minutes, price_minor, currency_code, country_code, status, hold_expires_at, created_at, updated_at)
				values (:id, :l, :by, :t, :s, :m, :start, :end, :zone, :buffer, :duration, :price, :currency, :country, 'HELD', :hold, :now, :now)""")
			.param("id", id)
			.param("l", learnerId)
			.param("by", bookedBy)
			.param("t", tutorId)
			.param("s", serviceId)
			.param("m", mediaFormat)
			.param("start", ts(startsAt))
			.param("end", ts(startsAt.plusSeconds(60L * duration)))
			.param("zone", zone)
			.param("buffer", buffer)
			.param("duration", duration)
			.param("price", price)
			.param("currency", currency)
			.param("country", country)
			.param("hold", ts(holdExpiresAt))
			.param("now", ts(now))
			.update();
	}

	// --- moving --------------------------------------------------------------------------------------

	/**
	 * Moves a booking the caller locked from its current status to {@code to}, setting the given extra columns (SQL assignments with named
	 * parameters). A move that is not allowed is 409 {@code tutoring.invalid_state}.
	 */
	void move(Booking b, BookingStatus to, Instant now, String extraSet, Object... params) {
		if (!LessonMoney.mayMove(b.status(), to)) {
			throw ApiException.conflict("tutoring.invalid_state");
		}
		var statement = this.jdbc.sql("update tutoring_bookings set status = :to, updated_at = :now, version = version + 1"
				+ ((extraSet == null || extraSet.isBlank()) ? "" : ", " + extraSet) + " where id = :id and status = :from")
			.param("to", to.name())
			.param("from", b.status().name())
			.param("now", ts(now))
			.param("id", b.id());
		for (int i = 0; i < params.length; i += 2) {
			Object value = params[i + 1];
			statement = statement.param((String) params[i], (value instanceof Instant instant) ? ts(instant) : value);
		}
		if (statement.update() != 1) {
			throw ApiException.conflict("tutoring.invalid_state");
		}
	}

	/**
	 * Moves a CONFIRMED booking the caller locked to another start of the same length: the booking, the tutor's block (widened by the
	 * booking's own buffer) and the learner's block, in the caller's transaction. A clash is the database's exclusion violation (see
	 * {@link #exclusionViolated}); the caller turns it into a 409. {@code hold_expires_at} never passes the start (a check of the table).
	 */
	void reschedule(Booking b, Instant newStart, Instant now, int freeHours) {
		Instant newEnd = newStart.plusSeconds(60L * b.durationMinutes());
		Instant from = newStart.minusSeconds(60L * b.bufferMinutes());
		Instant to = newEnd.plusSeconds(60L * b.bufferMinutes());
		int moved = this.jdbc.sql("""
				update tutoring_bookings set starts_at = :s, ends_at = :e, hold_expires_at = least(hold_expires_at, :s), reschedule_count = reschedule_count + 1,
				       free_cancel_until = greatest(coalesce(free_cancel_until, starts_at - make_interval(hours => :h)), cast(:s as timestamptz) - make_interval(hours => :h)),
				       updated_at = :now, version = version + 1
				 where id = :id and status = 'CONFIRMED'""")
			.param("s", ts(newStart))
			.param("e", ts(newEnd))
			.param("h", freeHours)
			.param("now", ts(now))
			.param("id", b.id())
			.update();
		int block = this.jdbc.sql("update tutor_time_blocks set period = tstzrange(:from, :to, '[)') where source_type = :type and source_id = :id and active")
			.param("from", ts(from))
			.param("to", ts(to))
			.param("type", BLOCK_SOURCE)
			.param("id", b.id())
			.update();
		if (moved != 1 || block != 1) {
			throw ApiException.conflict("tutoring.invalid_state");
		}
		// the learner's block follows the booking (the bookings' trigger writes it, but only follows the status)
		this.jdbc.sql("update tutoring_learner_blocks set period = tstzrange(:s, :e, '[)') where source_type = 'BOOKING' and source_id = :id")
			.param("s", ts(newStart))
			.param("e", ts(newEnd))
			.param("id", b.id())
			.update();
	}

	// --- the tutor's time --------------------------------------------------------------------------

	/** The booking's block stops counting (it stays as a record). */
	void releaseBlock(UUID bookingId, Instant now) {
		this.jdbc.sql("""
				update tutor_time_blocks set active = false, released_at = :now
				 where source_type = :type and source_id = :id and active""")
			.param("now", ts(now))
			.param("type", BLOCK_SOURCE)
			.param("id", bookingId)
			.update();
	}

	/** A paid lesson's block no longer expires. */
	void keepBlock(UUID bookingId) {
		this.jdbc.sql("update tutor_time_blocks set expires_at = null where source_type = :type and source_id = :id and active")
			.param("type", BLOCK_SOURCE)
			.param("id", bookingId)
			.update();
	}

	/** A released block counts again (a late payment); throws the exclusion violation when its time was taken meanwhile. */
	void reactivateBlock(UUID bookingId) {
		this.jdbc.sql("""
				update tutor_time_blocks set active = true, released_at = null, expires_at = null
				 where source_type = :type and source_id = :id and not active""")
			.param("type", BLOCK_SOURCE)
			.param("id", bookingId)
			.update();
	}

	/**
	 * Holds that ran out (of one tutor, of one learner, or all when both are null) become EXPIRED and free their blocks. Called by the
	 * job and, for the tutor and learner of a new hold, just before it is written, so a slot is free at the instant its hold ends.
	 */
	List<UUID> expireHolds(Instant now, UUID tutorId, UUID learnerId, int limit) {
		List<UUID> ids = this.jdbc.sql("""
				update tutoring_bookings set status = 'EXPIRED', updated_at = :now, version = version + 1
				 where id in (select id from tutoring_bookings
				               where status = 'HELD' and hold_expires_at <= :now
				                 and (cast(:t as uuid) is null or tutor_id = :t) and (cast(:l as uuid) is null or learner_id = :l)
				               order by hold_expires_at limit :n for update skip locked)
				returning id""")
			.param("now", ts(now))
			.param("t", tutorId)
			.param("l", learnerId)
			.param("n", limit)
			.query(UUID.class)
			.list();
		for (UUID id : ids) {
			releaseBlock(id, now);
		}
		return ids;
	}

	// --- refunds -----------------------------------------------------------------------------------

	/** A refund of one payment (at most one per payment); false when the payment already has one. */
	boolean insertRefund(UUID bookingId, UUID paymentId, long amount, String currency, String reason, UUID requestedBy, Instant now) {
		return this.jdbc.sql("""
				insert into tutoring_refunds (booking_id, payment_id, amount_minor, currency_code, reason_code, requested_by, requested_at)
				values (:b, :p, :a, :c, :r, :by, :now)
				on conflict (payment_id) where group_session_id is null do nothing""")
			.param("b", bookingId)
			.param("p", paymentId)
			.param("a", amount)
			.param("c", currency)
			.param("r", reason)
			.param("by", requestedBy)
			.param("now", ts(now))
			.update() == 1;
	}

	/** Whether the payment has a refund (it was never kept). */
	boolean refunded(UUID paymentId) {
		return this.jdbc.sql("select exists (select 1 from tutoring_refunds where payment_id = :p)").param("p", paymentId).query(Boolean.class).single();
	}

}
