package com.nemaz.school.fees.application;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.fees.application.BillingPeriods.Basis;
import com.nemaz.school.fees.application.BillingPeriods.Period;
import com.nemaz.school.fees.application.BillingPeriods.Term;
import com.nemaz.school.fees.application.DiscountMath.Discount;
import com.nemaz.school.fees.application.DiscountMath.Line;
import com.nemaz.school.fees.application.FeeModels.BillingCycle;
import com.nemaz.school.fees.application.FeeModels.DiscountType;
import com.nemaz.school.fees.application.FeeModels.InstallmentShare;
import com.nemaz.school.fees.application.Installments.Planned;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The pure rules of fees: billing periods, discounts and instalments. No database, no clock. */
class FeeMathTest {

	private static final UUID STRUCTURE = UUID.fromString("00000000-0000-0000-0000-0000000000a1");

	private static final UUID YEAR = UUID.fromString("00000000-0000-0000-0000-0000000000b1");

	private static final UUID TERM1 = UUID.fromString("00000000-0000-0000-0000-0000000000c1");

	private static final UUID TERM2 = UUID.fromString("00000000-0000-0000-0000-0000000000c2");

	private static final Basis BASIS = new Basis(STRUCTURE, YEAR, LocalDate.of(2026, 9, 1), LocalDate.of(2027, 6, 30),
			List.of(new Term(TERM2, LocalDate.of(2027, 1, 10), LocalDate.of(2027, 3, 31)),
					new Term(TERM1, LocalDate.of(2026, 9, 1), LocalDate.of(2026, 12, 20))));

	// --- billing periods --------------------------------------------------------------------------

	@Test
	void monthlyPeriodsFollowTheDayOfMonthAndStayInsideTheYearAndTheSchedule() {
		List<Period> periods = BillingPeriods.of(BillingCycle.MONTHLY, 5, LocalDate.of(2026, 10, 1), LocalDate.of(2027, 1, 31), BASIS);
		assertThat(periods).extracting(Period::key).containsExactly("MONTH|2026-10", "MONTH|2026-11", "MONTH|2026-12", "MONTH|2027-01");
		assertThat(periods).extracting(Period::issueDate)
			.containsExactly(LocalDate.of(2026, 10, 5), LocalDate.of(2026, 11, 5), LocalDate.of(2026, 12, 5), LocalDate.of(2027, 1, 5));
	}

	@Test
	void aMonthlyScheduleWithoutAnEndStopsAtTheEndOfTheAcademicYear() {
		List<Period> periods = BillingPeriods.of(BillingCycle.MONTHLY, 1, LocalDate.of(2026, 9, 1), null, BASIS);
		assertThat(periods).hasSize(10);
		assertThat(periods.getLast().key()).isEqualTo("MONTH|2027-06");
	}

	@Test
	void aPeriodBeforeTheScheduleStartsIsNotBilled() {
		// the 5th of September lies before the start of the schedule
		List<Period> periods = BillingPeriods.of(BillingCycle.MONTHLY, 5, LocalDate.of(2026, 9, 6), null, BASIS);
		assertThat(periods.getFirst().key()).isEqualTo("MONTH|2026-10");
	}

	@Test
	void termlyPeriodsAreTheTermsInDateOrderInvoicedOnTheirFirstDay() {
		List<Period> periods = BillingPeriods.of(BillingCycle.TERMLY, 1, LocalDate.of(2026, 9, 1), null, BASIS);
		assertThat(periods).extracting(Period::key).containsExactly("TERM|" + TERM1, "TERM|" + TERM2);
		assertThat(periods).extracting(Period::issueDate).containsExactly(LocalDate.of(2026, 9, 1), LocalDate.of(2027, 1, 10));
	}

	@Test
	void yearlyAndOnceHaveOnePeriodEach() {
		assertThat(BillingPeriods.of(BillingCycle.YEARLY, 1, LocalDate.of(2026, 8, 1), null, BASIS))
			.containsExactly(new Period("YEAR|" + YEAR, LocalDate.of(2026, 9, 1)));
		assertThat(BillingPeriods.of(BillingCycle.YEARLY, 1, LocalDate.of(2026, 11, 3), null, BASIS))
			.containsExactly(new Period("YEAR|" + YEAR, LocalDate.of(2026, 11, 3)));
		assertThat(BillingPeriods.of(BillingCycle.ONCE, 1, LocalDate.of(2026, 10, 1), null, BASIS))
			.containsExactly(new Period("ONCE|" + STRUCTURE, LocalDate.of(2026, 10, 1)));
		assertThat(BillingPeriods.of(BillingCycle.ONCE, 1, LocalDate.of(2026, 10, 1), LocalDate.of(2026, 9, 30), BASIS)).isEmpty();
	}

	@Test
	void theNextPeriodIsFoundByDate() {
		List<Period> periods = BillingPeriods.of(BillingCycle.MONTHLY, 1, LocalDate.of(2026, 9, 1), null, BASIS);
		assertThat(BillingPeriods.firstOnOrAfter(periods, LocalDate.of(2026, 10, 1)).map(Period::key)).contains("MONTH|2026-10");
		assertThat(BillingPeriods.firstOnOrAfter(periods, LocalDate.of(2026, 10, 2)).map(Period::key)).contains("MONTH|2026-11");
		assertThat(BillingPeriods.firstAfter(periods, LocalDate.of(2026, 10, 1)).map(Period::key)).contains("MONTH|2026-11");
		assertThat(BillingPeriods.firstOnOrAfter(periods, LocalDate.of(2027, 7, 1))).isEqualTo(Optional.empty());
	}

