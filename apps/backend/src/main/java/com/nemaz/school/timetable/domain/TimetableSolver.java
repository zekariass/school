package com.nemaz.school.timetable.domain;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.function.LongSupplier;

/**
 * The timetable generator's algorithm (M38): plain Java, no dependencies, deterministic for a seed. It works on small integers
 * (class, teacher and room indexes, a weekday index and a lesson-period index) and knows nothing about the database; the caller
 * ({@code GenerationRunner}) translates the school's data into a {@link Problem} and the {@link Result} back into lessons.
 *
 * <h2>Hard constraints (never broken)</h2>
 * A class, a teacher and a room are each in one place per slot; a teacher is never put into a period they are unavailable for;
 * only lesson periods exist in the problem (breaks are not slots); a lesson that needs a room type gets a free room of that type
 * whose capacity holds the class; a subject has at most {@code maxPerDay} lessons of a class on one day; a double lesson is two
 * consecutive lesson periods (no break between). Fixed lessons (locked ones kept by the caller) are never moved.
 *
 * <h2>Soft constraints (scored, lower is better, 0 is perfect)</h2>
 * {@link #W_CLASS_GAP} per free period inside a class's day, {@link #W_SPREAD} for each lesson of a subject beyond an even spread
 * over the days (squared, so three on a day cost more than two), {@link #W_TEACHER_GAP} per free period inside a teacher's day and
 * {@link #W_BALANCE} times the squared excess of a teacher's days over an even split (balances the days). A double requirement
 * that could not be placed as a double and was split into two singles is counted ({@code splitDoubles}).
 *
 * <h2>Search</h2>
 * <ol>
 * <li><b>Construction with repair.</b> Blocks (a lesson, or two for a double) are queued, most constrained first (loaded teacher,
 * special room, double, tight daily limit). Each takes the free slot of least penalty; when none is free, the slot with the
 * fewest conflicting blocks, which are ejected and queued again (min-conflicts with a tabu list: an ejected block may not return
 * to the slot it left for a few steps). This is the bounded backtracking: it is capped by iterations, stops when the number of
 * unplaced blocks has not improved for a while, and keeps the best state seen. Doubles that cannot be placed are then split into
 * singles and the repair runs once more.</li>
 * <li><b>Improvement.</b> Simulated annealing over two moves, relocating one lesson to another free slot and swapping two lessons
 * of one class, both only into hard-feasible states, within the remaining time; the best state is returned.</li>
 * </ol>
 * The result is a function of the problem, the seed and the iteration caps; the time limit only cuts the search short (a run that
 * stops on its iteration caps before the limit is exactly repeatable).
 *
 * <h2>Unplaced lessons</h2>
 * Each comes with a {@link Reason}: provable ones (the teacher or class has more lessons than slots, no room of the type, the daily
 * limit) from counting, otherwise from the final state (no slot where class and teacher are both free, rooms busy, nothing found).
 */
public final class TimetableSolver {

	/** Penalty weights, see the class comment. */
	public static final int W_CLASS_GAP = 10;

	public static final int W_SPREAD = 4;

	public static final int W_TEACHER_GAP = 3;

	public static final int W_BALANCE = 1;

	private static final int INFEASIBLE = -2;

	private TimetableSolver() {
	}

	// --- input ---------------------------------------------------------------------------------------

	/** The lessons of one class and subject: the daily limit applies to them together. */
	public record Unit(int classIdx, int subjectIdx, int maxPerDay) {
	}

	/**
	 * A block to place (size 1 lesson or 2 for a double; one teacher at most; roomType -1 = no room needed) or an existing fixed
	 * lesson (day, period and room given; several teachers possible).
	 */
	public record BlockSpec(int unit, int[] teachers, int size, int roomType, boolean fixed, int day, int period, int room) {

		public static BlockSpec movable(int unit, int teacher, int size, int roomType) {
			return new BlockSpec(unit, (teacher < 0) ? new int[0] : new int[] { teacher }, size, roomType, false, -1, -1, -1);
		}

		public static BlockSpec fixed(int unit, int[] teachers, int day, int period, int room) {
			return new BlockSpec(unit, teachers, 1, -1, true, day, period, room);
		}

	}

	/**
	 * @param days number of working days (day indexes 0..days-1)
	 * @param periods number of lesson periods per day (indexes 0..periods-1, in bell order; breaks are not periods)
	 * @param doubleOk doubleOk[p]: period p and p+1 may form a double lesson (consecutive period numbers)
	 * @param classCount number of classes
	 * @param classSize students per class (0 = unknown)
	 * @param teacherCount number of teachers
	 * @param teacherBlocked teacherBlocked[t][day * periods + period]: teacher t is unavailable then (may be null = never)
	 * @param roomType type code of each room (0..9)
	 * @param roomCapacity capacity of each room (0 = unknown, treated as fitting any class)
	 * @param units class and subject groups
	 * @param blocks the lessons
	 */
	public record Problem(int days, int periods, boolean[] doubleOk, int classCount, int[] classSize, int teacherCount,
			boolean[][] teacherBlocked, int[] roomType, int[] roomCapacity, List<Unit> units, List<BlockSpec> blocks) {
	}

