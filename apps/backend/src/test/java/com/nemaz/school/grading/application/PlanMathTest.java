package com.nemaz.school.grading.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.grading.application.MarklistModels.SubjectStatistics;
import com.nemaz.school.grading.application.PlanMath.Assessment;
import com.nemaz.school.grading.application.PlanMath.Component;
import com.nemaz.school.grading.application.PlanMath.Mark;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The arithmetic of a plan without a database: golden weighted cases, drop-lowest, excused, absent, rounding and competition ranking. */
class PlanMathTest {

	private static BigDecimal d(String value) {
		return new BigDecimal(value);
	}

	private static Mark score(String value) {
		return new Mark(d(value), false, false);
	}

	private static final Mark ABSENT = new Mark(null, true, false);

	private static final Mark EXCUSED = new Mark(null, false, true);

	@Test
	void aComponentIsTheMeanOfItsMarksAfterTheLowestAreDropped() {
		UUID id = UUID.randomUUID();
		// 100, 20, 80 percent: dropping one removes the 20
		PlanMath.ComponentResult one = PlanMath.component(id, List.of(d("100"), d("20"), d("80")), 1);
		assertThat(one.percent()).isEqualByComparingTo("90");
		assertThat(one.counted()).isEqualTo(2);
		// dropping two keeps the best
		assertThat(PlanMath.component(id, List.of(d("100"), d("20"), d("80")), 2).percent()).isEqualByComparingTo("100");
		// never the only mark, however many are asked for
		PlanMath.ComponentResult single = PlanMath.component(id, List.of(d("40")), 3);
		assertThat(single.percent()).isEqualByComparingTo("40");
		assertThat(single.counted()).isEqualTo(1);
		PlanMath.ComponentResult all = PlanMath.component(id, List.of(d("40"), d("60")), 10);
		assertThat(all.percent()).isEqualByComparingTo("60");
		// nothing: no percentage
		assertThat(PlanMath.component(id, List.of(), 1).percent()).isNull();
	}

	@Test
	void theScoreIsTheWeightedMeanOfTheComponents() {
		UUID quizzes = UUID.randomUUID();
		UUID exam = UUID.randomUUID();
		UUID q1 = UUID.randomUUID();
		UUID q2 = UUID.randomUUID();
		UUID q3 = UUID.randomUUID();
		UUID fin = UUID.randomUUID();
		List<Component> plan = List.of(
				new Component(quizzes, d("30"), 1, List.of(new Assessment(q1, d("10")), new Assessment(q2, d("10")), new Assessment(q3, d("10")))),
				new Component(exam, d("70"), 0, List.of(new Assessment(fin, d("50")))));
		Map<UUID, Mark> marks = Map.of(q1, score("10"), q2, score("2"), q3, score("8"), fin, score("40"));
		PlanMath.PeriodScore result = PlanMath.periodScore(plan, marks, true);
		// quizzes: (100 + 80) / 2 = 90 after dropping the 20 ; exam 80 ; (90 * 30 + 80 * 70) / 100 = 83
		assertThat(result.components().get(0).percent()).isEqualByComparingTo("90");
		assertThat(result.percent()).isEqualByComparingTo("83");
		assertThat(PlanMath.round(result.percent(), 2, RoundingMode.HALF_UP)).isEqualByComparingTo("83.00");
	}

	@Test
	void anExcusedComponentShareItsWeightAndAnAbsentMarkIsZeroUnlessTheSchoolSaysOtherwise() {
		UUID a = UUID.randomUUID();
		UUID b = UUID.randomUUID();
		UUID ma = UUID.randomUUID();
		UUID mb = UUID.randomUUID();
		List<Component> plan = List.of(new Component(a, d("40"), 0, List.of(new Assessment(ma, d("20")))),
				new Component(b, d("60"), 0, List.of(new Assessment(mb, d("20")))));
		// excused in the 60 component: only the 40 component counts, so the score is that component's
		assertThat(PlanMath.periodScore(plan, Map.of(ma, score("15"), mb, EXCUSED), true).percent()).isEqualByComparingTo("75");
		// absent counts as zero: (75 * 40 + 0 * 60) / 100 = 30
		assertThat(PlanMath.periodScore(plan, Map.of(ma, score("15"), mb, ABSENT), true).percent()).isEqualByComparingTo("30");
		// absent left out when the school says so: the 40 component alone
		assertThat(PlanMath.periodScore(plan, Map.of(ma, score("15"), mb, ABSENT), false).percent()).isEqualByComparingTo("75");
		// a component nobody entered yet shares its weight; nothing at all has no score
		assertThat(PlanMath.periodScore(plan, Map.of(mb, score("10")), true).percent()).isEqualByComparingTo("50");
		assertThat(PlanMath.periodScore(plan, Map.of(), true).percent()).isNull();
	}

