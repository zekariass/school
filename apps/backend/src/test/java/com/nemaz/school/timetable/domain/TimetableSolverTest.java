package com.nemaz.school.timetable.domain;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import com.nemaz.school.timetable.domain.TimetableSolver.BlockSpec;
import com.nemaz.school.timetable.domain.TimetableSolver.Options;
import com.nemaz.school.timetable.domain.TimetableSolver.Placement;
import com.nemaz.school.timetable.domain.TimetableSolver.Problem;
import com.nemaz.school.timetable.domain.TimetableSolver.Reason;
import com.nemaz.school.timetable.domain.TimetableSolver.Result;
import com.nemaz.school.timetable.domain.TimetableSolver.Unit;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** The generator's algorithm without a database: exact small cases, impossible ones, determinism, the time limit, a school-sized run. */
class TimetableSolverTest {

	private static final Options FAST = new Options(20_000, 7, 0, 0, System::nanoTime, null);

	/** Checks every hard constraint of a result against the problem, independently of the solver's own bookkeeping. */
	static void assertHardConstraints(Problem pb, Result r) {
		int slots = pb.days() * pb.periods();
		Map<String, Integer> classAt = new HashMap<>();
		Map<String, Integer> teacherAt = new HashMap<>();
		Map<String, Integer> roomAt = new HashMap<>();
		Map<String, Integer> perDay = new HashMap<>();
		for (BlockSpec fixed : pb.blocks()) {
			if (fixed.fixed()) {
				Unit u = unit(pb, fixed.unit());
				classAt.merge(u.classIdx() + ":" + (fixed.day() * pb.periods() + fixed.period()), 1, Integer::sum);
				for (int t : fixed.teachers()) {
					teacherAt.merge(t + ":" + (fixed.day() * pb.periods() + fixed.period()), 1, Integer::sum);
				}
				if (fixed.room() >= 0) {
					roomAt.merge(fixed.room() + ":" + (fixed.day() * pb.periods() + fixed.period()), 1, Integer::sum);
				}
				perDay.merge(fixed.unit() + ":" + fixed.day(), 1, Integer::sum);
			}
		}
		for (Placement p : r.placements()) {
			Unit u = unit(pb, p.unit());
			assertThat(p.day()).isBetween(0, pb.days() - 1);
			assertThat(p.period() + p.size()).isLessThanOrEqualTo(pb.periods());
			if (p.size() == 2) {
				assertThat(pb.doubleOk()[p.period()]).as("a double starts where one may").isTrue();
			}
			for (int i = 0; i < p.size(); i++) {
				int slot = p.day() * pb.periods() + p.period() + i;
				assertThat(slot).isLessThan(slots);
				assertThat(classAt.merge(u.classIdx() + ":" + slot, 1, Integer::sum)).as("class double-booked at " + slot).isEqualTo(1);
				if (p.teacher() >= 0) {
					assertThat(teacherAt.merge(p.teacher() + ":" + slot, 1, Integer::sum)).as("teacher double-booked at " + slot).isEqualTo(1);
					if (pb.teacherBlocked() != null && pb.teacherBlocked()[p.teacher()] != null) {
						assertThat(pb.teacherBlocked()[p.teacher()][slot]).as("teacher unavailable at " + slot).isFalse();
					}
				}
				if (p.room() >= 0) {
					assertThat(roomAt.merge(p.room() + ":" + slot, 1, Integer::sum)).as("room double-booked at " + slot).isEqualTo(1);
				}
				perDay.merge(p.unit() + ":" + p.day(), 1, Integer::sum);
			}
			if (p.room() >= 0) {
				int cap = pb.roomCapacity()[p.room()];
				assertThat(cap <= 0 || pb.classSize()[u.classIdx()] <= 0 || cap >= pb.classSize()[u.classIdx()]).as("room capacity").isTrue();
			}
		}
		perDay.forEach((key, count) -> {
			int unit = Integer.parseInt(key.substring(0, key.indexOf(':')));
			assertThat(count).as("lessons of unit " + key + " on a day").isLessThanOrEqualTo(unit(pb, unit).maxPerDay());
		});
		// every movable lesson is either placed or reported
		int wanted = 0;
		for (BlockSpec s : pb.blocks()) {
			wanted += s.fixed() ? 0 : s.size();
		}
		assertThat(r.placedLessons() + r.unplacedLessons()).isEqualTo(wanted);
	}

	private static Unit unit(Problem pb, int index) {
		return pb.units().get(index);
	}

