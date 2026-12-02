package com.nemaz.school.fees.application;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.fees.application.FeeModels.DiscountType;

/**
 * How discounts reduce the lines of one invoice (pure). Discounts are applied in the order given (creation order). A PERCENT
 * discount takes its share of the line's <em>original</em> amount (so 10% and 5% make 15%), a FIXED one takes up to its amount
 * from the matching lines in order; a discount with an item matches that item's line only, one without matches every line. A
 * line never goes below zero. Everything is integer minor units.
 */
final class DiscountMath {

	private DiscountMath() {
	}

	record Line(UUID feeItemId, long amountMinor) {
	}

	record Discount(UUID feeItemId, DiscountType type, Integer valueBps, Long amountMinor) {
	}

	/** The discount of each line, in the order of {@code lines}. */
	static List<Long> apply(List<Line> lines, List<Discount> discounts) {
		long[] remaining = new long[lines.size()];
		long[] given = new long[lines.size()];
		for (int i = 0; i < lines.size(); i++) {
			remaining[i] = lines.get(i).amountMinor();
		}
		for (Discount discount : discounts) {
			long budget = (discount.type() == DiscountType.FIXED) ? discount.amountMinor() : Long.MAX_VALUE;
			for (int i = 0; i < lines.size() && budget > 0; i++) {
				Line line = lines.get(i);
				if (discount.feeItemId() != null && !discount.feeItemId().equals(line.feeItemId())) {
					continue;
				}
				long wanted = (discount.type() == DiscountType.PERCENT)
						? Math.multiplyExact(line.amountMinor(), (long) discount.valueBps()) / 10_000L : budget;
				long taken = Math.min(wanted, remaining[i]);
				if (taken <= 0) {
					continue;
				}
				remaining[i] -= taken;
				given[i] += taken;
				if (discount.type() == DiscountType.FIXED) {
					budget -= taken;
				}
			}
		}
		List<Long> result = new ArrayList<>();
		for (long g : given) {
			result.add(g);
		}
		return result;
	}

}
