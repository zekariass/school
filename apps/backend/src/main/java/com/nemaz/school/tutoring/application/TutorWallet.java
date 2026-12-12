package com.nemaz.school.tutoring.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.tutoring.application.BookingModels.WalletBalance;
import com.nemaz.school.tutoring.application.BookingModels.WalletEntryView;
import com.nemaz.school.tutoring.application.BookingModels.WalletView;
import com.nemaz.school.tutoring.application.BookingStore.Booking;
import com.nemaz.school.tutors.TutorContacts;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The tutor's wallet (docs 4.6, 6.1): an <b>append-only</b> ledger ({@code tutor_wallet_entries}, trigger) and balances that are sums of
 * it, never a stored column. Each booking writes each kind of entry at most once (unique index), so settling, releasing and reversing
 * are idempotent: a second attempt writes nothing.
 * <ul>
 * <li><b>Completed</b>: {@code EARNING_PENDING} = kept − commission and {@code COMMISSION} = round_half_up(kept × bps / 10000), with the
 * rate copied when the lesson was paid. Provider costs are never deducted.</li>
 * <li><b>Released</b> after {@code tutoring.earnings_hold_days}: {@code EARNING_RELEASED} (pending to available).</li>
 * <li><b>Refunded after completion</b> (a dispute or the platform): {@code REVERSAL} of the net, from the available balance when it was
 * released (a negative available balance blocks payouts until earned back, M49) or from the pending one, and
 * {@code COMMISSION_REVERSAL}: no commission on a refunded lesson.</li>
 * </ul>
 */
@Service
public class TutorWallet {

	private final JdbcClient jdbc;

	private final TutorContacts tutors;

	TutorWallet(JdbcClient jdbc, TutorContacts tutors) {
		this.jdbc = jdbc;
		this.tutors = tutors;
	}

	// --- writing (inside the caller's transaction) ---------------------------------------------------

	/**
	 * The tutor's wallet lock (M49): a transaction-scoped advisory lock per tutor, taken by every <b>debit</b> of the available balance
	 * (a REVERSAL of a released earning, a PAYOUT) and by every payout step that reads a balance before acting on it. So a payout request
	 * and a refund after release never interleave: whichever comes second sees what the first wrote. Credits take no lock (they only
	 * add, and the release jobs touch many tutors in one transaction). It is always the last lock taken (after a booking, enrolment or
	 * payout row), so it adds no lock-order cycle.
	 */
	void lock(UUID tutorId) {
		this.jdbc.sql("select 1 from (select pg_advisory_xact_lock(hashtextextended(:k, 0))) as locked")
			.param("k", "tutor-wallet:" + tutorId)
			.query(Integer.class)
			.single();
	}

	private boolean entry(UUID tutorId, UUID bookingId, String type, long amount, String currency, Boolean fromReleased, Instant now) {
		if (amount <= 0) {
			return false;
		}
		if ("REVERSAL".equals(type) && Boolean.TRUE.equals(fromReleased)) {
			// a debit of the available balance: serialised with payout requests (credits need no lock: they only add)
			lock(tutorId);
		}
		return this.jdbc.sql("""
				insert into tutor_wallet_entries (tutor_id, booking_id, entry_type, amount_minor, currency_code, from_released, created_at)
				values (:t, :b, :type, :a, :c, :r, :now)
				on conflict (booking_id, entry_type) where booking_id is not null do nothing""")
			.param("t", tutorId)
			.param("b", bookingId)
			.param("type", type)
			.param("a", amount)
			.param("c", currency)
			.param("r", fromReleased)
			.param("now", BookingStore.ts(now))
			.update() == 1;
	}

	/** A lesson completed: the net earning (pending) and the platform's commission. */
	void earned(Booking b, Instant now) {
		int bps = (b.commissionBps() != null) ? b.commissionBps() : 0;
		long commission = LessonMoney.commission(b.priceMinor(), bps);
		entry(b.tutorId(), b.id(), "EARNING_PENDING", b.priceMinor() - commission, b.currencyCode(), null, now);
		entry(b.tutorId(), b.id(), "COMMISSION", commission, b.currencyCode(), null, now);
	}

	/** The dispute window passed: the net earning becomes available. False when it was released already or never earned. */
	boolean released(Booking b, Instant now) {
		Long pending = amount(b.id(), "EARNING_PENDING");
		if (pending == null || reversed(b.id())) {
			return false;
		}
		return entry(b.tutorId(), b.id(), "EARNING_RELEASED", pending, b.currencyCode(), null, now);
	}

