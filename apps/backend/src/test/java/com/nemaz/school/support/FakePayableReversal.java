package com.nemaz.school.support;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.payments.PayableReversal;

/**
 * The reversal side of the test payable {@link FakePayableSource#TYPE} (M29), registered through the payments SPI only: it counts how often
 * the core asked it to reverse each payment (a second call must never happen) and can refuse a payment with a code, as an owner that cannot
 * reverse safely does.
 */
public class FakePayableReversal implements PayableReversal {

	private final Map<UUID, AtomicInteger> reversed = new ConcurrentHashMap<>();

	private final Map<UUID, String> refusals = new ConcurrentHashMap<>();

	@Override
	public Set<String> payableTypes() {
		return Set.of(FakePayableSource.TYPE);
	}

	/** The owner refuses this payment's reversal with {@code code} (409). */
	public void refuse(UUID paymentId, String code) {
		this.refusals.put(paymentId, code);
	}

	public void allow(UUID paymentId) {
		this.refusals.remove(paymentId);
	}

	/** How many times the core called {@link #reverse} for the payment. */
	public int reversals(UUID paymentId) {
		AtomicInteger n = this.reversed.get(paymentId);
		return (n != null) ? n.get() : 0;
	}

	@Override
	public ReversalCheck check(UUID paymentId) {
		String code = this.refusals.get(paymentId);
		return (code != null) ? ReversalCheck.refused(code) : ReversalCheck.allowed(List.of("TEST_EFFECT"));
	}

	@Override
	public void reverse(Reversal reversal) {
		String code = this.refusals.get(reversal.paymentId());
		if (code != null) {
			throw ApiException.conflict(code);
		}
		this.reversed.computeIfAbsent(reversal.paymentId(), (id) -> new AtomicInteger()).incrementAndGet();
	}

}