	/** Called now and then; returning false asks the search to stop at once (the result is then partial). */
	@FunctionalInterface
	public interface Progress {

		boolean update(String phase, int percent);

	}

	/**
	 * @param timeLimitMillis wall-clock limit of the whole search
	 * @param seed random seed
	 * @param maxRepairIterations cap of the repair loop (0 = a default from the problem size)
	 * @param maxImproveIterations cap of the improvement moves (0 = a default from the problem size)
	 * @param nanoClock the clock (nanoseconds); tests inject one
	 * @param progress optional listener
	 */
	public record Options(long timeLimitMillis, long seed, long maxRepairIterations, long maxImproveIterations, LongSupplier nanoClock,
			Progress progress) {

		public static Options of(long timeLimitMillis, long seed) {
			return new Options(timeLimitMillis, seed, 0, 0, System::nanoTime, null);
		}

	}

	// --- output --------------------------------------------------------------------------------------

	public enum Reason {

		/** The class has more lessons than the week has periods (a = lessons, b = periods). */
		CLASS_OVERLOADED,
		/** The teacher has more lessons than available periods (a = lessons, b = available periods). */
		TEACHER_OVERLOADED,
		/** No room of the needed type holds the class, or all such rooms are full all week (a = lessons wanted, b = room periods). */
		NO_ROOM,
		/** The subject needs more lessons than days times the daily limit allow (a = lessons, b = days times limit). */
		MAX_PER_DAY,
		/** The class and the teacher are never free at the same time (a = periods the class is free, b = the teacher). */
		NO_COMMON_SLOT,
		/** Class and teacher are free together but every suitable room is taken (a = such periods). */
		ROOM_BUSY,
		/** Nothing provable: no arrangement was found in the time and steps allowed (a = periods where class and teacher are free). */
		NOT_FOUND

	}

	/** Lessons of one class and subject (and teacher) that could not be placed. */
	public record Unplaced(int unit, int teacher, int lessons, Reason reason, int a, int b) {
	}

	/** One placed block: a lesson, or two consecutive periods for a double. */
	public record Placement(int unit, int teacher, int size, int day, int period, int room) {
	}

	public record Penalty(long total, long classGaps, long teacherGaps, long spread, long teacherBalance) {
	}

	public record Result(List<Placement> placements, List<Unplaced> unplaced, Penalty initialPenalty, Penalty penalty,
			int placedLessons, int unplacedLessons, int splitDoubles, long repairIterations, long improveIterations,
			long elapsedMillis, boolean timeLimitReached, boolean cancelled) {
	}

	// --- entry point -------------------------------------------------------------------------------------

	public static Result solve(Problem problem, Options options) {
		return new Search(problem, options).run();
	}

	// --- the search ----------------------------------------------------------------------------------

	private static final class B {

		final int id;

		final int unit;

		final int cls;

		final int[] teachers;

		final boolean fixed;

		final int roomType;

		int size;

		int day = -1;

		int per = -1;

		int room = -1;

		int difficulty;

		B(int id, int unit, int cls, int[] teachers, int size, int roomType, boolean fixed) {
			this.id = id;
			this.unit = unit;
			this.cls = cls;
			this.teachers = teachers;
			this.size = size;
			this.roomType = roomType;
			this.fixed = fixed;
		}

		boolean placed() {
			return this.day >= 0;
		}

	}

	private static final class Search {

		final Problem pb;

		final Options opt;

		final int days;

		final int periods;

		final int slots;

		final B[] blocks;

		int n;

		final int[] classOcc;

		final int[] teacherOcc;

		final int[] roomOcc;

		final boolean[] blocked;

		final int[] unitLessons;

		final int[] unitBlocks;

		final int[] unitMax;

		final int[][][] eligible;

		final SplittableRandom rnd;

		final long[] tabu;

		final long start;

		final long deadline;

		final boolean anyDouble;

		long cost;

		long repairIterations;

		long improveIterations;

		int splitDoubles;

		boolean timeUp;

		boolean cancelled;

		final List<B> conflictBuffer = new ArrayList<>();