	/** A completed lesson was refunded: its earning and commission are taken back (from available when released, else from pending). */
	void reverse(Booking b, Instant now) {
		Long pending = amount(b.id(), "EARNING_PENDING");
		Long commission = amount(b.id(), "COMMISSION");
		boolean fromReleased = amount(b.id(), "EARNING_RELEASED") != null;
		if (pending != null) {
			entry(b.tutorId(), b.id(), "REVERSAL", pending, b.currencyCode(), fromReleased, now);
		}
		if (commission != null) {
			entry(b.tutorId(), b.id(), "COMMISSION_REVERSAL", commission, b.currencyCode(), null, now);
		}
	}

	// --- group sessions (M47): one entry per enrolment, session and type ---------------------------------

	private boolean groupEntry(UUID tutorId, UUID enrolmentId, UUID sessionId, String type, long amount, String currency, Instant now) {
		return groupEntry(tutorId, enrolmentId, sessionId, type, amount, currency, null, now);
	}

	private boolean groupEntry(UUID tutorId, UUID enrolmentId, UUID sessionId, String type, long amount, String currency, Boolean fromReleased,
			Instant now) {
		if (amount <= 0) {
			return false;
		}
		if ("REVERSAL".equals(type) && Boolean.TRUE.equals(fromReleased)) {
			// a debit of the available balance (M47c): serialised with payout requests, as for a lesson
			lock(tutorId);
		}
		return this.jdbc.sql("""
				insert into tutor_wallet_entries (tutor_id, group_enrolment_id, group_session_id, entry_type, amount_minor, currency_code, from_released,
				                                  created_at)
				values (:t, :e, :s, :type, :a, :c, :r, :now)
				on conflict (group_enrolment_id, group_session_id, entry_type) where group_enrolment_id is not null do nothing""")
			.param("t", tutorId)
			.param("e", enrolmentId)
			.param("s", sessionId)
			.param("type", type)
			.param("a", amount)
			.param("c", currency)
			.param("r", fromReleased)
			.param("now", BookingStore.ts(now))
			.update() == 1;
	}

	private Long groupAmount(UUID enrolmentId, UUID sessionId, String type) {
		return this.jdbc.sql("select amount_minor from tutor_wallet_entries where group_enrolment_id = :e and group_session_id = :s and entry_type = :t")
			.param("e", enrolmentId)
			.param("s", sessionId)
			.param("t", type)
			.query(Long.class)
			.optional()
			.orElse(null);
	}

	/** Whether this enrolment's earning of the session was released (moved to the available balance). */
	boolean sessionReleased(UUID enrolmentId, UUID sessionId) {
		return groupAmount(enrolmentId, sessionId, "EARNING_RELEASED") != null;
	}

	/**
	 * Releases this enrolment's pending earning of the session (M47c: called by the release job and by a dispute decided for the tutor, both
	 * holding the enrolment's row lock and having checked that no dispute of it is open). False when it was released or reversed before, or
	 * never earned.
	 */
	boolean releaseSession(GroupStore.Enrolment e, UUID sessionId, Instant now) {
		Long pending = groupAmount(e.id(), sessionId, "EARNING_PENDING");
		if (pending == null || groupAmount(e.id(), sessionId, "REVERSAL") != null) {
			return false;
		}
		return groupEntry(e.tutorId(), e.id(), sessionId, "EARNING_RELEASED", pending, e.currencyCode(), null, now);
	}

	/**
	 * This enrolment's share of a taught session was refunded after it was settled (M47c: a dispute decided for the family, or a platform
	 * refund): its earning and commission are taken back, from the available balance when it was released (under the wallet lock), else
	 * from the pending one. Written when the refund is decided (M46's rule), once per enrolment, session and type.
	 */
	void reverseSession(GroupStore.Enrolment e, UUID sessionId, Instant now) {
		Long pending = groupAmount(e.id(), sessionId, "EARNING_PENDING");
		Long commission = groupAmount(e.id(), sessionId, "COMMISSION");
		boolean fromReleased = sessionReleased(e.id(), sessionId);
		if (pending != null) {
			groupEntry(e.tutorId(), e.id(), sessionId, "REVERSAL", pending, e.currencyCode(), fromReleased, now);
		}
		if (commission != null) {
			groupEntry(e.tutorId(), e.id(), sessionId, "COMMISSION_REVERSAL", commission, e.currencyCode(), null, now);
		}
	}