	@Test
	void theRoundingRuleOfTheSchemeIsAppliedOnceAtTheEnd() {
		BigDecimal v = d("84.4549");
		assertThat(PlanMath.round(v, 2, RoundingMode.HALF_UP)).isEqualByComparingTo("84.45");
		assertThat(PlanMath.round(d("84.445"), 2, RoundingMode.HALF_EVEN)).isEqualByComparingTo("84.44");
		assertThat(PlanMath.round(d("84.445"), 2, RoundingMode.HALF_UP)).isEqualByComparingTo("84.45");
		assertThat(PlanMath.round(v, 0, RoundingMode.HALF_UP)).isEqualByComparingTo("84");
		assertThat(PlanMath.round(v, 0, RoundingMode.CEILING)).isEqualByComparingTo("85");
		assertThat(PlanMath.round(v, 1, RoundingMode.FLOOR)).isEqualByComparingTo("84.4");
		assertThat(PlanMath.round(null, 2, RoundingMode.HALF_UP)).isNull();
		// working precision: 1/3 of 100 is not rounded before the weights are applied
		UUID c = UUID.randomUUID();
		UUID x = UUID.randomUUID();
		assertThat(PlanMath.periodScore(List.of(new Component(c, d("100"), 0, List.of(new Assessment(x, d("3"))))), Map.of(x, score("1")), true).percent()
			.setScale(2, RoundingMode.HALF_UP)).isEqualByComparingTo("33.33");
	}

	@Test
	void competitionRankingSharesRanksAndSkipsTheNext() {
		UUID a = UUID.randomUUID();
		UUID b = UUID.randomUUID();
		UUID c = UUID.randomUUID();
		UUID e = UUID.randomUUID();
		Map<UUID, BigDecimal> values = new LinkedHashMap<>();
		values.put(a, d("90.00"));
		values.put(b, d("80.00"));
		values.put(c, d("80.0"));
		values.put(e, d("70"));
		Map<UUID, Integer> ranks = PlanMath.compete(values);
		assertThat(ranks.get(a)).isEqualTo(1);
		assertThat(ranks.get(b)).isEqualTo(2);
		assertThat(ranks.get(c)).isEqualTo(2);
		assertThat(ranks.get(e)).isEqualTo(4);
		assertThat(PlanMath.compete(Map.of())).isEmpty();
		// everybody equal: everybody first
		assertThat(PlanMath.compete(Map.of(a, d("50"), b, d("50"))).values()).containsOnly(1);
	}

	@Test
	void theStatisticsOfAListOfScores() {
		UUID id = UUID.randomUUID();
		SubjectStatistics s = MarklistReports.statistics(id, List.of(d("100"), d("49.99"), d("50"), d("75"), d("0")), 50);
		assertThat(s.students()).isEqualTo(5);
		assertThat(s.mean()).isEqualByComparingTo("55.00");
		assertThat(s.median()).isEqualByComparingTo("50");
		assertThat(s.lowest()).isEqualByComparingTo("0");
		assertThat(s.highest()).isEqualByComparingTo("100");
		assertThat(s.passRate()).isEqualByComparingTo("60");
		assertThat(s.distribution()).hasSize(10);
		assertThat(s.distribution().getFirst().students()).isEqualTo(1); // 0
		assertThat(s.distribution().get(4).students()).isEqualTo(1); // 49.99
		assertThat(s.distribution().get(5).students()).isEqualTo(1); // 50
		assertThat(s.distribution().getLast().students()).isEqualTo(1); // 100 belongs to the last bucket
		assertThat(s.distribution().stream().mapToInt((b) -> b.students()).sum()).isEqualTo(5);
		SubjectStatistics none = MarklistReports.statistics(id, List.of(), 50);
		assertThat(none.students()).isZero();
		assertThat(none.mean()).isNull();
		// an even count takes the middle of the two
		assertThat(MarklistReports.statistics(id, List.of(d("60"), d("80")), 50).median()).isEqualByComparingTo("70");
	}

}
