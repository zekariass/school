package com.nemaz.school.tutoring.application;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

import com.nemaz.school.tutoring.application.BookingModels.BookingStatus;

/**
 * The pure rules of a lesson's money and states (docs/Tutor_Marketplace.md 5, 6.1, 6.3; D59, D60), tested without a database.
 */
public final class LessonMoney {

	private LessonMoney() {
	}

	/** Basis points in one whole. */
	public static final long BPS = 10_000L;

	/**
	 * The platform's commission on what was kept: {@code round_half_up(kept × bps / 10000)} in integer arithmetic (exact; no floating
	 * point). Never negative, never more than what was kept.
	 */
	public static long commission(long keptMinor, int bps) {
		if (keptMinor < 0 || bps < 0 || bps > BPS) {
			throw new IllegalArgumentException("kept amount and rate must be in range");
		}
		long product = Math.multiplyExact(keptMinor, (long) bps);
		return Math.addExact(product, BPS / 2) / BPS;
	}

	/** What the tutor earns: what was kept minus the commission. Provider costs are never deducted (D59). */
	public static long tutorNet(long keptMinor, int bps) {
		return keptMinor - commission(keptMinor, bps);
	}

	/**
	 * Whether a family's cancellation at {@code now} is free (a full refund): at least {@code freeHours} real hours before the start,
	 * counted on instants, so a daylight-saving change in the tutor's zone neither adds nor takes an hour. The boundary instant itself is
	 * still free.
	 */
	public static boolean familyMayCancel(Instant now, Instant startsAt, int freeHours) {
		return !now.isAfter(cancelFreeUntil(startsAt, freeHours));
	}

	/**
	 * The last instant of a family's free cancellation of a booking: the value stored when it was paid (kept the later one when operations
	 * moved the lesson: a move never shortens it), else, for a lesson paid before the value was stored, the start less the hours.
	 */
	public static Instant cancelFreeUntil(Instant stored, Instant startsAt, int freeHours) {
		return (stored != null) ? stored : cancelFreeUntil(startsAt, freeHours);
	}

	/** The last instant at which a family's cancellation is free. */
	public static Instant cancelFreeUntil(Instant startsAt, int freeHours) {
		return startsAt.minus(Duration.ofHours(freeHours));
	}

	/**
	 * Whether a tutor's verified presence counts as having taught: at least {@code minPct} percent of the scheduled minutes (integer
	 * arithmetic; the boundary itself counts).
	 */
	public static boolean tutorTaught(long presentSeconds, int durationMinutes, int minPct) {
		return Math.multiplyExact(presentSeconds, 100L) >= Math.multiplyExact(60L * durationMinutes, (long) minPct);
	}

	/** The moves of docs section 5, plus the two of a late payment (EXPIRED to CONFIRMED or to REFUNDED). The database trigger is the same table. */
	private static final Map<BookingStatus, Set<BookingStatus>> MOVES = Map.of(
			BookingStatus.HELD, EnumSet.of(BookingStatus.CONFIRMED, BookingStatus.EXPIRED),
			BookingStatus.EXPIRED, EnumSet.of(BookingStatus.CONFIRMED, BookingStatus.REFUNDED),
			BookingStatus.CONFIRMED, EnumSet.of(BookingStatus.IN_PROGRESS, BookingStatus.CANCELLED, BookingStatus.COMPLETED, BookingStatus.REFUNDED),
			BookingStatus.IN_PROGRESS, EnumSet.of(BookingStatus.CANCELLED, BookingStatus.COMPLETED, BookingStatus.REFUNDED),
			BookingStatus.CANCELLED, EnumSet.of(BookingStatus.REFUNDED),
			BookingStatus.COMPLETED, EnumSet.of(BookingStatus.DISPUTED, BookingStatus.REFUNDED),
			BookingStatus.DISPUTED, EnumSet.of(BookingStatus.COMPLETED, BookingStatus.REFUNDED),
			BookingStatus.REFUNDED, EnumSet.noneOf(BookingStatus.class));

	/** Whether a booking may move from one status to another. */
	public static boolean mayMove(BookingStatus from, BookingStatus to) {
		return MOVES.getOrDefault(from, Set.of()).contains(to);
	}

}