		Search(Problem pb, Options opt) {
			this.pb = pb;
			this.opt = opt;
			this.days = pb.days();
			this.periods = pb.periods();
			this.slots = this.days * this.periods;
			int doubles = 0;
			for (BlockSpec s : pb.blocks()) {
				if (!s.fixed() && s.size() == 2) {
					doubles++;
				}
			}
			boolean any = false;
			for (boolean ok : pb.doubleOk()) {
				any |= ok;
			}
			this.anyDouble = any;
			this.blocks = new B[pb.blocks().size() + doubles];
			this.classOcc = new int[Math.max(1, pb.classCount()) * this.slots];
			Arrays.fill(this.classOcc, -1);
			this.teacherOcc = new int[Math.max(1, pb.teacherCount()) * this.slots];
			Arrays.fill(this.teacherOcc, -1);
			this.roomOcc = new int[Math.max(1, pb.roomType().length) * this.slots];
			Arrays.fill(this.roomOcc, -1);
			this.blocked = new boolean[Math.max(1, pb.teacherCount()) * this.slots];
			if (pb.teacherBlocked() != null) {
				for (int t = 0; t < pb.teacherCount(); t++) {
					if (pb.teacherBlocked()[t] != null) {
						for (int s = 0; s < this.slots; s++) {
							this.blocked[t * this.slots + s] = pb.teacherBlocked()[t][s];
						}
					}
				}
			}
			this.unitLessons = new int[pb.units().size() * this.days];
			this.unitBlocks = new int[pb.units().size() * this.days];
			this.unitMax = new int[pb.units().size()];
			for (int u = 0; u < pb.units().size(); u++) {
				this.unitMax[u] = pb.units().get(u).maxPerDay();
			}
			this.eligible = new int[Math.max(1, pb.classCount())][10][];
			for (int c = 0; c < pb.classCount(); c++) {
				for (int type = 0; type < 10; type++) {
					final int cls = c;
					final int t = type;
					this.eligible[c][type] = java.util.stream.IntStream.range(0, pb.roomType().length)
						.filter((r) -> pb.roomType()[r] == t)
						.filter((r) -> pb.roomCapacity()[r] <= 0 || pb.classSize()[cls] <= 0 || pb.roomCapacity()[r] >= pb.classSize()[cls])
						.boxed()
						.sorted(Comparator.<Integer>comparingInt((r) -> (pb.roomCapacity()[r] <= 0) ? Integer.MAX_VALUE : pb.roomCapacity()[r])
							.thenComparingInt((r) -> r))
						.mapToInt(Integer::intValue)
						.toArray();
				}
			}
			this.rnd = new SplittableRandom(opt.seed());
			this.tabu = new long[this.blocks.length * this.slots];
			this.start = opt.nanoClock().getAsLong();
			this.deadline = this.start + opt.timeLimitMillis() * 1_000_000L;
		}

		// ---- driver ----

		Result run() {
			List<B> movable = new ArrayList<>();
			for (BlockSpec s : this.pb.blocks()) {
				Unit u = this.pb.units().get(s.unit());
				if (s.fixed()) {
					B b = new B(this.n, s.unit(), u.classIdx(), s.teachers(), s.size(), s.roomType(), true);
					this.blocks[this.n++] = b;
					apply(b, s.day(), s.period(), s.room());
				}
				else if (s.size() == 2 && (!this.anyDouble || u.maxPerDay() < 2)) {
					// a double that can never exist here: two singles from the start
					for (int i = 0; i < 2; i++) {
						B b = new B(this.n, s.unit(), u.classIdx(), s.teachers(), 1, s.roomType(), false);
						this.blocks[this.n++] = b;
						movable.add(b);
					}
					this.splitDoubles++;
				}
				else {
					B b = new B(this.n, s.unit(), u.classIdx(), s.teachers(), s.size(), s.roomType(), false);
					this.blocks[this.n++] = b;
					movable.add(b);
				}
			}
			Diagnosis diagnosis = new Diagnosis(this);
			rank(movable);
			report("construct", 0);
			long limit = Math.max(1, this.deadline - this.start);
			repair(movable, this.start + (limit * 5) / 10);
			if (!this.timeUp && !this.cancelled && unplacedDoubles(movable)) {
				for (B b : new ArrayList<>(movable)) {
					if (!b.placed() && b.size == 2) {
						B twin = new B(this.n, b.unit, b.cls, b.teachers, 1, b.roomType, false);
						this.blocks[this.n++] = twin;
						b.size = 1;
						twin.difficulty = b.difficulty;
						movable.add(twin);
						this.splitDoubles++;
					}
				}
				repair(movable, this.start + (limit * 75) / 100);
			}
			Penalty initial = penalty();
			if (!this.timeUp && !this.cancelled) {
				improve(movable);
			}
			return result(movable, initial, diagnosis);
		}

		boolean unplacedDoubles(List<B> movable) {
			for (B b : movable) {
				if (!b.placed() && b.size == 2) {
					return true;
				}
			}
			return false;
		}

		void report(String phase, int percent) {
			if (this.opt.progress() != null && !this.opt.progress().update(phase, percent)) {
				this.cancelled = true;
			}
		}

		/** True once the clock passed {@code until}; passing the final deadline also marks the run as cut short. */
		boolean passed(long until) {
			if (this.opt.nanoClock().getAsLong() >= until) {
				if (until >= this.deadline) {
					this.timeUp = true;
				}
				return true;
			}
			return false;
		}

		// ---- difficulty order ----

		void rank(List<B> movable) {
			int[] teacherDemand = new int[Math.max(1, this.pb.teacherCount())];
			for (int i = 0; i < this.n; i++) {
				B b = this.blocks[i];
				for (int t : b.teachers) {
					teacherDemand[t] += b.size;
				}
			}
			for (B b : movable) {
				int d = 0;
				for (int t : b.teachers) {
					int free = this.slots;
					for (int s = 0; s < this.slots; s++) {
						if (this.blocked[t * this.slots + s]) {
							free--;
						}
					}
					d = Math.max(d, (int) (1000L * teacherDemand[t] / Math.max(1, free)));
				}
				if (b.roomType >= 0) {
					d += 300;
				}
				if (b.size == 2) {
					d += 200;
				}
				int limit = this.unitMax[b.unit];
				d += (limit <= 1) ? 150 : (limit == 2) ? 50 : 0;
				b.difficulty = d;
			}
			movable.sort(Comparator.comparingInt((B b) -> -b.difficulty).thenComparingInt((b) -> b.id));
		}

