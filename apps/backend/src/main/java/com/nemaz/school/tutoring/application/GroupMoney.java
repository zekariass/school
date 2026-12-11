package com.nemaz.school.tutoring.application;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.nemaz.school.tutoring.application.GroupModels.EnrolmentStatus;
import com.nemaz.school.tutoring.application.GroupModels.SectionStatus;

/**
 * The pure rules of group classes (docs/Tutor_Marketplace.md 4.4, 5, 6.1, 6.3; D61), tested without a database.
 * <ul>
 * <li><b>The schedule</b> of a section is one session a week at the same wall-clock time in the section's zone: the instants move with
 * daylight saving (a time inside a spring-forward gap is moved forward by the gap, as {@link ZonedDateTime#of} does; in an autumn overlap
 * the earlier instant is used).</li>
 * <li><b>A session's share</b> of an enrolment is the amount divided evenly over the sessions paid for, the remainder on the last (docs
 * 6.1), so the shares always add up to the amount exactly.</li>
 * <li><b>Cancelling</b> is the individual lessons' rule applied to every session: a family that cancels at {@code now} is refunded the
 * sessions that start at least {@code tutoring.cancel_free_hours} later; the earlier ones (held, running or too close) stay paid to the
 * tutor ({@link #keptOnFamilyCancel}). A tutor or the platform cancelling a section refunds every session that has not started
 * ({@link #started}).</li>
 * </ul>
 */
public final class GroupMoney {

	private GroupMoney() {
	}

	/** The start instants of a weekly section: {@code count} sessions from {@code firstOn} at {@code time} in {@code zone}. */
	public static List<Instant> schedule(LocalDate firstOn, LocalTime time, ZoneId zone, int count) {
		List<Instant> starts = new ArrayList<>(count);
		for (int i = 0; i < count; i++) {
			starts.add(ZonedDateTime.of(firstOn.plusWeeks(i), time, zone).toInstant());
		}
		return starts;
	}

	/** The share of session {@code seq} (1-based) of an amount paid for {@code sessions} sessions: an even split, the remainder on the last. */
	public static long share(long amountMinor, int sessions, int seq) {
		if (sessions < 1 || seq < 1 || seq > sessions || amountMinor < 0) {
			throw new IllegalArgumentException("share out of range");
		}
		long base = amountMinor / sessions;
		return (seq == sessions) ? base + amountMinor % sessions : base;
	}

	/** What the sessions after the first {@code kept} are worth together: the part of the amount that is refunded when they are given up. */
	public static long sharesAfter(long amountMinor, int sessions, int kept) {
		if (kept < 0 || kept > sessions) {
			throw new IllegalArgumentException("kept out of range");
		}
		long keptTotal = 0;
		for (int seq = 1; seq <= kept; seq++) {
			keptTotal += share(amountMinor, sessions, seq);
		}
		return amountMinor - keptTotal;
	}

	/**
	 * How many of the first sessions stay paid when a family cancels at {@code now}: those whose start is less than {@code freeHours} away
	 * (or past). Sessions are ordered, so these are always the first ones.
	 */
	public static int keptOnFamilyCancel(Instant now, List<Instant> starts, int freeHours) {
		int kept = 0;
		for (Instant start : starts) {
			if (!LessonMoney.familyMayCancel(now, start, freeHours)) {
				kept++;
			}
		}
		return kept;
	}

	/** How many sessions have started by {@code now} (a tutor's or the platform's cancellation refunds the others). */
	public static int started(Instant now, List<Instant> starts) {
		int n = 0;
		for (Instant start : starts) {
			if (!start.isAfter(now)) {
				n++;
			}
		}
		return n;
	}

	/** The status of a section that has not started yet from its confirmed seats. */
	public static SectionStatus seatStatus(int confirmed, int minLearners, int maxLearners) {
		if (confirmed >= maxLearners) {
			return SectionStatus.FULL;
		}
		return (confirmed >= minLearners) ? SectionStatus.MIN_REACHED : SectionStatus.OPEN;
	}

	/** The enrolment deadline when the tutor names none: a day before the first session, never in the past of {@code now}. */
	public static Instant defaultDeadline(Instant firstStart, Instant now) {
		Instant dayBefore = firstStart.minus(Duration.ofDays(1));
		return dayBefore.isAfter(now) ? dayBefore : firstStart;
	}

	private static final Map<SectionStatus, Set<SectionStatus>> SECTION_MOVES = Map.of(
			SectionStatus.DRAFT, EnumSet.of(SectionStatus.OPEN),
			SectionStatus.OPEN, EnumSet.of(SectionStatus.MIN_REACHED, SectionStatus.FULL, SectionStatus.CANCELLED),
			SectionStatus.MIN_REACHED, EnumSet.of(SectionStatus.OPEN, SectionStatus.FULL, SectionStatus.RUNNING, SectionStatus.CANCELLED),
			SectionStatus.FULL, EnumSet.of(SectionStatus.OPEN, SectionStatus.MIN_REACHED, SectionStatus.RUNNING, SectionStatus.CANCELLED),
			SectionStatus.RUNNING, EnumSet.of(SectionStatus.COMPLETED, SectionStatus.CANCELLED),
			SectionStatus.COMPLETED, EnumSet.noneOf(SectionStatus.class),
			SectionStatus.CANCELLED, EnumSet.noneOf(SectionStatus.class));

	/** The section moves of docs section 5 (the database trigger is the same table). */
	public static boolean mayMove(SectionStatus from, SectionStatus to) {
		return SECTION_MOVES.getOrDefault(from, Set.of()).contains(to);
	}

	private static final Map<EnrolmentStatus, Set<EnrolmentStatus>> ENROLMENT_MOVES = Map.of(
			EnrolmentStatus.HELD, EnumSet.of(EnrolmentStatus.CONFIRMED, EnrolmentStatus.EXPIRED),
			EnrolmentStatus.EXPIRED, EnumSet.of(EnrolmentStatus.CONFIRMED, EnrolmentStatus.REFUNDED),
			EnrolmentStatus.CONFIRMED, EnumSet.of(EnrolmentStatus.CANCELLED, EnrolmentStatus.COMPLETED),
			EnrolmentStatus.COMPLETED, EnumSet.noneOf(EnrolmentStatus.class),
			EnrolmentStatus.CANCELLED, EnumSet.noneOf(EnrolmentStatus.class),
			EnrolmentStatus.REFUNDED, EnumSet.noneOf(EnrolmentStatus.class));

	/** The enrolment moves (the database trigger is the same table). */
	public static boolean mayMove(EnrolmentStatus from, EnrolmentStatus to) {
		return ENROLMENT_MOVES.getOrDefault(from, Set.of()).contains(to);
	}

}
