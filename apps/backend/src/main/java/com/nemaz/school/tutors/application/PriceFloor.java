package com.nemaz.school.tutors.application;

import java.math.BigDecimal;
import java.math.BigInteger;

/**
 * The price floor of an online lesson (docs/Tutor_Marketplace.md 6.2): the least a tutor may ask so that the commission covers the
 * classroom cost the provider bills the platform. Pure integer and {@link BigDecimal} arithmetic (no floating point), every rate is
 * an input (nothing here is a constant of the product).
 *
 * <pre>
 * cost_estimate   = rate_per_minute(media) x minutes x (paying_learners + 1) x safety_factor x exchange_rate
 * minimum_price   = cost_estimate / (commission_bps / 10000 x paying_learners)      per learner, per session
 * </pre>
 *
 * The result is in the minor units of the tutor's currency, rounded <b>up</b> (a floor that rounds down could let a lesson through at
 * a loss). The floor does not apply when the commission is off (the platform then carries the cost): the caller asks
 * {@link #applies(boolean, int)}.
 */
public final class PriceFloor {

	private static final BigInteger MICRO = BigInteger.valueOf(1_000_000L);

	private static final BigInteger BPS_DENOMINATOR = BigInteger.valueOf(10_000L);

	private static final BigInteger PERCENT = BigInteger.valueOf(100L);

	private PriceFloor() {
	}

	/**
	 * @param ratePerMinuteMicro the provider's price of one participant-minute for the media format, in millionths of the cost
	 * currency
	 * @param minutes the length of the session
	 * @param payingLearners 1 for an individual lesson; the minimum number of learners for a group class (at least 1)
	 * @param safetyFactorPct the safety factor in percent (150 = 1.5)
	 * @param commissionBps the commission in basis points (positive: use {@link #applies})
	 * @param exchangeRate units of the price currency for one unit of the cost currency (1 when they are the same currency)
	 * @param minorUnits decimal places of the price currency's minor unit (2 for cents, 0 for none)
	 */
	public record Inputs(long ratePerMinuteMicro, int minutes, int payingLearners, int safetyFactorPct, int commissionBps, BigDecimal exchangeRate,
			int minorUnits) {

		public Inputs {
			if (ratePerMinuteMicro < 0 || minutes <= 0 || payingLearners < 1 || safetyFactorPct < 1 || commissionBps < 1 || minorUnits < 0
					|| minorUnits > 6 || exchangeRate == null || exchangeRate.signum() <= 0) {
				throw new IllegalArgumentException("invalid price floor inputs");
			}
		}

	}

	/** Whether the floor is asked at all: only while the platform takes a commission (a rate of zero is no commission). */
	public static boolean applies(boolean commissionEnabled, int commissionBps) {
		return commissionEnabled && commissionBps > 0;
	}

	/** The estimated classroom cost of one session in millionths of the cost currency (rounded up). */
	public static long costMicro(long ratePerMinuteMicro, int minutes, int payingLearners, int safetyFactorPct) {
		BigInteger cost = BigInteger.valueOf(ratePerMinuteMicro)
			.multiply(BigInteger.valueOf(minutes))
			.multiply(BigInteger.valueOf((long) payingLearners + 1))
			.multiply(BigInteger.valueOf(safetyFactorPct));
		return ceilDiv(cost, PERCENT).longValueExact();
	}

	/** The least price per learner and session, in minor units of the price currency, rounded up. */
	public static long minimumMinor(Inputs in) {
		BigInteger costMicro = BigInteger.valueOf(costMicro(in.ratePerMinuteMicro(), in.minutes(), in.payingLearners(), in.safetyFactorPct()));
		// minimum (millionths of the cost currency) = cost x 10000 / (bps x learners), kept as a fraction until the last step
		// minor = ceil(cost x 10000 x rate x 10^minorUnits / (bps x learners x 10^6)), exact: the rate is unscaled / 10^scale
		BigDecimal rate = in.exchangeRate().stripTrailingZeros();
		BigInteger numerator = costMicro.multiply(BPS_DENOMINATOR).multiply(rate.unscaledValue()).multiply(BigInteger.TEN.pow(in.minorUnits()));
		BigInteger denominator = BigInteger.valueOf(in.commissionBps()).multiply(BigInteger.valueOf(in.payingLearners())).multiply(MICRO);
		if (rate.scale() > 0) {
			denominator = denominator.multiply(BigInteger.TEN.pow(rate.scale()));
		}
		else if (rate.scale() < 0) {
			numerator = numerator.multiply(BigInteger.TEN.pow(-rate.scale()));
		}
		return ceilDiv(numerator, denominator).longValueExact();
	}

	private static BigInteger ceilDiv(BigInteger numerator, BigInteger denominator) {
		BigInteger[] qr = numerator.divideAndRemainder(denominator);
		return (qr[1].signum() > 0) ? qr[0].add(BigInteger.ONE) : qr[0];
	}

}