		// ---- state changes ----

		long localCost(B b, int day) {
			long c = (long) W_CLASS_GAP * gaps(this.classOcc, b.cls * this.slots + day * this.periods);
			for (int t : b.teachers) {
				c += teacherDayCost(t, day);
			}
			long blocksToday = this.unitBlocks[b.unit * this.days + day];
			c += (long) W_SPREAD * blocksToday * blocksToday;
			return c;
		}

		int gaps(int[] occ, int base) {
			int first = -1;
			int last = -1;
			int count = 0;
			for (int p = 0; p < this.periods; p++) {
				if (occ[base + p] >= 0) {
					if (first < 0) {
						first = p;
					}
					last = p;
					count++;
				}
			}
			return (count == 0) ? 0 : (last - first + 1 - count);
		}

		long teacherDayCost(int t, int day) {
			int base = t * this.slots + day * this.periods;
			int load = 0;
			for (int p = 0; p < this.periods; p++) {
				if (this.teacherOcc[base + p] >= 0) {
					load++;
				}
			}
			return (long) W_TEACHER_GAP * gaps(this.teacherOcc, base) + (long) W_BALANCE * load * load;
		}

		void apply(B b, int day, int per, int room) {
			long before = localCost(b, day);
			b.day = day;
			b.per = per;
			b.room = room;
			int slot = day * this.periods + per;
			for (int i = 0; i < b.size; i++) {
				this.classOcc[b.cls * this.slots + slot + i] = b.id;
				for (int t : b.teachers) {
					this.teacherOcc[t * this.slots + slot + i] = b.id;
				}
				if (room >= 0) {
					this.roomOcc[room * this.slots + slot + i] = b.id;
				}
			}
			this.unitLessons[b.unit * this.days + day] += b.size;
			this.unitBlocks[b.unit * this.days + day] += 1;
			this.cost += localCost(b, day) - before;
		}

		void remove(B b) {
			int day = b.day;
			long before = localCost(b, day);
			int slot = day * this.periods + b.per;
			for (int i = 0; i < b.size; i++) {
				this.classOcc[b.cls * this.slots + slot + i] = -1;
				for (int t : b.teachers) {
					this.teacherOcc[t * this.slots + slot + i] = -1;
				}
				if (b.room >= 0) {
					this.roomOcc[b.room * this.slots + slot + i] = -1;
				}
			}
			this.unitLessons[b.unit * this.days + day] -= b.size;
			this.unitBlocks[b.unit * this.days + day] -= 1;
			b.day = -1;
			b.per = -1;
			b.room = -1;
			this.cost += localCost(b, day) - before;
		}

		// ---- feasibility ----

		/** The room to use (-1: none needed) when b fits the slot without any conflict, else INFEASIBLE. */
		int canPlace(B b, int day, int per) {
			if (per + b.size > this.periods || (b.size == 2 && !this.pb.doubleOk()[per])) {
				return INFEASIBLE;
			}
			if (this.unitLessons[b.unit * this.days + day] + b.size > this.unitMax[b.unit]) {
				return INFEASIBLE;
			}
			int slot = day * this.periods + per;
			for (int i = 0; i < b.size; i++) {
				if (this.classOcc[b.cls * this.slots + slot + i] >= 0) {
					return INFEASIBLE;
				}
				for (int t : b.teachers) {
					int at = t * this.slots + slot + i;
					if (this.blocked[at] || this.teacherOcc[at] >= 0) {
						return INFEASIBLE;
					}
				}
			}
			if (b.roomType < 0) {
				return -1;
			}
			for (int r : this.eligible[b.cls][b.roomType]) {
				boolean free = true;
				for (int i = 0; i < b.size && free; i++) {
					free = this.roomOcc[r * this.slots + slot + i] < 0;
				}
				if (free) {
					return r;
				}
			}
			return INFEASIBLE;
		}