	@Test
	void aSmallProblemIsSolvedExactlyAndWithoutClashes() {
		// 2 classes, 2 teachers, 1 day x 2 periods: each class has maths and english once, the teachers teach both classes
		SolverFixtures.Builder b = new SolverFixtures.Builder(1, 2, 2, 2);
		b.need(0, 0, 0, 1, 1, false, -1);
		b.need(0, 1, 1, 1, 1, false, -1);
		b.need(1, 0, 0, 1, 1, false, -1);
		b.need(1, 1, 1, 1, 1, false, -1);
		Problem pb = b.build();
		Result r = TimetableSolver.solve(pb, FAST);
		assertThat(r.unplaced()).isEmpty();
		assertThat(r.placedLessons()).isEqualTo(4);
		assertHardConstraints(pb, r);
		assertThat(r.penalty().total()).as("no gap, nothing to spread").isZero();
	}

	@Test
	void aPerfectLatinSquareIsFoundWhenEverySlotIsNeeded() {
		// 5 classes x 5 teachers x 5 periods, one day: every teacher teaches every class once: a Latin square
		int n = 5;
		SolverFixtures.Builder b = new SolverFixtures.Builder(1, n, n, n);
		for (int c = 0; c < n; c++) {
			for (int t = 0; t < n; t++) {
				b.need(c, t, t, 1, 1, false, -1);
			}
		}
		Problem pb = b.build();
		Result r = TimetableSolver.solve(pb, FAST);
		assertThat(r.unplaced()).isEmpty();
		assertThat(r.placedLessons()).isEqualTo(n * n);
		assertHardConstraints(pb, r);
	}

	@Test
	void anOverloadedTeacherIsReportedWithTheNumbers() {
		// one teacher has to teach 3 lessons in a week of 2 slots
		SolverFixtures.Builder b = new SolverFixtures.Builder(1, 2, 3, 1);
		b.need(0, 0, 0, 1, 1, false, -1);
		b.need(1, 0, 0, 1, 1, false, -1);
		b.need(2, 0, 0, 1, 1, false, -1);
		Problem pb = b.build();
		Result r = TimetableSolver.solve(pb, FAST);
		assertThat(r.placedLessons()).isEqualTo(2);
		assertThat(r.unplaced()).hasSize(1);
		assertThat(r.unplaced().getFirst().reason()).isEqualTo(Reason.TEACHER_OVERLOADED);
		assertThat(r.unplaced().getFirst().a()).isEqualTo(3);
		assertThat(r.unplaced().getFirst().b()).isEqualTo(2);
		assertHardConstraints(pb, r);
	}

	@Test
	void anUnavailableTeacherAndAFullClassNeverMeet() {
		// the class is only free in period 1 (its other lesson is fixed there at 0), the teacher is unavailable in period 1
		SolverFixtures.Builder b = new SolverFixtures.Builder(1, 2, 1, 2);
		b.units.add(new TimetableSolver.Unit(0, 5, 8));
		b.blocks.add(BlockSpec.fixed(0, new int[] { 1 }, 0, 0, -1));
		b.need(0, 0, 0, 1, 1, false, -1);
		b.block(0, 0, 1);
		Problem pb = b.build();
		Result r = TimetableSolver.solve(pb, FAST);
		assertThat(r.placedLessons()).isZero();
		assertThat(r.unplaced()).hasSize(1);
		assertThat(r.unplaced().getFirst().reason()).isEqualTo(Reason.NO_COMMON_SLOT);
		assertThat(r.unplaced().getFirst().a()).as("the class is free once").isEqualTo(1);
		assertThat(r.unplaced().getFirst().b()).as("the teacher is free once, at the other period").isEqualTo(1);
	}

	@Test
	void aLabThatDoesNotExistAndTheDailyLimitAreNamed() {
		SolverFixtures.Builder b = new SolverFixtures.Builder(2, 4, 1, 1);
		b.room(SolverFixtures.CLASSROOM, 40);
		b.need(0, 0, 0, 2, 1, false, SolverFixtures.LAB);
		// 5 lessons, at most 2 a day over 2 days
		b.need(0, 1, 0, 5, 2, false, -1);
		Problem pb = b.build();
		Result r = TimetableSolver.solve(pb, FAST);
		assertThat(r.unplaced()).extracting(TimetableSolver.Unplaced::reason).contains(Reason.NO_ROOM, Reason.MAX_PER_DAY);
		assertThat(r.placedLessons()).as("the four lessons that can be placed are").isEqualTo(4);
		assertHardConstraints(pb, r);
	}

