package com.nemaz.school.classroom.domain;

import java.math.BigInteger;

/**
 * The estimated provider cost of a seat, in micro-USD: rate per participant-minute (micro-USD, from the settings
 * {@code classroom.cost.*}) times the seconds billed (the provider bills from join to leave to the second), rounded half up. The
 * monthly free minutes are not subtracted here: they apply to the whole account and are a report's business. For reports only:
 * nothing is ever charged or deducted from this number.
 */
public final class CostEstimate {

	private static final BigInteger SIXTY = BigInteger.valueOf(60);

	private CostEstimate() {
	}

	public static long microUsd(long ratePerMinuteMicroUsd, long seconds) {
		if (ratePerMinuteMicroUsd <= 0 || seconds <= 0) {
			return 0;
		}
		BigInteger product = BigInteger.valueOf(ratePerMinuteMicroUsd).multiply(BigInteger.valueOf(seconds));
		BigInteger[] parts = product.divideAndRemainder(SIXTY);
		BigInteger result = (parts[1].shiftLeft(1).compareTo(SIXTY) >= 0) ? parts[0].add(BigInteger.ONE) : parts[0];
		return result.min(BigInteger.valueOf(Long.MAX_VALUE)).longValueExact();
	}

}
