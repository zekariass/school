package com.nemaz.school.subscriptions;

import java.util.ArrayList;
import java.util.List;

/**
 * The arithmetic of a school's yearly price (M31), pure and in whole minor units of the price's currency (no floating point anywhere).
 * Three modes, chosen per price version by the platform:
 * <ul>
 * <li><b>FLAT</b>: the version's amount, whatever the size.</li>
 * <li><b>BAND</b>: the size band the student count falls in gives the list amount; the band's discount (basis points) is taken off
 * it. Bands cover every count (the first starts at 0, the last is open), so a count always has exactly one band.</li>
 * <li><b>PER_STUDENT</b>: every student costs the version's amount; the tiers are <b>graduated</b> volume discounts: student number
 * {@code k} (1, 2, ...) is in the tier whose {@code [min, max]} holds {@code k}, and that tier's discount applies to the students in it
 * only. So one more student never lowers the price (no cliff at a tier's edge), and the more students, the lower the average.</li>
 * </ul>
 * Then the school's own discount (basis points, set by a platform billing person) is taken off what is left. Every percentage is
 * rounded <b>half up to the minor unit</b> separately ({@code (amount × bp + 5000) / 10000}): per tier for the size discount, once for
 * the school's discount. What is charged is {@code list − size discount − school discount}, never below zero.
 */
public final class SchoolPriceCalculator {

	/** 100 % in basis points. */
	public static final int FULL_BP = 10_000;

	private SchoolPriceCalculator() {
	}

	/** How a price version prices a school. */
	public enum Mode {

		FLAT, BAND, PER_STUDENT

	}

	/**
	 * One tier of a version: students {@code [minStudents, maxStudents]} ({@code maxStudents} null = no upper bound), the band's amount
	 * (BAND only) and the discount in basis points.
	 */
	public record Tier(int minStudents, Integer maxStudents, Long amountMinor, int discountBp) {

		boolean holds(int n) {
			return n >= this.minStudents && (this.maxStudents == null || n <= this.maxStudents);
		}

	}

	/**
	 * One line of the breakdown: the tier, how many students it priced (BAND: the whole count), the unit amount (PER_STUDENT: one
	 * student; BAND: the band; FLAT: the price), the list subtotal and the discount taken off it.
	 */
	public record Line(int minStudents, Integer maxStudents, int students, long unitAmountMinor, int discountBp, long subtotalMinor,
			long discountMinor) {
	}

	/** The whole price: list, the size discount, the school's discount and what is charged, with the lines that made it. */
	public record Breakdown(Mode mode, int students, long listAmountMinor, long sizeDiscountMinor, int schoolDiscountBp, long schoolDiscountMinor,
			long amountMinor, List<Line> lines) {

		public Breakdown {
			lines = List.copyOf(lines);
		}

	}

