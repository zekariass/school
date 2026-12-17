package com.nemaz.school.timetable.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

import com.nemaz.school.timetable.domain.TimetableSolver.BlockSpec;
import com.nemaz.school.timetable.domain.TimetableSolver.Problem;
import com.nemaz.school.timetable.domain.TimetableSolver.Unit;

/** Builders of solver problems for the tests: a hand-made small one and a random school of a given size. */
final class SolverFixtures {

	static final int CLASSROOM = 0;

	static final int LAB = 1;

	private SolverFixtures() {
	}

	/** Collects units and blocks. */
	static final class Builder {

		final int days;

		final int periods;

		final boolean[] doubleOk;

		final int classCount;

		final int teacherCount;

		final List<Unit> units = new ArrayList<>();

		final List<BlockSpec> blocks = new ArrayList<>();

		final List<Integer> roomTypes = new ArrayList<>();

		final List<Integer> roomCapacities = new ArrayList<>();

		int[] classSize;

		boolean[][] blocked;

		Builder(int days, int periods, int classCount, int teacherCount) {
			this.days = days;
			this.periods = periods;
			this.classCount = classCount;
			this.teacherCount = teacherCount;
			this.doubleOk = new boolean[periods];
			for (int p = 0; p + 1 < periods; p++) {
				this.doubleOk[p] = true;
			}
			this.classSize = new int[classCount];
			this.blocked = new boolean[teacherCount][days * periods];
		}

		Builder room(int type, int capacity) {
			this.roomTypes.add(type);
			this.roomCapacities.add(capacity);
			return this;
		}

		/** A requirement: periodsPerWeek lessons, as doubles when asked (an odd one stays single). Returns the unit index. */
		int need(int cls, int subject, int teacher, int perWeek, int maxPerDay, boolean doubles, int roomType) {
			int unit = this.units.size();
			this.units.add(new Unit(cls, subject, maxPerDay));
			int left = perWeek;
			if (doubles) {
				while (left >= 2) {
					this.blocks.add(BlockSpec.movable(unit, teacher, 2, roomType));
					left -= 2;
				}
			}
			while (left > 0) {
				this.blocks.add(BlockSpec.movable(unit, teacher, 1, roomType));
				left--;
			}
			return unit;
		}

		void block(int teacher, int day, int period) {
			this.blocked[teacher][day * this.periods + period] = true;
		}

		Problem build() {
			return new Problem(this.days, this.periods, this.doubleOk, this.classCount, this.classSize, this.teacherCount, this.blocked,
					this.roomTypes.stream().mapToInt(Integer::intValue).toArray(),
					this.roomCapacities.stream().mapToInt(Integer::intValue).toArray(), this.units, this.blocks);
		}

	}

	/**
	 * A random school: {@code classes} classes of 8 periods x 5 days, {@code teachers} teachers, 12 subjects per class taught
	 * by the teacher group of the subject, two subjects needing a lab (eight labs), one needing double periods, and a few
	 * unavailable periods per teacher. About 80 percent of each class's week is lessons.
	 */
	static Problem school(int classes, int teachers, long seed) {
		return school(classes, teachers, seed, new int[] { 5, 4, 4, 3, 3, 3, 2, 2, 2, 2, 1, 1 });
	}

	/** The same with the weekly lessons of the 12 subjects given (subject 0 limited to 2 a day, 6 and 7 in labs, 8 in doubles). */
	static Problem school(int classes, int teachers, long seed, int[] perWeek) {
		SplittableRandom rnd = new SplittableRandom(seed);
		int days = 5;
		int periods = 8;
		Builder b = new Builder(days, periods, classes, teachers);
		for (int r = 0; r < 6; r++) {
			b.room(CLASSROOM, 40);
		}
		for (int r = 0; r < 8; r++) {
			b.room(LAB, 36);
		}
		int subjects = perWeek.length;
		int[] load = new int[teachers];
		int pool = Math.max(2, Math.min(teachers, 2 * teachers / subjects + 2));
		for (int c = 0; c < classes; c++) {
			b.classSize[c] = 25 + rnd.nextInt(10);
			for (int s = 0; s < subjects; s++) {
				// the teachers of subject s are a pool that overlaps the neighbouring subjects' pools; the least loaded one takes the class
				int teacher = -1;
				for (int k = 0; k < pool; k++) {
					int candidate = (s * teachers / subjects + k) % teachers;
					if (teacher < 0 || load[candidate] < load[teacher]) {
						teacher = candidate;
					}
				}
				load[teacher] += perWeek[s];
				boolean lab = s == 6 || s == 7;
				b.need(c, s, teacher, perWeek[s], (s == 0 || s == 8) ? 2 : (perWeek[s] >= 3 ? 2 : 1), s == 8 && perWeek[s] >= 2, lab ? LAB : -1);
			}
		}
		for (int t = 0; t < teachers; t++) {
			for (int k = 0; k < 4; k++) {
				b.block(t, rnd.nextInt(days), rnd.nextInt(periods));
			}
		}
		return b.build();
	}

}