		/**
		 * The movable blocks b would have to displace at the slot (left in conflictBuffer, the room in roomOut[0]); -1 when the slot
		 * is impossible whatever is displaced (a fixed lesson, an unavailable teacher, no room, the daily limit).
		 */
		int conflicts(B b, int day, int per, int[] roomOut) {
			this.conflictBuffer.clear();
			roomOut[0] = -1;
			if (per + b.size > this.periods || (b.size == 2 && !this.pb.doubleOk()[per])) {
				return -1;
			}
			int slot = day * this.periods + per;
			for (int i = 0; i < b.size; i++) {
				int x = this.classOcc[b.cls * this.slots + slot + i];
				if (x >= 0 && !addConflict(x)) {
					return -1;
				}
				for (int t : b.teachers) {
					int at = t * this.slots + slot + i;
					if (this.blocked[at]) {
						return -1;
					}
					if (this.teacherOcc[at] >= 0 && !addConflict(this.teacherOcc[at])) {
						return -1;
					}
				}
			}
			int lessons = this.unitLessons[b.unit * this.days + day];
			for (B e : this.conflictBuffer) {
				if (e.unit == b.unit && e.day == day) {
					lessons -= e.size;
				}
			}
			int excess = lessons + b.size - this.unitMax[b.unit];
			if (excess > 0) {
				for (int i = 0; i < this.n && excess > 0; i++) {
					B o = this.blocks[i];
					if (o.unit == b.unit && o.day == day && !o.fixed && o != b && !this.conflictBuffer.contains(o)) {
						this.conflictBuffer.add(o);
						excess -= o.size;
					}
				}
				if (excess > 0) {
					return -1;
				}
			}
			if (b.roomType >= 0) {
				int bestRoom = -1;
				int bestCount = Integer.MAX_VALUE;
				for (int r : this.eligible[b.cls][b.roomType]) {
					int count = 0;
					boolean usable = true;
					for (int i = 0; i < b.size && usable; i++) {
						int x = this.roomOcc[r * this.slots + slot + i];
						if (x >= 0) {
							B o = this.blocks[x];
							if (o.fixed) {
								usable = false;
							}
							else if (!this.conflictBuffer.contains(o)) {
								count++;
							}
						}
					}
					if (usable && count < bestCount) {
						bestCount = count;
						bestRoom = r;
					}
				}
				if (bestRoom < 0) {
					return -1;
				}
				for (int i = 0; i < b.size; i++) {
					int x = this.roomOcc[bestRoom * this.slots + slot + i];
					if (x >= 0 && !this.conflictBuffer.contains(this.blocks[x])) {
						this.conflictBuffer.add(this.blocks[x]);
					}
				}
				roomOut[0] = bestRoom;
			}
			return this.conflictBuffer.size();
		}

		boolean addConflict(int blockId) {
			B o = this.blocks[blockId];
			if (o.fixed) {
				return false;
			}
			if (!this.conflictBuffer.contains(o)) {
				this.conflictBuffer.add(o);
			}
			return true;
		}

		// ---- construction and repair ----

		void repair(List<B> movable, long softDeadline) {
			// the first pass places what fits, hardest first, without displacing anything; the rest wait in turn (first in, first out, so
			// that blocks that can never be placed do not starve the others)
			ArrayDeque<B> queue = new ArrayDeque<>();
			for (B b : movable) {
				if (!b.placed() && !placeFree(b, 0)) {
					queue.add(b);
				}
			}
			long cap = (this.opt.maxRepairIterations() > 0) ? this.opt.maxRepairIterations() : 60L * movable.size() + 20_000;
			long stall = Math.max(3_000, 12L * movable.size());
			List<B> hopeless = new ArrayList<>();
			int bestUnplaced = queue.size();
			int[] bestDay = snapshot(movable, 0);
			int[] bestPer = snapshot(movable, 1);
			int[] bestRoom = snapshot(movable, 2);
			long first = this.repairIterations;
			long lastImprove = first;
			long iter = first;
			int total = Math.max(1, movable.size());
			int[] roomOut = new int[1];
			while (!queue.isEmpty() && !this.cancelled) {
				if (iter - first >= cap || iter - lastImprove > stall) {
					break;
				}
				if ((iter & 255) == 0) {
					if (passed(softDeadline)) {
						break;
					}
					report("construct", (int) (50L * (total - queue.size()) / total));
				}
				iter++;
				B b = queue.poll();
				if (placeFree(b, iter)) {
					int unplaced = queue.size() + hopeless.size();
					if (unplaced < bestUnplaced) {
						bestUnplaced = unplaced;
						lastImprove = iter;
						bestDay = snapshot(movable, 0);
						bestPer = snapshot(movable, 1);
						bestRoom = snapshot(movable, 2);
					}
					continue;
				}
				// no free slot: displace the fewest blocks
				int pickDay = -1;
				int pickPer = -1;
				int pickRoom = -1;
				int pickCount = Integer.MAX_VALUE;
				int ties = 0;
				for (int pass = 0; pass < 2 && pickDay < 0; pass++) {
					for (int d = 0; d < this.days; d++) {
						for (int p = 0; p < this.periods; p++) {
							if (pass == 0 && this.tabu[b.id * this.slots + d * this.periods + p] > iter) {
								continue;
							}
							int c = conflicts(b, d, p, roomOut);
							if (c < 0) {
								continue;
							}
							if (c < pickCount) {
								pickCount = c;
								pickDay = d;
								pickPer = p;
								pickRoom = roomOut[0];
								ties = 1;
							}
							else if (c == pickCount && this.rnd.nextInt(++ties) == 0) {
								pickDay = d;
								pickPer = p;
								pickRoom = roomOut[0];
							}
						}
					}
				}
				if (pickDay < 0) {
					hopeless.add(b);
					continue;
				}
				conflicts(b, pickDay, pickPer, roomOut);
				for (B v : new ArrayList<>(this.conflictBuffer)) {
					int old = v.day * this.periods + v.per;
					remove(v);
					this.tabu[v.id * this.slots + old] = iter + 8 + this.rnd.nextInt(12);
					queue.add(v);
				}
				apply(b, pickDay, pickPer, pickRoom);
			}
			this.repairIterations = iter;
			int unplacedNow = 0;
			for (B b : movable) {
				if (!b.placed()) {
					unplacedNow++;
				}
			}
			if (bestDay != null && unplacedNow > bestUnplaced) {
				restore(movable, bestDay, bestPer, bestRoom);
			}
		}