	/**
	 * The price of one period for {@code students} students.
	 * @param mode how the version prices
	 * @param amountMinor FLAT: the price; PER_STUDENT: the price of one student; BAND: unused
	 * @param tiers the version's tiers, ordered by {@code minStudents} (empty for FLAT); they must cover every count (see
	 * {@link #validate})
	 * @param schoolDiscountBp the school's own discount, 0 when it has none
	 * @throws IllegalArgumentException for a negative count, a discount outside 0..10000, or tiers that do not cover the count
	 * @throws ArithmeticException when an amount overflows (prices are capped far below that)
	 */
	public static Breakdown calculate(Mode mode, long amountMinor, List<Tier> tiers, int students, int schoolDiscountBp) {
		if (students < 0) {
			throw new IllegalArgumentException("A student count is never negative");
		}
		if (schoolDiscountBp < 0 || schoolDiscountBp > FULL_BP) {
			throw new IllegalArgumentException("A discount is between 0 and 10000 basis points");
		}
		List<Line> lines = new ArrayList<>();
		long list;
		long size;
		switch (mode) {
			case FLAT -> {
				list = amountMinor;
				size = 0;
				lines.add(new Line(0, null, students, amountMinor, 0, amountMinor, 0));
			}
			case BAND -> {
				Tier band = tiers.stream().filter((t) -> t.holds(students)).findFirst()
					.orElseThrow(() -> new IllegalArgumentException("No band holds " + students + " students"));
				list = band.amountMinor();
				size = percent(list, band.discountBp());
				lines.add(new Line(band.minStudents(), band.maxStudents(), students, band.amountMinor(), band.discountBp(), list, size));
			}
			case PER_STUDENT -> {
				list = 0;
				size = 0;
				int priced = 0;
				for (Tier tier : tiers) {
					if (priced >= students) {
						break;
					}
					// students numbered max(min, 1) .. min(max, count) are in this tier
					int first = Math.max(tier.minStudents(), 1);
					int last = (tier.maxStudents() == null) ? students : Math.min(tier.maxStudents(), students);
					if (last < first) {
						continue;
					}
					int n = last - first + 1;
					long subtotal = Math.multiplyExact(amountMinor, (long) n);
					long discount = percent(subtotal, tier.discountBp());
					list = Math.addExact(list, subtotal);
					size = Math.addExact(size, discount);
					priced += n;
					lines.add(new Line(tier.minStudents(), tier.maxStudents(), n, amountMinor, tier.discountBp(), subtotal, discount));
				}
				if (priced != students) {
					throw new IllegalArgumentException("The tiers do not cover " + students + " students");
				}
			}
			default -> throw new IllegalArgumentException("Unknown mode " + mode);
		}
		long afterSize = list - size;
		long school = percent(afterSize, schoolDiscountBp);
		return new Breakdown(mode, students, list, size, schoolDiscountBp, school, Math.max(0, afterSize - school), lines);
	}

	/** {@code amount × bp / 10000}, rounded half up to the minor unit. */
	public static long percent(long amountMinor, int bp) {
		if (bp == 0 || amountMinor == 0) {
			return 0;
		}
		return Math.addExact(Math.multiplyExact(amountMinor, (long) bp), FULL_BP / 2) / FULL_BP;
	}

	/**
	 * Why a set of tiers cannot price a school, or null when it can: {@code FLAT} has none; {@code BAND} and {@code PER_STUDENT} have 1
	 * to {@code maxTiers} tiers ordered by their start, the first starting at 0, each next one right after the previous one's end, the
	 * last open; discounts 0..10000; a band has an amount (0..{@code maxAmount}, at least one above 0), a per-student tier has none.
	 * The answer is a short reason code ({@code count}, {@code start}, {@code gap}, {@code open_end}, {@code discount}, {@code amount}).
	 */
	public static String validate(Mode mode, List<Tier> tiers, int maxTiers, long maxAmount) {
		if (mode == Mode.FLAT) {
			return tiers.isEmpty() ? null : "count";
		}
		if (tiers.isEmpty() || tiers.size() > maxTiers) {
			return "count";
		}
		if (tiers.get(0).minStudents() != 0) {
			return "start";
		}
		boolean anyAmount = false;
		for (int i = 0; i < tiers.size(); i++) {
			Tier t = tiers.get(i);
			boolean last = i == tiers.size() - 1;
			if (last != (t.maxStudents() == null)) {
				return "open_end";
			}
			if (t.maxStudents() != null && t.maxStudents() < t.minStudents()) {
				return "gap";
			}
			if (i > 0 && t.minStudents() != (long) tiers.get(i - 1).maxStudents() + 1) {
				return "gap";
			}
			if (t.discountBp() < 0 || t.discountBp() > FULL_BP) {
				return "discount";
			}
			if (mode == Mode.BAND) {
				if (t.amountMinor() == null || t.amountMinor() < 0 || t.amountMinor() > maxAmount) {
					return "amount";
				}
				anyAmount |= t.amountMinor() > 0;
			}
			else if (t.amountMinor() != null) {
				return "amount";
			}
		}
		return (mode == Mode.BAND && !anyAmount) ? "amount" : null;
	}

}