	/**
	 * A group session was taught: this enrolment's share of it, net of the commission copied when the enrolment was paid (pending), and the
	 * commission. False when it was written before.
	 */
	boolean earnedSession(GroupStore.Enrolment e, UUID sessionId, long share, Instant now) {
		int bps = (e.commissionBps() != null) ? e.commissionBps() : 0;
		long commission = LessonMoney.commission(share, bps);
		boolean written = groupEntry(e.tutorId(), e.id(), sessionId, "EARNING_PENDING", share - commission, e.currencyCode(), now);
		groupEntry(e.tutorId(), e.id(), sessionId, "COMMISSION", commission, e.currencyCode(), now);
		return written;
	}

	/** A pending group earning that may be due for release: the ledger row (for keyset paging), the enrolment and the session. */
	record GroupPending(UUID entryId, Instant createdAt, UUID enrolmentId, UUID sessionId) {
	}

	/**
	 * The pending group earnings written before {@code before} that were neither released nor reversed and whose enrolment and session have
	 * <b>no open dispute</b> (M47c: a dispute holds the share until operations decide), after the keyset ({@code afterAt}, {@code afterId});
	 * the caller releases each under the enrolment's row lock and asks again there.
	 */
	List<GroupPending> dueGroupEarnings(Instant before, Instant afterAt, UUID afterId, int limit) {
		return this.jdbc.sql("""
				select w.id, w.created_at, w.group_enrolment_id, w.group_session_id from tutor_wallet_entries w
				 where w.entry_type = 'EARNING_PENDING' and w.group_enrolment_id is not null and w.created_at <= :before
				   and (cast(:at as timestamptz) is null or (w.created_at, w.id) > (cast(:at as timestamptz), cast(:after as uuid)))
				   and not exists (select 1 from tutor_wallet_entries r where r.group_enrolment_id = w.group_enrolment_id
				                    and r.group_session_id = w.group_session_id and r.entry_type in ('EARNING_RELEASED', 'REVERSAL'))
				   and not exists (select 1 from tutoring_disputes d where d.group_enrolment_id = w.group_enrolment_id
				                    and d.group_session_id = w.group_session_id and d.status = 'OPEN')
				 order by w.created_at, w.id limit :n""")
			.param("before", BookingStore.ts(before))
			.param("at", BookingStore.ts(afterAt))
			.param("after", afterId)
			.param("n", limit)
			.query((rs, i) -> new GroupPending(Rows.uuid(rs, "id"), Rows.instant(rs, "created_at"), Rows.uuid(rs, "group_enrolment_id"),
					Rows.uuid(rs, "group_session_id")))
			.list();
	}

	// --- payouts (M49): one entry per request and type ------------------------------------------------

	/** A payout was recorded as PAID: the amount leaves the available balance. False when it was written before. */
	boolean paidOut(UUID tutorId, UUID payoutId, long amount, String currency, Instant now) {
		return payoutEntry(tutorId, payoutId, "PAYOUT", amount, currency, now);
	}

	/** A paid payout came back (FAILED): the amount is available again. False when it was written before. */
	boolean payoutReturned(UUID tutorId, UUID payoutId, long amount, String currency, Instant now) {
		return payoutEntry(tutorId, payoutId, "PAYOUT_RETURNED", amount, currency, now);
	}

	private boolean payoutEntry(UUID tutorId, UUID payoutId, String type, long amount, String currency, Instant now) {
		lock(tutorId);
		return this.jdbc.sql("""
				insert into tutor_wallet_entries (tutor_id, payout_request_id, entry_type, amount_minor, currency_code, created_at)
				values (:t, :p, :type, :a, :c, :now)
				on conflict (payout_request_id, entry_type) where payout_request_id is not null do nothing""")
			.param("t", tutorId)
			.param("p", payoutId)
			.param("type", type)
			.param("a", amount)
			.param("c", currency)
			.param("now", BookingStore.ts(now))
			.update() == 1;
	}

	/**
	 * The available balance of the tutor in one currency, summed from the ledger (released earnings, less reversals of released
	 * earnings, less payouts, plus returned payouts). The caller holds {@link #lock} when it acts on the answer.
	 */
	long available(UUID tutorId, String currency) {
		return balances(tutorId).stream().filter((b) -> b.currencyCode().equals(currency)).mapToLong(WalletBalance::availableMinor).findFirst().orElse(0L);
	}