	@Test
	void roomsOfTheRightTypeAndSizeAreUsedAndNeverTwiceAtOnce() {
		// 3 classes need a lab twice, there are two labs (one too small for class 2), 1 day x 3 periods
		SolverFixtures.Builder b = new SolverFixtures.Builder(1, 3, 3, 3);
		b.room(SolverFixtures.LAB, 30).room(SolverFixtures.LAB, 20);
		b.classSize[0] = 18;
		b.classSize[1] = 18;
		b.classSize[2] = 28;
		for (int c = 0; c < 3; c++) {
			b.need(c, 0, c, 2, 2, false, SolverFixtures.LAB);
		}
		Problem pb = b.build();
		Result r = TimetableSolver.solve(pb, FAST);
		assertHardConstraints(pb, r);
		// class 2 can only use room 0; classes 0 and 1 share what is left: 6 lessons need 6 of the 6 lab slots, but class 2's
		// two lessons take room 0, so the small lab holds only four of the remaining lessons
		assertThat(r.placedLessons()).isEqualTo(6);
		for (Placement p : r.placements()) {
			if (p.unit() == 2) {
				assertThat(p.room()).isZero();
			}
		}
	}

	@Test
	void lockedLessonsStayAndOthersWorkAroundThem() {
		SolverFixtures.Builder b = new SolverFixtures.Builder(1, 3, 1, 1);
		b.units.add(new TimetableSolver.Unit(0, 0, 3));
		b.blocks.add(BlockSpec.fixed(0, new int[] { 0 }, 0, 1, -1));
		b.need(0, 1, 0, 2, 2, false, -1);
		Problem pb = b.build();
		Result r = TimetableSolver.solve(pb, FAST);
		assertThat(r.unplaced()).isEmpty();
		assertThat(r.placements()).extracting(Placement::period).containsExactlyInAnyOrder(0, 2);
		assertHardConstraints(pb, r);
	}

	@Test
	void aDoubleIsTwoConsecutivePeriodsAndIsSplitOnlyWhenItMustBe() {
		// 1 day x 4 periods; periods 1 and 2 are not "consecutive" (a break between): doubles fit at 0 and 2 only
		SolverFixtures.Builder b = new SolverFixtures.Builder(1, 4, 1, 1);
		b.doubleOk[1] = false;
		b.need(0, 0, 0, 2, 2, true, -1);
		Problem pb = b.build();
		Result r = TimetableSolver.solve(pb, FAST);
		assertThat(r.unplaced()).isEmpty();
		assertThat(r.placements()).hasSize(1);
		assertThat(r.placements().getFirst().size()).isEqualTo(2);
		assertThat(r.splitDoubles()).isZero();
		// a double and a single fit the four periods around the break
		SolverFixtures.Builder c = new SolverFixtures.Builder(1, 4, 1, 1);
		c.doubleOk[1] = false;
		c.need(0, 0, 0, 2, 2, true, -1);
		c.need(0, 1, 0, 1, 1, false, -1);
		Result split = TimetableSolver.solve(c.build(), FAST);
		assertThat(split.unplaced()).isEmpty();
		assertThat(split.placedLessons()).isEqualTo(3);
		// a double that can never fit is placed as two singles and counted
		SolverFixtures.Builder d = new SolverFixtures.Builder(1, 3, 1, 1);
		d.doubleOk[0] = false;
		d.doubleOk[1] = false;
		d.need(0, 0, 0, 2, 2, true, -1);
		Result singles = TimetableSolver.solve(d.build(), FAST);
		assertThat(singles.unplaced()).isEmpty();
		assertThat(singles.splitDoubles()).isEqualTo(1);
		assertThat(singles.placements()).allMatch((p) -> p.size() == 1);
	}

	@Test
	void aSubjectIsSpreadOverTheDaysAndAClassHasNoGapsWhenItCanAvoidThem() {
		// one class, 5 days x 6 periods, maths 5 times a week and english 5 times, separate teachers: a clean week has one of each a day
		SolverFixtures.Builder b = new SolverFixtures.Builder(5, 6, 1, 2);
		b.need(0, 0, 0, 5, 2, false, -1);
		b.need(0, 1, 1, 5, 2, false, -1);
		Problem pb = b.build();
		Result r = TimetableSolver.solve(pb, FAST);
		assertThat(r.unplaced()).isEmpty();
		assertHardConstraints(pb, r);
		assertThat(r.penalty().spread()).as("one of each subject a day").isZero();
		assertThat(r.penalty().classGaps()).as("no free period inside a day").isZero();
		assertThat(r.penalty().total()).isLessThanOrEqualTo(r.initialPenalty().total());
	}

