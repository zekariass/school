package com.nemaz.school.tutoring.application;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.payments.Payable;
import com.nemaz.school.payments.PayableSource;
import com.nemaz.school.payments.PaymentFailed;
import com.nemaz.school.payments.PaymentSucceeded;
import com.nemaz.school.tutoring.application.GroupModels.EnrolmentStatus;
import com.nemaz.school.tutoring.application.GroupStore.Enrolment;
import com.nemaz.school.tutoring.application.GroupStore.Section;
import com.nemaz.school.tutoring.application.GroupStore.Session;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * An enrolment as a payable of the payment core ({@code GROUP_ENROLMENT}, payments README) and its settlement, built like the individual
 * lessons' ({@link LessonPayments}).
 * <ul>
 * <li><b>Who pays what:</b> only the booking adult, only a HELD enrolment whose hold has not run out, the snapshot amount (price per session
 * x sessions, taken when the place was held) in the snapshot currency, collected by the providers of the <b>tutor's</b> country, for the
 * platform (no school). Anybody else and an unknown id get "empty" (404). 409 {@code tutoring.payment_in_progress} while a success is
 * being settled, {@code tutoring.nothing_due} once paid, {@code tutoring.hold_expired} after the hold, {@code tutoring.payments_disabled}
 * when payments or group classes are off in the country.</li>
 * <li><b>Settling</b> ({@link PaymentSucceeded}, idempotent by payment id): under the section's row lock (the lock order of
 * {@link GroupLifecycle}), HELD becomes CONFIRMED with the commission rate in force (copied). A success after the hold ran out confirms the
 * enrolment again only while the section still takes enrolments, a place is free (held and paid places below the maximum: <b>never over
 * capacity</b>) and the learner's times are still free (the learner blocks are reactivated under a savepoint: the exclusion constraint
 * decides); otherwise the enrolment becomes REFUNDED with a refund record for finance. A success while the tutor is no longer in good
 * standing, the learner no longer usable or the minors rule no longer holds is refunded ({@code BASIS_GONE}); a second success of a paid
 * enrolment is refunded on its own.</li>
 * <li>{@link PaymentFailed} changes nothing but tells the family once.</li>
 * </ul>
 */
@Component
public class GroupPayments implements PayableSource {

	static final String PAYABLE_TYPE = "GROUP_ENROLMENT";

	private static final Logger log = LoggerFactory.getLogger(GroupPayments.class);

	private final JdbcClient jdbc;

	private final GroupStore store;

	private final GroupLifecycle lifecycle;

	private final GroupBasis basis;

	private final GroupNotices notices;

	private final LessonSettings settings;

	private final AuditLog audit;

	private final Clock clock;

	GroupPayments(JdbcClient jdbc, GroupStore store, GroupLifecycle lifecycle, GroupBasis basis, GroupNotices notices, LessonSettings settings, AuditLog audit,
			Clock clock) {
		this.jdbc = jdbc;
		this.store = store;
		this.lifecycle = lifecycle;
		this.basis = basis;
		this.notices = notices;
		this.settings = settings;
		this.audit = audit;
		this.clock = clock;
	}

	@Override
	public Set<String> payableTypes() {
		return Set.of(PAYABLE_TYPE);
	}

	/** A SUCCEEDED, verified payment of the enrolment that is neither its paying payment nor given back whole yet: being settled. */
	static final String SETTLING = """
			exists (select 1 from payments p
			         where p.group_enrolment_id = %1$s and p.status = 'SUCCEEDED' and p.verification_status = 'VERIFIED'
			           and p.id is distinct from (select x.payment_id from tutoring_group_enrolments x where x.id = %1$s)
			           and not exists (select 1 from tutoring_refunds r where r.payment_id = p.id and r.group_session_id is null))""";

	@Override
	@Transactional(readOnly = true)
	public Optional<Payable> resolveForPayer(UUID payerId, String payableType, UUID payableId) {
		if (payerId == null || payableId == null || !PAYABLE_TYPE.equals(payableType)) {
			return Optional.empty();
		}
		Enrolment e = this.store.findEnrolment(payableId, false).orElse(null);
		if (e == null || !payerId.equals(e.bookedBy())) {
			return Optional.empty();
		}
		boolean settling = this.jdbc.sql("select " + SETTLING.formatted(":id")).param("id", payableId).query(Boolean.class).single();
		if (settling) {
			throw ApiException.conflict("tutoring.payment_in_progress");
		}
		if (e.status() != EnrolmentStatus.HELD) {
			throw ApiException.conflict((e.status() == EnrolmentStatus.EXPIRED) ? "tutoring.hold_expired" : "tutoring.nothing_due");
		}
		if (!e.holdExpiresAt().isAfter(this.clock.instant())) {
			throw ApiException.conflict("tutoring.hold_expired");
		}
		if (!this.settings.enabled(e.countryCode()) || !this.settings.paymentsEnabled(e.countryCode()) || !this.settings.groupClassesEnabled(e.countryCode())) {
			throw ApiException.conflict("tutoring.payments_disabled");
		}
		return Optional.of(new Payable(PAYABLE_TYPE, e.id(), null, e.countryCode(), e.amountMinor(), e.currencyCode()));
	}

	// --- settling ------------------------------------------------------------------------------------

	@ApplicationModuleListener
	void on(PaymentSucceeded event) {
		if (!PAYABLE_TYPE.equals(event.payableType())) {
			return;
		}
		settle(event.paymentId(), event.payableId(), event.amountMinor(), event.currencyCode());
	}

