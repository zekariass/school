package com.nemaz.school.grading.application;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The arithmetic of a period grade, without a database: golden cases of the weighted mean and its rounding. */
class PeriodMathTest {

	private static PeriodGradeService.Counted counted(UUID id, String max, String weight) {
		return new PeriodGradeService.Counted(id, new BigDecimal(max), new BigDecimal(weight));
	}

	private static PeriodGradeService.Mark score(String value) {
		return new PeriodGradeService.Mark(new BigDecimal(value), false, false);
	}

	private static PeriodGradeService.Mark absent() {
		return new PeriodGradeService.Mark(null, true, false);
	}

	private static PeriodGradeService.Mark excused() {
		return new PeriodGradeService.Mark(null, false, true);
	}

	@Test
	void roundingHappensOnceAtTheEndHalfUp() {
		UUID a = UUID.randomUUID();
		UUID b = UUID.randomUUID();
		UUID c = UUID.randomUUID();
		List<PeriodGradeService.Counted> counted = List.of(counted(a, "30", "1"), counted(b, "30", "1"), counted(c, "30", "1"));
		// (33.3333 + 66.6667 + 83.3333) / 3 = 61.1111 -> 61.11
		assertThat(PeriodGradeService.percent(counted, Map.of(a, score("10"), b, score("20"), c, score("25")), true)).isEqualByComparingTo("61.11");
		// 0.5 of 40 is 1.25 percent
		UUID d = UUID.randomUUID();
		assertThat(PeriodGradeService.percent(List.of(counted(d, "40", "10")), Map.of(d, score("0.5")), true)).isEqualByComparingTo("1.25");
		// 2 of 3 is 66.666...: 66.67
		assertThat(PeriodGradeService.percent(List.of(counted(d, "3", "5")), Map.of(d, score("2")), true)).isEqualByComparingTo("66.67");
	}

	@Test
	void weightsDecideAndTheMarksThatAreMissingDoNotCount() {
		UUID a = UUID.randomUUID();
		UUID b = UUID.randomUUID();
		List<PeriodGradeService.Counted> counted = List.of(counted(a, "40", "30"), counted(b, "20", "70"));
		// both marks: (85 * 30 + 50 * 70) / 100 = 60.5
		assertThat(PeriodGradeService.percent(counted, Map.of(a, score("34"), b, score("10")), true)).isEqualByComparingTo("60.5");
		// only one mark: that one is the whole
		assertThat(PeriodGradeService.percent(counted, Map.of(a, score("34")), true)).isEqualByComparingTo("85");
		// none: no score at all, never zero
		assertThat(PeriodGradeService.percent(counted, Map.of(), true)).isNull();
		assertThat(PeriodGradeService.percent(List.of(), Map.of(), true)).isNull();
		// a blank mark is a missing one
		assertThat(PeriodGradeService.percent(counted, Map.of(a, new PeriodGradeService.Mark(null, false, false), b, score("20")), true)).isEqualByComparingTo("100");
	}

	@Test
	void excusedIsLeftOutAndAbsentFollowsTheSetting() {
		UUID a = UUID.randomUUID();
		UUID b = UUID.randomUUID();
		List<PeriodGradeService.Counted> counted = List.of(counted(a, "10", "50"), counted(b, "10", "50"));
		assertThat(PeriodGradeService.percent(counted, Map.of(a, absent(), b, score("8")), true)).isEqualByComparingTo("40");
		assertThat(PeriodGradeService.percent(counted, Map.of(a, absent(), b, score("8")), false)).isEqualByComparingTo("80");
		assertThat(PeriodGradeService.percent(counted, Map.of(a, excused(), b, score("8")), true)).isEqualByComparingTo("80");
		assertThat(PeriodGradeService.percent(counted, Map.of(a, excused(), b, score("8")), false)).isEqualByComparingTo("80");
		// everything excused, or absent and ignored: no score
		assertThat(PeriodGradeService.percent(counted, Map.of(a, excused(), b, excused()), true)).isNull();
		assertThat(PeriodGradeService.percent(counted, Map.of(a, absent()), false)).isNull();
	}

}