	@Test
	void theSameSeedGivesTheSameTimetableAndAnotherSeedMayDiffer() {
		Problem pb = SolverFixtures.school(8, 12, 3);
		Options a = new Options(60_000, 11, 0, 20_000, System::nanoTime, null);
		Result first = TimetableSolver.solve(pb, a);
		Result second = TimetableSolver.solve(pb, a);
		assertThat(first.placements()).isEqualTo(second.placements());
		assertThat(first.penalty()).isEqualTo(second.penalty());
		assertThat(first.timeLimitReached()).isFalse();
		assertHardConstraints(pb, first);
	}

	@Test
	void theTimeLimitIsRespectedAndThePartialResultIsStillClashFree() {
		Problem pb = SolverFixtures.school(40, 60, 5);
		// a clock that jumps 50 ms on every read: a 400 ms limit is over after a handful of reads
		AtomicLong now = new AtomicLong();
		Options o = new Options(400, 1, 0, 0, () -> now.addAndGet(50_000_000L), null);
		Result r = TimetableSolver.solve(pb, o);
		assertThat(r.timeLimitReached()).isTrue();
		assertThat(r.elapsedMillis()).as("stops within a few clock reads of the limit").isLessThan(1_000);
		assertHardConstraints(pb, r);
		// and with the real clock: a one second limit on a school-sized problem ends in about a second
		long start = System.nanoTime();
		Result real = TimetableSolver.solve(pb, new Options(1_000, 1, 0, 0, System::nanoTime, null));
		assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(3_000);
		assertHardConstraints(pb, real);
	}

	@Test
	void aCancelRequestStopsTheSearch() {
		Problem pb = SolverFixtures.school(10, 20, 9);
		Options o = new Options(60_000, 1, 0, 0, System::nanoTime, (phase, percent) -> false);
		Result r = TimetableSolver.solve(pb, o);
		assertThat(r.cancelled()).isTrue();
		assertHardConstraints(pb, r);
	}

	@Test
	void aVeryFullSchoolStillPlacesEverythingOrExplainsWhy() {
		// 95 percent of every class's week is lessons
		Problem pb = SolverFixtures.school(20, 40, 77, new int[] { 6, 5, 5, 4, 4, 3, 3, 2, 2, 2, 1, 1 });
		Result r = TimetableSolver.solve(pb, new Options(20_000, 3, 0, 0, System::nanoTime, null));
		System.out.printf("tight 20 classes / 40 teachers: %d ms, placed %d, unplaced %d, penalty %d%n", r.elapsedMillis(), r.placedLessons(),
				r.unplacedLessons(), r.penalty().total());
		r.unplaced().forEach((u) -> System.out.println("UNPLACED " + u));
		assertHardConstraints(pb, r);
		assertThat(r.unplaced()).allMatch((u) -> u.reason() != null);
		assertThat(r.unplacedLessons()).as("a feasible school is nearly always completed").isLessThanOrEqualTo(4);
	}

	@Test
	void aSchoolOfFortyClassesAndSixtyTeachersIsSolvedWellInsideTheLimit() {
		Problem pb = SolverFixtures.school(40, 60, 2026);
		long start = System.nanoTime();
		Result r = TimetableSolver.solve(pb, new Options(30_000, 42, 0, 0, System::nanoTime, null));
		long millis = (System.nanoTime() - start) / 1_000_000;
		System.out.printf("benchmark 40 classes / 60 teachers: %d ms, placed %d, unplaced %d, split %d, repair %d, improve %d, penalty %d -> %d "
				+ "(class gaps %d, teacher gaps %d, spread %d, balance %d)%n", millis, r.placedLessons(), r.unplacedLessons(),
				r.splitDoubles(), r.repairIterations(), r.improveIterations(), r.initialPenalty().total(), r.penalty().total(),
				r.penalty().classGaps(), r.penalty().teacherGaps(), r.penalty().spread(), r.penalty().teacherBalance());
		r.unplaced().forEach((u) -> System.out.println("UNPLACED " + u));
		assertHardConstraints(pb, r);
		assertThat(r.unplacedLessons()).isZero();
		assertThat(millis).as("the 30 s limit holds even on a loaded machine").isLessThan(35_000);
		assertThat(r.penalty().total()).isLessThanOrEqualTo(r.initialPenalty().total());
		Set<Integer> classesPlaced = new HashSet<>();
		r.placements().forEach((p) -> classesPlaced.add(pb.units().get(p.unit()).classIdx()));
		assertThat(classesPlaced).hasSize(40);
	}

}