		/** Places b in the free slot of least penalty (random among equals, tabu slots last); false when there is none. */
		boolean placeFree(B b, long iter) {
			int pickDay = -1;
			int pickPer = -1;
			int pickRoom = -1;
			long pickDelta = Long.MAX_VALUE;
			int ties = 0;
			for (int pass = 0; pass < 2 && pickDay < 0; pass++) {
				for (int d = 0; d < this.days; d++) {
					for (int p = 0; p < this.periods; p++) {
						if (pass == 0 && this.tabu[b.id * this.slots + d * this.periods + p] > iter) {
							continue;
						}
						int room = canPlace(b, d, p);
						if (room == INFEASIBLE) {
							continue;
						}
						long before = this.cost;
						apply(b, d, p, room);
						long delta = this.cost - before;
						remove(b);
						if (delta < pickDelta) {
							pickDelta = delta;
							pickDay = d;
							pickPer = p;
							pickRoom = room;
							ties = 1;
						}
						else if (delta == pickDelta && this.rnd.nextInt(++ties) == 0) {
							pickDay = d;
							pickPer = p;
							pickRoom = room;
						}
					}
				}
			}
			if (pickDay < 0) {
				return false;
			}
			apply(b, pickDay, pickPer, pickRoom);
			return true;
		}

		int[] snapshot(List<B> movable, int what) {
			int[] out = new int[this.blocks.length];
			Arrays.fill(out, -1);
			for (B b : movable) {
				out[b.id] = (what == 0) ? b.day : (what == 1) ? b.per : b.room;
			}
			return out;
		}

		void restore(List<B> movable, int[] day, int[] per, int[] room) {
			for (B b : movable) {
				if (b.placed()) {
					remove(b);
				}
			}
			for (B b : movable) {
				if (day[b.id] >= 0) {
					apply(b, day[b.id], per[b.id], room[b.id]);
				}
			}
		}

		// ---- improvement ----

		void improve(List<B> movable) {
			List<B> placed = new ArrayList<>();
			for (B b : movable) {
				if (b.placed()) {
					placed.add(b);
				}
			}
			if (placed.size() < 2) {
				return;
			}
			long cap = (this.opt.maxImproveIterations() > 0) ? this.opt.maxImproveIterations()
					: Math.min(3_000_000L, 1_500L * placed.size());
			long timeStart = this.opt.nanoClock().getAsLong();
			long remaining = Math.max(1, this.deadline - timeStart);
			double hot = 6.0;
			double cold = 0.15;
			long bestCost = this.cost;
			int[] bestDay = snapshot(placed, 0);
			int[] bestPer = snapshot(placed, 1);
			int[] bestRoom = snapshot(placed, 2);
			Map<Integer, List<B>> byClass = new LinkedHashMap<>();
			for (B b : placed) {
				byClass.computeIfAbsent(b.cls, (k) -> new ArrayList<>()).add(b);
			}
			long iter = 0;
			double temp = hot;
			while (iter < cap && !this.cancelled) {
				if ((iter & 255) == 0) {
					long now = this.opt.nanoClock().getAsLong();
					if (now >= this.deadline) {
						this.timeUp = true;
						break;
					}
					double progress = Math.min(1.0, Math.max((double) iter / cap, (double) (now - timeStart) / remaining));
					temp = hot * Math.pow(cold / hot, progress);
					if ((iter & 16383) == 0) {
						report("improve", 50 + (int) (49 * progress));
					}
				}
				iter++;
				B b = placed.get(this.rnd.nextInt(placed.size()));
				long before = this.cost;
				boolean moved = (this.rnd.nextInt(3) == 0) ? trySwap(b, byClass.get(b.cls), before, temp)
						: tryRelocate(b, before, temp);
				if (moved && this.cost < bestCost) {
					bestCost = this.cost;
					for (B x : placed) {
						bestDay[x.id] = x.day;
						bestPer[x.id] = x.per;
						bestRoom[x.id] = x.room;
					}
				}
			}
			this.improveIterations = iter;
			if (this.cost > bestCost) {
				restore(placed, bestDay, bestPer, bestRoom);
			}
		}

		boolean accept(long delta, double temp) {
			return delta <= 0 || this.rnd.nextDouble() < Math.exp(-delta / temp);
		}

