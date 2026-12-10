package com.nemaz.school.tutors;

import java.math.BigDecimal;

import com.nemaz.school.tutors.application.PriceFloor;
import com.nemaz.school.tutors.application.PriceFloor.Inputs;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The price floor of an online lesson (docs/Tutor_Marketplace.md 6.2): exact arithmetic, rounded up to the currency's minor unit,
 * never applied without a commission. The worked example of the document is the first case.
 */
class PriceFloorTest {

	private static Inputs inputs(long rate, int minutes, int learners, int safety, int bps, String fx, int minorUnits) {
		return new Inputs(rate, minutes, learners, safety, bps, new BigDecimal(fx), minorUnits);
	}

	@Test
	void theWorkedExampleOfTheDesignDocument() {
		// video 0.002 per minute, 30 minutes, one learner, safety 150 %, commission 15 %: cost 0.18, floor 1.20 per lesson
		assertThat(PriceFloor.costMicro(2000, 30, 1, 150)).isEqualTo(180_000);
		assertThat(PriceFloor.minimumMinor(inputs(2000, 30, 1, 150, 1500, "1", 2))).isEqualTo(120);
	}

	@Test
	void theExchangeRateConvertsTheCostCurrencyIntoThePriceCurrency() {
		// 1.20 of the cost currency at 130.5 units per one = 156.60 -> 15660 minor units
		assertThat(PriceFloor.minimumMinor(inputs(2000, 30, 1, 150, 1500, "130.5", 2))).isEqualTo(15_660);
		// a currency without minor units
		assertThat(PriceFloor.minimumMinor(inputs(2000, 30, 1, 150, 1500, "130.5", 0))).isEqualTo(157);
	}

	@Test
	void theResultIsRoundedUpNeverDown() {
		// 0.0005 audio, 45 minutes: cost = 500 x 45 x 2 x 1.5 = 67500 micro; / 0.15 = 450000 micro = 0.45 exactly
		assertThat(PriceFloor.minimumMinor(inputs(500, 45, 1, 150, 1500, "1", 2))).isEqualTo(45);
		// a third of a unit: 1 / 3 of a cent stays a whole cent more
		assertThat(PriceFloor.minimumMinor(inputs(1000, 7, 1, 100, 3000, "1", 2))).isEqualTo(5); // 1000 x 7 x 2 = 14000 / 0.3 = 46666.67 micro = 4.67 cents
		// no float error at a boundary: an exact result is not pushed up by a rounding artefact
		assertThat(PriceFloor.minimumMinor(inputs(2000, 30, 1, 150, 1500, "3", 2))).isEqualTo(360);
		assertThat(PriceFloor.minimumMinor(inputs(2000, 30, 1, 150, 1500, "0.3333", 2))).isEqualTo(40); // 1.2 x 0.3333 = 0.39996 -> 39.996 cents -> 40
	}

	@Test
	void moreLearnersShareTheCostButEachTheClassroomSeat() {
		// two paying learners: cost = 2000 x 60 x 3 x 1.5 = 540000 micro; per learner = 540000 / (0.15 x 2) = 1.8 -> 180 cents
		assertThat(PriceFloor.minimumMinor(inputs(2000, 60, 2, 150, 1500, "1", 2))).isEqualTo(180);
	}

	@Test
	void aHigherCommissionLowersTheFloorAndAZeroCommissionMeansNoFloor() {
		long at15 = PriceFloor.minimumMinor(inputs(2000, 60, 1, 150, 1500, "1", 2));
		long at30 = PriceFloor.minimumMinor(inputs(2000, 60, 1, 150, 3000, "1", 2));
		assertThat(at30).isLessThan(at15);
		assertThat(PriceFloor.applies(true, 1500)).isTrue();
		assertThat(PriceFloor.applies(false, 1500)).isFalse();
		assertThat(PriceFloor.applies(true, 0)).isFalse();
		assertThatThrownBy(() -> inputs(2000, 60, 1, 150, 0, "1", 2)).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void nonsenseInputsAreRefusedNotComputed() {
		assertThatThrownBy(() -> inputs(-1, 60, 1, 150, 1500, "1", 2)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> inputs(2000, 0, 1, 150, 1500, "1", 2)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> inputs(2000, 60, 0, 150, 1500, "1", 2)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> inputs(2000, 60, 1, 150, 1500, "0", 2)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new Inputs(2000, 60, 1, 150, 1500, null, 2)).isInstanceOf(IllegalArgumentException.class);
	}

}
