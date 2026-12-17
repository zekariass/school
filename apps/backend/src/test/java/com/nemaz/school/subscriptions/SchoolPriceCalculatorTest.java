package com.nemaz.school.subscriptions;

import java.util.List;

import com.nemaz.school.subscriptions.SchoolPriceCalculator.Breakdown;
import com.nemaz.school.subscriptions.SchoolPriceCalculator.Mode;
import com.nemaz.school.subscriptions.SchoolPriceCalculator.Tier;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The arithmetic of a school's yearly price (M31): bands, graduated per-student tiers, discounts and rounding in minor units. */
class SchoolPriceCalculatorTest {

	/** Bands: 0-100 for 50 000.00, 101-500 for 150 000.00 with 5 %, 501 and more for 400 000.00 with 10 % (minor units). */
	private static final List<Tier> BANDS = List.of(new Tier(0, 100, 5_000_000L, 0), new Tier(101, 500, 15_000_000L, 500),
			new Tier(501, null, 40_000_000L, 1000));

	/** Per student: the first 200 at the list price, 201-1000 at 10 % off, above 1000 at 25 % off. */
	private static final List<Tier> VOLUME = List.of(new Tier(0, 200, null, 0), new Tier(201, 1000, null, 1000), new Tier(1001, null, null, 2500));

	@Test
	void aBandPricesTheWholeSchoolAtTheBandItsCountFallsInAndTakesTheBandsDiscountOff() {
		Breakdown small = SchoolPriceCalculator.calculate(Mode.BAND, 0, BANDS, 100, 0);
		assertThat(small.listAmountMinor()).isEqualTo(5_000_000L);
		assertThat(small.sizeDiscountMinor()).isZero();
		assertThat(small.amountMinor()).isEqualTo(5_000_000L);

		Breakdown middle = SchoolPriceCalculator.calculate(Mode.BAND, 0, BANDS, 101, 0);
		assertThat(middle.listAmountMinor()).isEqualTo(15_000_000L);
		assertThat(middle.sizeDiscountMinor()).isEqualTo(750_000L);
		assertThat(middle.amountMinor()).isEqualTo(14_250_000L);
		assertThat(middle.lines()).singleElement().satisfies((l) -> {
			assertThat(l.minStudents()).isEqualTo(101);
			assertThat(l.maxStudents()).isEqualTo(500);
			assertThat(l.students()).isEqualTo(101);
		});

		Breakdown large = SchoolPriceCalculator.calculate(Mode.BAND, 0, BANDS, 12_000, 0);
		assertThat(large.amountMinor()).isEqualTo(36_000_000L);

		// a school with no student yet is in the first band
		assertThat(SchoolPriceCalculator.calculate(Mode.BAND, 0, BANDS, 0, 0).amountMinor()).isEqualTo(5_000_000L);
	}

	@Test
	void perStudentTiersAreGraduatedSoOneMoreStudentNeverLowersThePrice() {
		long unit = 25_000; // 250.00 a student a year
		Breakdown at200 = SchoolPriceCalculator.calculate(Mode.PER_STUDENT, unit, VOLUME, 200, 0);
		assertThat(at200.listAmountMinor()).isEqualTo(5_000_000L);
		assertThat(at200.sizeDiscountMinor()).isZero();

		Breakdown at201 = SchoolPriceCalculator.calculate(Mode.PER_STUDENT, unit, VOLUME, 201, 0);
		assertThat(at201.listAmountMinor()).isEqualTo(5_025_000L);
		assertThat(at201.sizeDiscountMinor()).isEqualTo(2_500L);
		assertThat(at201.amountMinor()).isEqualTo(5_022_500L).isGreaterThan(at200.amountMinor());

		Breakdown at1500 = SchoolPriceCalculator.calculate(Mode.PER_STUDENT, unit, VOLUME, 1500, 0);
		// 200 x 250 + 800 x 250 x 0.9 + 500 x 250 x 0.75
		assertThat(at1500.listAmountMinor()).isEqualTo(37_500_000L);
		assertThat(at1500.sizeDiscountMinor()).isEqualTo(2_000_000L + 3_125_000L);
		assertThat(at1500.amountMinor()).isEqualTo(32_375_000L);
		assertThat(at1500.lines()).extracting(SchoolPriceCalculator.Line::students).containsExactly(200, 800, 500);

		for (int n = 0; n < 1100; n++) {
			long here = SchoolPriceCalculator.calculate(Mode.PER_STUDENT, unit, VOLUME, n, 0).amountMinor();
			long next = SchoolPriceCalculator.calculate(Mode.PER_STUDENT, unit, VOLUME, n + 1, 0).amountMinor();
			assertThat(next).as("price of %d students", n + 1).isGreaterThan(here);
		}
		assertThat(SchoolPriceCalculator.calculate(Mode.PER_STUDENT, unit, VOLUME, 0, 0).amountMinor()).isZero();
	}

	@Test
	void theSchoolsOwnDiscountComesOffWhatIsLeftAfterTheSizeDiscount() {
		Breakdown b = SchoolPriceCalculator.calculate(Mode.BAND, 0, BANDS, 300, 2000);
		assertThat(b.listAmountMinor()).isEqualTo(15_000_000L);
		assertThat(b.sizeDiscountMinor()).isEqualTo(750_000L);
		assertThat(b.schoolDiscountBp()).isEqualTo(2000);
		assertThat(b.schoolDiscountMinor()).isEqualTo(2_850_000L);
		assertThat(b.amountMinor()).isEqualTo(11_400_000L);
		assertThat(b.amountMinor()).isEqualTo(b.listAmountMinor() - b.sizeDiscountMinor() - b.schoolDiscountMinor());

		Breakdown free = SchoolPriceCalculator.calculate(Mode.FLAT, 1_000_000L, List.of(), 10, 10_000);
		assertThat(free.amountMinor()).isZero();
		assertThat(free.schoolDiscountMinor()).isEqualTo(1_000_000L);
	}

