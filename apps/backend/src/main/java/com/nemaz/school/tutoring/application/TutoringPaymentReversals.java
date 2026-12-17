package com.nemaz.school.tutoring.application;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.payments.PayableReversal;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The tutoring side of a reversed payment of a lesson or a group enrolment (M29). Tutoring already has its own way of giving money back,
 * with its own rules (README "Refunds", D60): a refund is REQUESTED, APPROVED and RECORDED by finance with the reference of the return, and
 * the wallet takes the tutor's earning back (REVERSAL and COMMISSION_REVERSAL) when it is decided. A reversal here must never become a
 * second way that skips those rules, nor take the tutor's earning back twice. So the most conservative rule, run inside the payment core's
 * reversal transaction under the booking's (or enrolment's) row lock:
 * <ul>
 * <li>allowed only when tutoring's own RECORDED refunds of the payment add up to the whole payment and no refund of it is still REQUESTED
 * or APPROVED: the money went back through tutoring already, and marking the payment REVERSED only makes the payment row say so (no wallet
 * entry, no booking change, no notice);</li>
 * <li>otherwise 409 {@code tutoring.reversal_refund_first}: finance first records the refund (or the chargeback) through the tutoring
 * refund steps, which apply the wallet's reversal rules, and then marks the payment reversed.</li>
 * </ul>
 */
@Component
class TutoringPaymentReversals implements PayableReversal {

	private final JdbcClient jdbc;

	TutoringPaymentReversals(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public Set<String> payableTypes() {
		return Set.of(LessonPayments.PAYABLE_TYPE, GroupPayments.PAYABLE_TYPE);
	}

	private boolean refundedWhole(UUID paymentId) {
		return this.jdbc.sql("""
				select p.amount_minor = coalesce(sum(r.amount_minor) filter (where r.status = 'RECORDED' and r.currency_code = p.currency_code), 0)
				       and count(r.id) filter (where r.status <> 'RECORDED') = 0
				  from payments p left join tutoring_refunds r on r.payment_id = p.id
				 where p.id = :p
				 group by p.id, p.amount_minor, p.currency_code""")
			.param("p", paymentId)
			.query(Boolean.class)
			.optional()
			.orElse(false);
	}

	@Override
	public ReversalCheck check(UUID paymentId) {
		return refundedWhole(paymentId) ? ReversalCheck.allowed(List.of("TUTORING_ALREADY_REFUNDED"))
				: ReversalCheck.refused("tutoring.reversal_refund_first");
	}

	@Override
	public void reverse(Reversal reversal) {
		// the row every refund step of the payable locks, so no refund of it moves while we decide
		String table = LessonPayments.PAYABLE_TYPE.equals(reversal.payableType()) ? "tutoring_bookings" : "tutoring_group_enrolments";
		this.jdbc.sql("select id from " + table + " where id = :id for update").param("id", reversal.payableId()).query(UUID.class).optional();
		if (!refundedWhole(reversal.paymentId())) {
			throw ApiException.conflict("tutoring.reversal_refund_first");
		}
	}

}