		boolean tryRelocate(B b, long before, double temp) {
			int oldDay = b.day;
			int oldPer = b.per;
			int oldRoom = b.room;
			int d = this.rnd.nextInt(this.days);
			int p = this.rnd.nextInt(this.periods);
			if (d == oldDay && p == oldPer) {
				return false;
			}
			remove(b);
			int room = canPlace(b, d, p);
			if (room == INFEASIBLE) {
				apply(b, oldDay, oldPer, oldRoom);
				return false;
			}
			apply(b, d, p, room);
			if (accept(this.cost - before, temp)) {
				return true;
			}
			remove(b);
			apply(b, oldDay, oldPer, oldRoom);
			return false;
		}

		boolean trySwap(B a, List<B> sameClass, long before, double temp) {
			if (sameClass == null || sameClass.size() < 2) {
				return false;
			}
			B c = sameClass.get(this.rnd.nextInt(sameClass.size()));
			if (c == a || c.size != a.size || (c.day == a.day && c.per == a.per)) {
				return false;
			}
			int aDay = a.day;
			int aPer = a.per;
			int aRoom = a.room;
			int cDay = c.day;
			int cPer = c.per;
			int cRoom = c.room;
			remove(a);
			remove(c);
			int roomA = canPlace(a, cDay, cPer);
			if (roomA != INFEASIBLE) {
				apply(a, cDay, cPer, roomA);
				int roomC = canPlace(c, aDay, aPer);
				if (roomC != INFEASIBLE) {
					apply(c, aDay, aPer, roomC);
					if (accept(this.cost - before, temp)) {
						return true;
					}
					remove(c);
				}
				remove(a);
			}
			apply(a, aDay, aPer, aRoom);
			apply(c, cDay, cPer, cRoom);
			return false;
		}

		// ---- result ----

		/** The penalty of the current state: every part is the excess over the best possible value, so 0 is a perfect timetable. */
		Penalty penalty() {
			long classGaps = 0;
			long teacherGaps = 0;
			long balance = 0;
			long spread = 0;
			for (int c = 0; c < this.pb.classCount(); c++) {
				for (int d = 0; d < this.days; d++) {
					classGaps += (long) W_CLASS_GAP * gaps(this.classOcc, c * this.slots + d * this.periods);
				}
			}
			for (int t = 0; t < this.pb.teacherCount(); t++) {
				int total = 0;
				long sumSquares = 0;
				for (int d = 0; d < this.days; d++) {
					int base = t * this.slots + d * this.periods;
					int load = 0;
					for (int p = 0; p < this.periods; p++) {
						if (this.teacherOcc[base + p] >= 0) {
							load++;
						}
					}
					teacherGaps += (long) W_TEACHER_GAP * gaps(this.teacherOcc, base);
					total += load;
					sumSquares += (long) load * load;
				}
				balance += (long) W_BALANCE * (sumSquares - evenSquares(total));
			}
			for (int u = 0; u < this.pb.units().size(); u++) {
				int total = 0;
				long sumSquares = 0;
				for (int d = 0; d < this.days; d++) {
					int count = this.unitBlocks[u * this.days + d];
					total += count;
					sumSquares += (long) count * count;
				}
				spread += (long) W_SPREAD * (sumSquares - evenSquares(total));
			}
			return new Penalty(classGaps + teacherGaps + spread + balance, classGaps, teacherGaps, spread, balance);
		}

		/** The smallest sum of squares of {@code total} things spread over the days. */
		long evenSquares(int total) {
			long q = total / this.days;
			long r = total % this.days;
			return r * (q + 1) * (q + 1) + (this.days - r) * q * q;
		}

		Result result(List<B> movable, Penalty initial, Diagnosis diagnosis) {
			List<Placement> placements = new ArrayList<>();
			int placedLessons = 0;
			Map<Long, Integer> lessonsByGroup = new LinkedHashMap<>();
			Map<Long, B> sample = new LinkedHashMap<>();
			int unplacedLessons = 0;
			for (B b : movable) {
				if (b.placed()) {
					placements.add(new Placement(b.unit, (b.teachers.length == 0) ? -1 : b.teachers[0], b.size, b.day, b.per, b.room));
					placedLessons += b.size;
				}
				else {
					long key = (long) b.unit * 100_000L + ((b.teachers.length == 0) ? 99_999 : b.teachers[0]);
					lessonsByGroup.merge(key, b.size, Integer::sum);
					sample.putIfAbsent(key, b);
					unplacedLessons += b.size;
				}
			}
			placements.sort(Comparator.comparingInt(Placement::day).thenComparingInt(Placement::period).thenComparingInt(Placement::unit));
			List<Unplaced> unplaced = new ArrayList<>();
			for (Map.Entry<Long, Integer> e : lessonsByGroup.entrySet()) {
				unplaced.add(diagnosis.explain(sample.get(e.getKey()), e.getValue()));
			}
			unplaced.sort(Comparator.comparingInt(Unplaced::unit).thenComparingInt(Unplaced::teacher));
			long elapsed = (this.opt.nanoClock().getAsLong() - this.start) / 1_000_000L;
			return new Result(placements, unplaced, initial, penalty(), placedLessons, unplacedLessons, this.splitDoubles,
					this.repairIterations, this.improveIterations, elapsed, this.timeUp, this.cancelled);
		}

	}