	@Test
	void everyPercentageIsRoundedHalfUpToTheMinorUnitSeparately() {
		assertThat(SchoolPriceCalculator.percent(1, 5000)).isEqualTo(1);       // 0.5 -> 1
		assertThat(SchoolPriceCalculator.percent(1, 4999)).isZero();           // 0.4999 -> 0
		assertThat(SchoolPriceCalculator.percent(333, 1500)).isEqualTo(50);    // 49.95 -> 50
		assertThat(SchoolPriceCalculator.percent(333, 1501)).isEqualTo(50);    // 49.9833 -> 50
		assertThat(SchoolPriceCalculator.percent(1001, 250)).isEqualTo(25);    // 25.025 -> 25
		assertThat(SchoolPriceCalculator.percent(1003, 250)).isEqualTo(25);    // 25.075 -> 25
		assertThat(SchoolPriceCalculator.percent(1020, 250)).isEqualTo(26);    // 25.5 -> 26

		// per tier, then the school's discount once: 3 students at 0.99 (99 minor) with 15 % off, then 33.33 % off
		List<Tier> tiers = List.of(new Tier(0, null, null, 1500));
		Breakdown b = SchoolPriceCalculator.calculate(Mode.PER_STUDENT, 99, tiers, 3, 3333);
		assertThat(b.listAmountMinor()).isEqualTo(297);
		assertThat(b.sizeDiscountMinor()).isEqualTo(45);      // 44.55 -> 45
		assertThat(b.schoolDiscountMinor()).isEqualTo(84);    // 252 x 0.3333 = 83.99 -> 84
		assertThat(b.amountMinor()).isEqualTo(168);
	}

	@Test
	void aFlatPriceIgnoresTheSize() {
		assertThat(SchoolPriceCalculator.calculate(Mode.FLAT, 750_000L, List.of(), 3, 0).amountMinor()).isEqualTo(750_000L);
		assertThat(SchoolPriceCalculator.calculate(Mode.FLAT, 750_000L, List.of(), 3000, 0).amountMinor()).isEqualTo(750_000L);
	}

	@Test
	void tiersMustCoverEveryCountFromZeroWithoutAGapAndEndOpen() {
		long max = 1_000_000_000_000L;
		assertThat(SchoolPriceCalculator.validate(Mode.BAND, BANDS, 20, max)).isNull();
		assertThat(SchoolPriceCalculator.validate(Mode.PER_STUDENT, VOLUME, 20, max)).isNull();
		assertThat(SchoolPriceCalculator.validate(Mode.FLAT, List.of(), 20, max)).isNull();
		assertThat(SchoolPriceCalculator.validate(Mode.FLAT, BANDS, 20, max)).isEqualTo("count");
		assertThat(SchoolPriceCalculator.validate(Mode.BAND, List.of(), 20, max)).isEqualTo("count");
		assertThat(SchoolPriceCalculator.validate(Mode.BAND, BANDS, 2, max)).isEqualTo("count");
		assertThat(SchoolPriceCalculator.validate(Mode.BAND, List.of(new Tier(1, null, 10L, 0)), 20, max)).isEqualTo("start");
		assertThat(SchoolPriceCalculator.validate(Mode.BAND, List.of(new Tier(0, 100, 10L, 0), new Tier(102, null, 10L, 0)), 20, max)).isEqualTo("gap");
		assertThat(SchoolPriceCalculator.validate(Mode.BAND, List.of(new Tier(0, 100, 10L, 0), new Tier(100, null, 10L, 0)), 20, max)).isEqualTo("gap");
		assertThat(SchoolPriceCalculator.validate(Mode.BAND, List.of(new Tier(0, 100, 10L, 0)), 20, max)).isEqualTo("open_end");
		assertThat(SchoolPriceCalculator.validate(Mode.BAND, List.of(new Tier(0, null, 10L, 0), new Tier(1, null, 10L, 0)), 20, max)).isEqualTo("open_end");
		assertThat(SchoolPriceCalculator.validate(Mode.BAND, List.of(new Tier(0, null, 10L, 10_001)), 20, max)).isEqualTo("discount");
		assertThat(SchoolPriceCalculator.validate(Mode.BAND, List.of(new Tier(0, null, null, 0)), 20, max)).isEqualTo("amount");
		assertThat(SchoolPriceCalculator.validate(Mode.BAND, List.of(new Tier(0, null, 0L, 0)), 20, max)).isEqualTo("amount");
		assertThat(SchoolPriceCalculator.validate(Mode.BAND, List.of(new Tier(0, null, max + 1, 0)), 20, max)).isEqualTo("amount");
		assertThat(SchoolPriceCalculator.validate(Mode.PER_STUDENT, List.of(new Tier(0, null, 10L, 0)), 20, max)).isEqualTo("amount");
	}

	@Test
	void nonsenseIsRefusedAndAnOverflowFailsInsteadOfWrapping() {
		assertThatThrownBy(() -> SchoolPriceCalculator.calculate(Mode.BAND, 0, BANDS, -1, 0)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> SchoolPriceCalculator.calculate(Mode.BAND, 0, BANDS, 1, 10_001)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> SchoolPriceCalculator.calculate(Mode.PER_STUDENT, Long.MAX_VALUE / 2, VOLUME, 10, 0))
			.isInstanceOf(ArithmeticException.class);
	}

}