	private Long amount(UUID bookingId, String type) {
		return this.jdbc.sql("select amount_minor from tutor_wallet_entries where booking_id = :b and entry_type = :t")
			.param("b", bookingId)
			.param("t", type)
			.query(Long.class)
			.optional()
			.orElse(null);
	}

	private boolean reversed(UUID bookingId) {
		return amount(bookingId, "REVERSAL") != null;
	}

	// --- reading -----------------------------------------------------------------------------------

	private void requireTutor(CurrentUser user) {
		if (!this.tutors.isTutor(user.userId())) {
			throw ApiException.notFound("tutor.profile_not_found");
		}
	}

	/** The balances per currency, summed from the ledger (also what tests compare with). */
	@Transactional(readOnly = true)
	public List<WalletBalance> balances(UUID tutorId) {
		return this.jdbc.sql("""
				select currency_code,
				       coalesce(sum(amount_minor) filter (where entry_type = 'EARNING_PENDING'), 0)
				     - coalesce(sum(amount_minor) filter (where entry_type = 'EARNING_RELEASED'), 0)
				     - coalesce(sum(amount_minor) filter (where entry_type = 'REVERSAL' and not from_released), 0) as pending,
				       coalesce(sum(amount_minor) filter (where entry_type = 'EARNING_RELEASED'), 0)
				     - coalesce(sum(amount_minor) filter (where entry_type = 'REVERSAL' and from_released), 0)
				     - coalesce(sum(amount_minor) filter (where entry_type = 'PAYOUT'), 0)
				     + coalesce(sum(amount_minor) filter (where entry_type = 'PAYOUT_RETURNED'), 0) as available,
				       coalesce(sum(amount_minor) filter (where entry_type = 'COMMISSION'), 0)
				     - coalesce(sum(amount_minor) filter (where entry_type = 'COMMISSION_REVERSAL'), 0) as commission,
				       coalesce(sum(amount_minor) filter (where entry_type = 'PAYOUT'), 0)
				     - coalesce(sum(amount_minor) filter (where entry_type = 'PAYOUT_RETURNED'), 0) as payouts
				  from tutor_wallet_entries where tutor_id = :t group by currency_code order by currency_code""")
			.param("t", tutorId)
			.query((rs, i) -> new WalletBalance(rs.getString("currency_code").trim(), rs.getLong("pending"), rs.getLong("available"),
					rs.getLong("commission"), rs.getLong("payouts")))
			.list();
	}

	@Transactional(readOnly = true)
	public WalletView wallet(CurrentUser user) {
		requireTutor(user);
		return new WalletView(balances(user.userId()));
	}

	@Transactional(readOnly = true)
	public CursorPage<WalletEntryView> entries(CurrentUser user, String cursor, Integer limit) {
		requireTutor(user);
		int n = Cursors.clampLimit(limit);
		Instant at = null;
		UUID after = null;
		if (cursor != null && !cursor.isBlank()) {
			List<String> parts = Cursors.decode(cursor, 2);
			try {
				at = Instant.parse(parts.get(0));
				after = UUID.fromString(parts.get(1));
			}
			catch (RuntimeException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
		}
		List<WalletEntryView> rows = this.jdbc.sql("""
				select id, entry_type, amount_minor, currency_code, from_released, booking_id, group_enrolment_id, group_session_id, created_at, payout_request_id
				  from tutor_wallet_entries
				 where tutor_id = :t and (cast(:at as timestamptz) is null or (created_at, id) < (:at, :after))
				 order by created_at desc, id desc limit :n""")
			.param("t", user.userId())
			.param("at", BookingStore.ts(at))
			.param("after", after)
			.param("n", n + 1)
			.query((rs, i) -> new WalletEntryView(Rows.uuid(rs, "id"), rs.getString("entry_type"), rs.getLong("amount_minor"),
					rs.getString("currency_code").trim(), (Boolean) rs.getObject("from_released"), Rows.uuid(rs, "booking_id"), Rows.uuid(rs, "group_enrolment_id"),
					Rows.uuid(rs, "group_session_id"), Rows.instant(rs, "created_at"), Rows.uuid(rs, "payout_request_id")))
			.list();
		return CursorPage.fromOverfetch(rows, n, (e) -> Cursors.encode(e.createdAt().toString(), e.id().toString()));
	}

}
