package com.nemaz.school.grading.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The arithmetic of an assessment plan, pure (no database, no clock) so that every golden case is a plain unit test. All values are
 * percentages (0 to 100) until the end.
 * <ul>
 * <li><b>One mark</b> is {@code score / maxScore * 100} (six decimals, half up). An excused mark is left out; an absent one counts as
 * 0 unless the school says otherwise, then it is left out like an excused one; a blank one (no mark yet) is left out.</li>
 * <li><b>A component</b> is the plain mean of the marks that count, after the {@code dropLowestN} lowest are dropped (never the only
 * one: a component that has a single mark keeps it). A component with no mark that counts has no percentage.</li>
 * <li><b>The period score</b> is the weighted mean of the components that have a percentage: {@code sum(percent * weight) / sum(weight)}
 * over those components, so the weight of a component nobody has a mark in yet (or an excused student's) is shared by the others. No
 * component with a percentage: no score. The result is rounded once, at the end, by the rule of the scheme.</li>
 * </ul>
 */
final class PlanMath {

	private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

	private static final int WORKING_SCALE = 6;

	private PlanMath() {
	}

	/** A student's mark in one assessment as the computation needs it. */
	record Mark(BigDecimal score, boolean absent, boolean excused) {
	}

	/** One component of the plan, with the assessments (id and maximum) that belong to it. */
	record Component(UUID id, BigDecimal weightPct, int dropLowestN, List<Assessment> assessments) {
	}

	record Assessment(UUID id, BigDecimal maxScore) {
	}

	/** What the computation made of one component for one student. */
	record ComponentResult(UUID componentId, BigDecimal percent, int counted) {
	}

	record PeriodScore(List<ComponentResult> components, BigDecimal percent) {
	}

	/** The percentage of one mark, or null when it does not count. */
	static BigDecimal markPercent(Mark mark, BigDecimal maxScore, boolean absentAsZero) {
		if (mark == null || mark.excused()) {
			return null;
		}
		if (mark.absent()) {
			return absentAsZero ? BigDecimal.ZERO : null;
		}
		if (mark.score() == null || maxScore == null || maxScore.signum() <= 0) {
			return null;
		}
		return mark.score().multiply(HUNDRED).divide(maxScore, WORKING_SCALE, RoundingMode.HALF_UP);
	}

	/** The mean of the percentages after dropping the lowest ones (never the only one); null for none. */
	static ComponentResult component(UUID componentId, List<BigDecimal> percents, int dropLowestN) {
		if (percents.isEmpty()) {
			return new ComponentResult(componentId, null, 0);
		}
		List<BigDecimal> sorted = new ArrayList<>(percents);
		sorted.sort(Comparator.naturalOrder());
		int drop = Math.min(Math.max(dropLowestN, 0), sorted.size() - 1);
		List<BigDecimal> kept = sorted.subList(drop, sorted.size());
		BigDecimal sum = BigDecimal.ZERO;
		for (BigDecimal p : kept) {
			sum = sum.add(p);
		}
		return new ComponentResult(componentId, sum.divide(BigDecimal.valueOf(kept.size()), WORKING_SCALE, RoundingMode.HALF_UP), kept.size());
	}

	/** The period score of one student: their marks by assessment id against the plan's components. Not yet rounded. */
	static PeriodScore periodScore(List<Component> components, Map<UUID, Mark> marks, boolean absentAsZero) {
		List<ComponentResult> results = new ArrayList<>();
		BigDecimal sum = BigDecimal.ZERO;
		BigDecimal weights = BigDecimal.ZERO;
		for (Component c : components) {
			List<BigDecimal> percents = new ArrayList<>();
			for (Assessment a : c.assessments()) {
				BigDecimal pct = markPercent(marks.get(a.id()), a.maxScore(), absentAsZero);
				if (pct != null) {
					percents.add(pct);
				}
			}
			ComponentResult r = component(c.id(), percents, c.dropLowestN());
			results.add(r);
			if (r.percent() != null) {
				sum = sum.add(r.percent().multiply(c.weightPct()));
				weights = weights.add(c.weightPct());
			}
		}
		BigDecimal percent = (weights.signum() == 0) ? null : sum.divide(weights, WORKING_SCALE, RoundingMode.HALF_UP);
		return new PeriodScore(List.copyOf(results), percent);
	}

	/** Rounds once, by the scheme's rule; null stays null. */
	static BigDecimal round(BigDecimal value, int places, RoundingMode mode) {
		return (value == null) ? null : value.setScale(places, mode);
	}

	/** Competition ranking ("1, 2, 2, 4"): one plus the number of values strictly greater. Equal values share a rank. */
	static Map<UUID, Integer> compete(Map<UUID, BigDecimal> values) {
		List<BigDecimal> sorted = new ArrayList<>(values.values());
		sorted.sort(Comparator.reverseOrder());
		Map<UUID, Integer> ranks = new LinkedHashMap<>();
		for (Map.Entry<UUID, BigDecimal> e : values.entrySet()) {
			int greater = 0;
			for (BigDecimal v : sorted) {
				if (v.compareTo(e.getValue()) > 0) {
					greater++;
				}
				else {
					break;
				}
			}
			ranks.put(e.getKey(), greater + 1);
		}
		return ranks;
	}

}