	/** One settlement (also what tests call): idempotent by payment id. */
	@Transactional
	public void settle(UUID paymentId, UUID enrolmentId, long amountMinor, String currencyCode) {
		Instant now = this.clock.instant();
		Enrolment peek = this.store.findEnrolment(enrolmentId, false).orElse(null);
		if (peek == null) {
			log.warn("Tutoring: a succeeded payment {} names no group enrolment", paymentId);
			return;
		}
		// the lock order of the module: the section first, then the enrolment
		Section s = this.store.findSection(peek.sectionId(), true).orElseThrow();
		Enrolment e = this.store.findEnrolment(enrolmentId, true).orElseThrow();
		if (paymentId.equals(e.paymentId()) || this.store.refundedWhole(paymentId)) {
			return; // settled before: a redelivery
		}
		if (amountMinor != e.amountMinor() || !e.currencyCode().equals(currencyCode)) {
			refundOnly(e, paymentId, amountMinor, currencyCode, "AMOUNT_MISMATCH", now);
			return;
		}
		if ((e.status() == EnrolmentStatus.HELD || e.status() == EnrolmentStatus.EXPIRED) && !this.basis.holds(e, s)) {
			if (e.status() == EnrolmentStatus.HELD) {
				this.store.move(e, EnrolmentStatus.EXPIRED, now, null);
				this.store.setLearnerBlocks(e.id(), false, 0);
				e = this.store.findEnrolment(e.id(), true).orElseThrow();
			}
			refundExpired(e, paymentId, "BASIS_GONE", now);
			return;
		}
		if (e.status() == EnrolmentStatus.HELD && !e.holdExpiresAt().isAfter(now)) {
			// the hold ran out but the job has not expired it yet: the same full re-checks as a late payment (the place, the deadline, the
			// learner's times), never a confirmation on a hold that is over
			this.store.move(e, EnrolmentStatus.EXPIRED, now, null);
			this.store.setLearnerBlocks(e.id(), false, 0);
			e = this.store.findEnrolment(e.id(), true).orElseThrow();
		}
		switch (e.status()) {
			case HELD -> this.lifecycle.confirm(s, e, paymentId, now);
			case EXPIRED -> lateSuccess(s, e, paymentId, now);
			default -> refundOnly(e, paymentId, amountMinor, currencyCode, "DUPLICATE_PAYMENT", now);
		}
	}

	private void refundExpired(Enrolment e, UUID paymentId, String reason, Instant now) {
		this.store.move(e, EnrolmentStatus.REFUNDED, now, "payment_id = :p", "p", paymentId);
		this.store.insertRefund(e.id(), null, paymentId, e.amountMinor(), e.currencyCode(), reason, null, now);
		this.audit.record(AuditEntry.of("tutoring.group_enrolment.late_payment", AuditOutcome.SUCCESS).target("tutoring_group_enrolment", e.id())
			.metadata("outcome", reason));
	}

	/**
	 * The hold ran out before the money was confirmed. The place is the family's again only while the section takes enrolments (before its
	 * deadline and its first session), a place is free under the section's lock and the learner's times are free (a savepoint keeps the
	 * transaction usable when the learner blocks' constraint or the one-seat-per-learner index refuses); otherwise REFUNDED.
	 */
	private void lateSuccess(Section s, Enrolment e, UUID paymentId, Instant now) {
		boolean open = s.status().beforeStart() && now.isBefore(s.enrolmentDeadline());
		List<Session> sessions = this.store.sessions(s.id());
		boolean ahead = !sessions.isEmpty() && sessions.get(0).startsAt().isAfter(now);
		if (!open || !ahead || this.store.seatsTaken(s.id(), now) >= s.maxLearners()) {
			refundExpired(e, paymentId, "LATE_PAYMENT_SEAT_GONE", now);
			return;
		}
		this.jdbc.sql("savepoint tutoring_group_late_payment").update();
		try {
			this.store.setLearnerBlocks(e.id(), true, 0);
			this.lifecycle.confirm(s, e, paymentId, now);
			this.jdbc.sql("release savepoint tutoring_group_late_payment").update();
			this.audit.record(AuditEntry.of("tutoring.group_enrolment.late_payment", AuditOutcome.SUCCESS).target("tutoring_group_enrolment", e.id())
				.metadata("outcome", "CONFIRMED"));
			return;
		}
		catch (DataAccessException ex) {
			if (GroupStore.exclusionViolated(ex) == null && !GroupStore.duplicateSeat(ex)) {
				throw ex;
			}
			this.jdbc.sql("rollback to savepoint tutoring_group_late_payment").update();
		}
		refundExpired(this.store.findEnrolment(e.id(), true).orElseThrow(), paymentId, "LATE_PAYMENT_SEAT_GONE", now);
	}

	/** A payment that cannot pay for the enrolment (a second success, a wrong amount): owed back on its own; the enrolment is untouched. */
	private void refundOnly(Enrolment e, UUID paymentId, long amountMinor, String currencyCode, String reason, Instant now) {
		if (amountMinor <= 0) {
			return;
		}
		this.store.insertRefund(e.id(), null, paymentId, amountMinor, currencyCode, reason, null, now);
		this.audit.record(AuditEntry.of("tutoring.payment.refund_only", AuditOutcome.SUCCESS).target("tutoring_group_enrolment", e.id())
			.metadata("reason", reason)
			.metadata("payment", paymentId.toString()));
	}

	@ApplicationModuleListener
	void on(PaymentFailed event) {
		if (!PAYABLE_TYPE.equals(event.payableType())) {
			return;
		}
		this.store.findEnrolment(event.payableId(), false)
			.filter((e) -> e.status() == EnrolmentStatus.HELD)
			.ifPresent((e) -> this.notices.paymentFailed(e, event.paymentId()));
	}

}