	// --- why a lesson is unplaced -----------------------------------------------------------------------

	private static final class Diagnosis {

		final Search s;

		final int[] classDemand;

		final int[] teacherDemand;

		final int[] teacherFree;

		final int[] unitDemand;

		final int[] roomTypeDemand;

		final int[] roomTypeCount;

		Diagnosis(Search s) {
			this.s = s;
			Problem pb = s.pb;
			this.classDemand = new int[Math.max(1, pb.classCount())];
			this.teacherDemand = new int[Math.max(1, pb.teacherCount())];
			this.teacherFree = new int[Math.max(1, pb.teacherCount())];
			this.unitDemand = new int[pb.units().size()];
			this.roomTypeDemand = new int[10];
			this.roomTypeCount = new int[10];
			for (int r : pb.roomType()) {
				this.roomTypeCount[r]++;
			}
			for (int i = 0; i < s.n; i++) {
				B b = s.blocks[i];
				this.classDemand[b.cls] += b.size;
				this.unitDemand[b.unit] += b.size;
				for (int t : b.teachers) {
					this.teacherDemand[t] += b.size;
				}
				if (b.roomType >= 0) {
					this.roomTypeDemand[b.roomType] += b.size;
				}
			}
			for (int t = 0; t < pb.teacherCount(); t++) {
				int free = s.slots;
				for (int k = 0; k < s.slots; k++) {
					if (s.blocked[t * s.slots + k]) {
						free--;
					}
				}
				this.teacherFree[t] = free;
			}
		}

		Unplaced explain(B b, int lessons) {
			int teacher = (b.teachers.length == 0) ? -1 : b.teachers[0];
			if (this.classDemand[b.cls] > this.s.slots) {
				return new Unplaced(b.unit, teacher, lessons, Reason.CLASS_OVERLOADED, this.classDemand[b.cls], this.s.slots);
			}
			if (teacher >= 0 && this.teacherDemand[teacher] > this.teacherFree[teacher]) {
				return new Unplaced(b.unit, teacher, lessons, Reason.TEACHER_OVERLOADED, this.teacherDemand[teacher], this.teacherFree[teacher]);
			}
			if (b.roomType >= 0) {
				if (this.s.eligible[b.cls][b.roomType].length == 0) {
					return new Unplaced(b.unit, teacher, lessons, Reason.NO_ROOM, this.roomTypeDemand[b.roomType], 0);
				}
				if (this.roomTypeDemand[b.roomType] > this.roomTypeCount[b.roomType] * this.s.slots) {
					return new Unplaced(b.unit, teacher, lessons, Reason.NO_ROOM, this.roomTypeDemand[b.roomType],
							this.roomTypeCount[b.roomType] * this.s.slots);
				}
			}
			int perWeek = this.s.unitMax[b.unit] * this.s.days;
			if (this.unitDemand[b.unit] > perWeek) {
				return new Unplaced(b.unit, teacher, lessons, Reason.MAX_PER_DAY, this.unitDemand[b.unit], perWeek);
			}
			// the final state: where could b go?
			int classFree = 0;
			int teacherFreeNow = 0;
			int both = 0;
			int withDay = 0;
			int withRoom = 0;
			for (int d = 0; d < this.s.days; d++) {
				for (int p = 0; p + b.size <= this.s.periods; p++) {
					int slot = d * this.s.periods + p;
					boolean classOk = true;
					boolean teacherOk = true;
					for (int i = 0; i < b.size; i++) {
						classOk &= this.s.classOcc[b.cls * this.s.slots + slot + i] < 0;
						for (int t : b.teachers) {
							int at = t * this.s.slots + slot + i;
							teacherOk &= !this.s.blocked[at] && this.s.teacherOcc[at] < 0;
						}
					}
					classFree += classOk ? 1 : 0;
					teacherFreeNow += teacherOk ? 1 : 0;
					if (classOk && teacherOk) {
						both++;
						if (this.s.unitLessons[b.unit * this.s.days + d] + b.size <= this.s.unitMax[b.unit]) {
							withDay++;
							if (b.roomType < 0 || roomFree(b, slot)) {
								withRoom++;
							}
						}
					}
				}
			}
			if (both == 0) {
				return new Unplaced(b.unit, teacher, lessons, Reason.NO_COMMON_SLOT, classFree, teacherFreeNow);
			}
			if (withDay == 0) {
				return new Unplaced(b.unit, teacher, lessons, Reason.MAX_PER_DAY, this.unitDemand[b.unit], perWeek);
			}
			if (withRoom == 0) {
				return new Unplaced(b.unit, teacher, lessons, Reason.ROOM_BUSY, withDay, 0);
			}
			return new Unplaced(b.unit, teacher, lessons, Reason.NOT_FOUND, both, 0);
		}

		boolean roomFree(B b, int slot) {
			for (int r : this.s.eligible[b.cls][b.roomType]) {
				boolean free = true;
				for (int i = 0; i < b.size && free; i++) {
					free = this.s.roomOcc[r * this.s.slots + slot + i] < 0;
				}
				if (free) {
					return true;
				}
			}
			return false;
		}

	}

}
