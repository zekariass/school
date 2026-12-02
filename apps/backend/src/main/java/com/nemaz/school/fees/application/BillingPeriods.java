package com.nemaz.school.fees.application;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.fees.application.FeeModels.BillingCycle;

/**
 * The billing periods of a fee structure's academic year, as pure functions (no database, no clock): which periods exist, the
 * date each is invoiced and the {@code billing_key} that makes an invoice unique per student and period.
 * <ul>
 * <li>MONTHLY: every calendar month, invoiced on the schedule's day of month (1 to 28), key {@code MONTH|2026-12}.</li>
 * <li>TERMLY: every TERM period of the year, invoiced on the term's first day, key {@code TERM|<period id>}.</li>
 * <li>YEARLY: once for the academic year, on the later of the year's first day and the schedule's start, key
 * {@code YEAR|<year id>}.</li>
 * <li>ONCE: once, on the schedule's start, key {@code ONCE|<structure id>}.</li>
 * </ul>
 * A period is billed only when its date is inside the schedule's {@code starts_on} and {@code ends_on} and not after the end of the
 * academic year (a structure is for one year).
 */
final class BillingPeriods {

	private BillingPeriods() {
	}

	/** A term of the structure's year. */
	record Term(UUID id, LocalDate startsOn, LocalDate endsOn) {
	}

	/** The facts the periods depend on. */
	record Basis(UUID structureId, UUID yearId, LocalDate yearStarts, LocalDate yearEnds, List<Term> terms) {
	}

	/** One billing period: its key and the day it is invoiced. */
	record Period(String key, LocalDate issueDate) {
	}

	/** The periods of a schedule in date order. */
	static List<Period> of(BillingCycle cycle, int dayOfMonth, LocalDate startsOn, LocalDate endsOn, Basis basis) {
		List<Period> periods = new ArrayList<>();
		switch (cycle) {
			case MONTHLY -> {
				YearMonth month = YearMonth.from(max(startsOn, basis.yearStarts()));
				YearMonth last = YearMonth.from(basis.yearEnds());
				for (; !month.isAfter(last); month = month.plusMonths(1)) {
					periods.add(new Period("MONTH|" + month, month.atDay(dayOfMonth)));
				}
			}
			case TERMLY -> basis.terms()
				.stream()
				.sorted(java.util.Comparator.comparing(Term::startsOn).thenComparing(Term::id))
				.forEach((t) -> periods.add(new Period("TERM|" + t.id(), t.startsOn())));
			case YEARLY -> periods.add(new Period("YEAR|" + basis.yearId(), max(basis.yearStarts(), startsOn)));
			case ONCE -> periods.add(new Period("ONCE|" + basis.structureId(), startsOn));
		}
		return periods.stream()
			.filter((p) -> !p.issueDate().isBefore(startsOn))
			.filter((p) -> endsOn == null || !p.issueDate().isAfter(endsOn))
			.filter((p) -> cycle == BillingCycle.ONCE || !p.issueDate().isAfter(basis.yearEnds()))
			.toList();
	}

	/** The first period invoiced on or after {@code date}. */
	static Optional<Period> firstOnOrAfter(List<Period> periods, LocalDate date) {
		return periods.stream().filter((p) -> !p.issueDate().isBefore(date)).findFirst();
	}

	/** The first period invoiced strictly after {@code date}. */
	static Optional<Period> firstAfter(List<Period> periods, LocalDate date) {
		return periods.stream().filter((p) -> p.issueDate().isAfter(date)).findFirst();
	}

	/**
	 * The period a manual run bills for a date inside it (a month for MONTHLY, the term that contains the date for TERMLY, the
	 * year and the structure for the others); empty when the date is in no period of the year.
	 */
	static Optional<String> keyFor(BillingCycle cycle, LocalDate date, Basis basis) {
		return switch (cycle) {
			case MONTHLY -> (date.isBefore(basis.yearStarts()) || date.isAfter(basis.yearEnds())) ? Optional.empty()
					: Optional.of("MONTH|" + YearMonth.from(date));
			case TERMLY -> basis.terms()
				.stream()
				.filter((t) -> !date.isBefore(t.startsOn()) && !date.isAfter(t.endsOn()))
				.findFirst()
				.map((t) -> "TERM|" + t.id());
			case YEARLY -> Optional.of("YEAR|" + basis.yearId());
			case ONCE -> Optional.of("ONCE|" + basis.structureId());
		};
	}

	private static LocalDate max(LocalDate a, LocalDate b) {
		return a.isAfter(b) ? a : b;
	}

}