	@Test
	void aManualRunFindsThePeriodOfADate() {
		assertThat(BillingPeriods.keyFor(BillingCycle.MONTHLY, LocalDate.of(2026, 11, 20), BASIS)).contains("MONTH|2026-11");
		assertThat(BillingPeriods.keyFor(BillingCycle.MONTHLY, LocalDate.of(2026, 8, 20), BASIS)).isEmpty();
		assertThat(BillingPeriods.keyFor(BillingCycle.TERMLY, LocalDate.of(2027, 2, 1), BASIS)).contains("TERM|" + TERM2);
		assertThat(BillingPeriods.keyFor(BillingCycle.TERMLY, LocalDate.of(2027, 4, 15), BASIS)).isEmpty();
		assertThat(BillingPeriods.keyFor(BillingCycle.YEARLY, LocalDate.of(2026, 11, 20), BASIS)).contains("YEAR|" + YEAR);
		assertThat(BillingPeriods.keyFor(BillingCycle.ONCE, LocalDate.of(2026, 11, 20), BASIS)).contains("ONCE|" + STRUCTURE);
	}

	// --- discounts --------------------------------------------------------------------------------

	private static final UUID TUITION = UUID.fromString("00000000-0000-0000-0000-0000000000d1");

	private static final UUID MEALS = UUID.fromString("00000000-0000-0000-0000-0000000000d2");

	private static final List<Line> LINES = List.of(new Line(TUITION, 100_000), new Line(MEALS, 20_000));

	@Test
	void aPercentDiscountOnOneItemTouchesOnlyThatLine() {
		assertThat(DiscountMath.apply(LINES, List.of(new Discount(TUITION, DiscountType.PERCENT, 1_000, null)))).containsExactly(10_000L, 0L);
	}

	@Test
	void aPercentDiscountWithoutAnItemTouchesEveryLineAndRoundsDown() {
		assertThat(DiscountMath.apply(List.of(new Line(TUITION, 999)), List.of(new Discount(null, DiscountType.PERCENT, 3_333, null))))
			.containsExactly(332L);
		assertThat(DiscountMath.apply(LINES, List.of(new Discount(null, DiscountType.PERCENT, 5_000, null)))).containsExactly(50_000L, 10_000L);
	}

	@Test
	void percentagesAddUpOnTheOriginalAmountAndNeverGoBelowZero() {
		assertThat(DiscountMath.apply(LINES, List.of(new Discount(TUITION, DiscountType.PERCENT, 1_000, null),
				new Discount(TUITION, DiscountType.PERCENT, 500, null)))).containsExactly(15_000L, 0L);
		assertThat(DiscountMath.apply(LINES, List.of(new Discount(TUITION, DiscountType.PERCENT, 6_000, null),
				new Discount(TUITION, DiscountType.PERCENT, 6_000, null)))).containsExactly(100_000L, 0L);
	}

	@Test
	void aFixedDiscountIsSpentOverTheMatchingLinesInOrderAndCappedAtTheirAmount() {
		assertThat(DiscountMath.apply(LINES, List.of(new Discount(null, DiscountType.FIXED, null, 30_000L)))).containsExactly(30_000L, 0L);
		assertThat(DiscountMath.apply(LINES, List.of(new Discount(MEALS, DiscountType.FIXED, null, 50_000L)))).containsExactly(0L, 20_000L);
		assertThat(DiscountMath.apply(LINES, List.of(new Discount(null, DiscountType.FIXED, null, 999_999L)))).containsExactly(100_000L, 20_000L);
	}

	@Test
	void noDiscountsMeansNoReduction() {
		assertThat(DiscountMath.apply(LINES, List.of())).containsExactly(0L, 0L);
	}

	// --- instalments ------------------------------------------------------------------------------

	@Test
	void instalmentsAddUpToTheTotalExactlyWithTheRemainderOnTheLastOne() {
		List<InstallmentShare> thirds = List.of(new InstallmentShare(3_333, 0), new InstallmentShare(3_333, 30), new InstallmentShare(3_334, 60));
		List<Planned> planned = Installments.split(10_001, thirds, LocalDate.of(2026, 10, 1));
		assertThat(planned).extracting(Planned::amountMinor).containsExactly(3_333L, 3_333L, 3_335L);
		assertThat(planned.stream().mapToLong(Planned::amountMinor).sum()).isEqualTo(10_001L);
		assertThat(planned).extracting(Planned::dueDate)
			.containsExactly(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31), LocalDate.of(2026, 11, 30));
		assertThat(planned).extracting(Planned::number).containsExactly(1, 2, 3);
	}

	@Test
	void aTotalTooSmallForTheSharesGetsNoInstalments() {
		assertThat(Installments.split(1, List.of(new InstallmentShare(5_000, 0), new InstallmentShare(5_000, 30)), LocalDate.of(2026, 10, 1)))
			.isEmpty();
	}

	@Test
	void aPlanMustAddUpTo10000AndNotGoBackInTime() {
		assertThat(Installments.valid(List.of(new InstallmentShare(5_000, 0), new InstallmentShare(5_000, 30)))).isTrue();
		assertThat(Installments.valid(List.of(new InstallmentShare(10_000, 0)))).isTrue();
		assertThat(Installments.valid(List.of(new InstallmentShare(5_000, 0), new InstallmentShare(4_999, 30)))).isFalse();
		assertThat(Installments.valid(List.of(new InstallmentShare(5_000, 30), new InstallmentShare(5_000, 0)))).isFalse();
		assertThat(Installments.valid(List.of(new InstallmentShare(0, 0), new InstallmentShare(10_000, 0)))).isFalse();
		assertThat(Installments.valid(List.of())).isFalse();
		assertThat(Installments.valid(null)).isFalse();
	}

}
