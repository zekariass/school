package com.nemaz.school.timetable;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.timetable.application.GenerationMaintenance;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The timetable generator (M38): the job lifecycle, what it writes and what it leaves alone, the reasons for lessons it cannot place,
 * locked lessons, teacher availability, one run per school, and the switches. The algorithm itself is in {@code TimetableSolverTest}.
 */
@IntegrationTest
class TimetableGeneratorTest extends TimetableTestSupport {

	@Autowired
	private GenerationMaintenance maintenance;

	private Tt school(String label) throws Exception {
		Tt t = tt(label);
		setting(t.schoolId(), "timetable.generator.enabled", true);
		return t;
	}

	private void require(Tt t, UUID classId, UUID subjectId, UUID teacher, int perWeek, int maxPerDay, String roomType) throws Exception {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("classId", classId);
		body.put("subjectId", subjectId);
		if (teacher != null) {
			body.put("teacherId", teacher);
		}
		body.put("periodsPerWeek", perWeek);
		body.put("maxPerDay", maxPerDay);
		if (roomType != null) {
			body.put("roomType", roomType);
		}
		call(HttpMethod.PUT, t.base() + "/requirements", t.admin(), body, 200);
	}

	/** 1A and 1B each have maths 3 (teacher 1), english 2 (teacher 2) and science 2 (teacher 3) a week. */
	private void standardRequirements(Tt t) throws Exception {
		for (UUID c : List.of(t.class1A(), t.class1B())) {
			require(t, c, t.maths(), t.t1(), 3, 2, null);
			require(t, c, t.english(), t.t2(), 2, 1, null);
			require(t, c, t.science(), t.t3(), 2, 1, null);
		}
	}

	private JsonNode generate(Tt t, UUID version, Map<String, Object> body) throws Exception {
		return call(HttpMethod.POST, t.base() + "/versions/" + version + "/generate", t.admin(), body, 202);
	}

	private JsonNode finished(Tt t, UUID job) {
		return await("generation " + job).atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofMillis(100)).until(() -> {
			JsonNode j = get(t.base() + "/generation-jobs/" + job, t.admin());
			return Set.of("COMPLETED", "FAILED", "CANCELLED").contains(j.get("status").asString()) ? j : null;
		}, (j) -> j != null);
	}

	private JsonNode generated(Tt t, UUID version, Map<String, Object> body) throws Exception {
		JsonNode job = finished(t, id(generate(t, version, body)));
		assertThat(job.get("status").asString()).as(job.toString()).isEqualTo("COMPLETED");
		return job;
	}

	private List<JsonNode> entries(Tt t, UUID version) throws Exception {
		List<JsonNode> out = new ArrayList<>();
		get(t.base() + "/versions/" + version + "/entries", t.admin()).forEach(out::add);
		return out;
	}

	private Set<String> slots(List<JsonNode> entries) {
		return entries.stream()
			.map((e) -> e.get("classId").asString() + "|" + e.get("subjectId").asString() + "|" + e.get("weekday").asInt() + "|"
					+ e.get("periodId").asString() + "|" + e.path("roomId").asString("") + "|" + e.get("teachers").findValuesAsString("teacherId"))
			.collect(Collectors.toSet());
	}

	// --- the switches ----------------------------------------------------------------------------------

	@Test
	void theGeneratorShipsOffAndIsOfferedOnlyWhenTheSettingIsOn() throws Exception {
		Tt t = tt("gen-off");
		standardRequirements(t);
		UUID version = draft(t, "Term 1");
		assertThat(get(t.base() + "/capabilities", t.admin()).get("generatorEnabled").asBoolean()).isFalse();
		assertThat(failure(HttpMethod.POST, t.base() + "/versions/" + version + "/generate", t.admin(), Map.of(), 403))
			.isEqualTo("timetable.generator_disabled");
		assertThat(entries(t, version)).isEmpty();
		setting(t.schoolId(), "timetable.generator.enabled", true);
		assertThat(get(t.base() + "/capabilities", t.admin()).get("generatorEnabled").asBoolean()).isTrue();
		// somebody who cannot build never sees it as offered
		assertThat(get(t.base() + "/capabilities", t.teacher1()).get("generatorEnabled").asBoolean()).isFalse();
		// without the timetable itself the generator is not reachable either
		Tt other = tt("gen-no-timetable");
		setting(other.schoolId(), "timetable.generator.enabled", true);
		this.configuration.setFeatureOverride("timetable", SettingScope.school(other.schoolId()), false, null, this.personas.platformAdmin().userId());
		assertThat(statusOf(HttpMethod.POST, other.base() + "/versions/" + UUID.randomUUID() + "/generate", other.admin(), Map.of())).isEqualTo(403);
	}

	// --- filling a draft ---------------------------------------------------------------------------------

	@Test
	void aDraftIsFilledFromTheRequirementsWithoutClashesAndCanBePublished() throws Exception {
		Tt t = school("gen-fill");
		standardRequirements(t);
		UUID version = draft(t, "Generated");
		JsonNode job = generated(t, version, Map.of("timeLimitSeconds", 10));
		JsonNode summary = job.get("summary");
		assertThat(summary.get("requiredLessons").asInt()).isEqualTo(14);
		assertThat(summary.get("placedLessons").asInt()).isEqualTo(14);
		assertThat(summary.get("unplacedLessons").asInt()).isZero();
		assertThat(summary.get("unplaced")).isEmpty();
		assertThat(summary.get("penalty").get("total").asLong()).isGreaterThanOrEqualTo(0);
		assertThat(job.get("progress").asInt()).isEqualTo(100);
		assertThat(job.get("existing").asString()).isEqualTo("KEEP_LOCKED");
		List<JsonNode> lessons = entries(t, version);
		assertThat(lessons).hasSize(14);
		// the coverage view agrees: every requirement is met, no limit is broken
		for (JsonNode cls : get(t.base() + "/versions/" + version + "/coverage", t.admin())) {
			assertThat(cls.get("complete").asBoolean()).as(cls.toString()).isTrue();
			for (JsonNode row : cls.get("subjects")) {
				assertThat(row.get("status").asString()).isEqualTo("COMPLETE");
				assertThat(row.get("overMaxPerDay").asBoolean()).isFalse();
			}
		}
		// every lesson has its requirement's teacher, and the version publishes like a hand-made one
		assertThat(lessons).allMatch((e) -> e.get("teachers").size() == 1 && !e.get("locked").asBoolean());
		clockAt(MONDAY);
		publish(t, version, "2027-01-11");
		// the run is in the history, with an audit entry that carries ids and counts only
		assertThat(get(t.base() + "/versions/" + version + "/generation-jobs", t.admin())).hasSize(1);
		String audit = this.jdbc.queryForObject("select metadata::text from audit_logs where action = 'timetable.generation.complete' and school_id = ?",
				String.class, t.schoolId());
		assertThat(audit).contains("versionId").doesNotContain("Maths");
	}

	@Test
	void theSameSeedGivesTheSameTimetable() throws Exception {
		Tt t = school("gen-seed");
		standardRequirements(t);
		UUID version = draft(t, "Seeded");
		Map<String, Object> body = Map.of("existing", "KEEP_NONE", "seed", 4242, "timeLimitSeconds", 30);
		generated(t, version, body);
		Set<String> first = slots(entries(t, version));
		generated(t, version, body);
		assertThat(slots(entries(t, version))).isEqualTo(first);
		assertThat(first).hasSize(14);
	}

	@Test
	void roomsOfTheRequiredTypeAreAssignedAndNeverUsedTwice() throws Exception {
		Tt t = school("gen-rooms");
		UUID lab = UUID.fromString(call(HttpMethod.POST, t.base() + "/rooms", t.admin(), Map.of("name", "Lab", "roomType", "LAB", "capacity", 30), 201)
			.get("id").asString());
		for (UUID c : List.of(t.class1A(), t.class1B())) {
			require(t, c, t.science(), t.t3(), 2, 1, "LAB");
			require(t, c, t.maths(), t.t1(), 2, 1, null);
		}
		UUID version = draft(t, "Labs");
		generated(t, version, Map.of());
		List<JsonNode> lessons = entries(t, version);
		List<JsonNode> science = lessons.stream().filter((e) -> e.get("subjectId").asString().equals(t.science().toString())).toList();
		assertThat(science).hasSize(4).allMatch((e) -> lab.toString().equals(e.path("roomId").asString("")));
		assertThat(science.stream().map((e) -> e.get("weekday").asInt() + "|" + e.get("periodId").asString()).distinct()).hasSize(4);
		lessons.stream().filter((e) -> !e.get("subjectId").asString().equals(t.science().toString())).forEach((e) -> assertThat(e.path("roomId").isMissingNode()
				|| e.get("roomId").isNull()).isTrue());
	}

	// --- why a lesson is not placed -----------------------------------------------------------------------

	@Test
	void unplacedLessonsComeWithTheirReasonAndNames() throws Exception {
		Tt t = school("gen-reasons");
		// teacher 1 can only teach in the last period of each weekday: 5 periods, but both classes want 3 maths lessons from them
		List<Map<String, Object>> unavailable = new ArrayList<>();
		for (int day = 1; day <= 5; day++) {
			for (int period = 1; period <= 3; period++) {
				unavailable.add(Map.of("weekday", day, "periodNo", period));
			}
		}
		JsonNode saved = call(HttpMethod.PUT, t.base() + "/teacher-availability/" + t.t1(), t.admin(), Map.of("unavailable", unavailable), 200);
		assertThat(saved.get("unavailable")).hasSize(15);
		assertThat(get(t.base() + "/teacher-availability", t.admin())).hasSize(1);
		standardRequirements(t);
		UUID version = draft(t, "Reasons");
		JsonNode summary = generated(t, version, Map.of("timeLimitSeconds", 10)).get("summary");
		assertThat(summary.get("placedLessons").asInt()).isEqualTo(13);
		assertThat(summary.get("unplacedLessons").asInt()).isEqualTo(1);
		JsonNode unplaced = summary.get("unplaced").get(0);
		assertThat(unplaced.get("reason").asString()).isEqualTo("TEACHER_OVERLOADED");
		assertThat(unplaced.get("a").asInt()).as("lessons the teacher has").isEqualTo(6);
		assertThat(unplaced.get("b").asInt()).as("periods the teacher is available").isEqualTo(5);
		assertThat(unplaced.get("subjectName").asString()).isEqualTo("Maths");
		assertThat(unplaced.get("className").asString()).isIn("1A", "1B");
		assertThat(unplaced.get("teacherId").asString()).isEqualTo(t.t1().toString());
		assertThat(unplaced.get("teacherName").asString()).isNotBlank();
		// the unavailable periods were respected
		Set<String> allowed = Set.of(t.p(4).toString());
		assertThat(entries(t, version).stream().filter((e) -> e.get("teachers").findValuesAsString("teacherId").contains(t.t1().toString())))
			.hasSize(5)
			.allMatch((e) -> allowed.contains(e.get("periodId").asString()));
		// a teacher's availability is replaced as a whole and can be cleared
		call(HttpMethod.PUT, t.base() + "/teacher-availability/" + t.t1(), t.admin(), Map.of("unavailable", List.of()), 200);
		assertThat(get(t.base() + "/teacher-availability", t.admin())).isEmpty();
		assertThat(failure(HttpMethod.PUT, t.base() + "/teacher-availability/" + t.outsider().userId(), t.admin(), Map.of("unavailable", List.of()), 400))
			.isEqualTo("timetable.teacher_invalid");
	}

	@Test
	void aRunWithoutRequirementsFailsWithACodeAndLeavesTheDraftAlone() throws Exception {
		Tt t = school("gen-empty");
		UUID version = draft(t, "Nothing to do");
		lesson(t, version, t.class1A(), t.maths(), 1, t.p(1), null, t.t1());
		JsonNode job = finished(t, id(generate(t, version, Map.of("existing", "KEEP_NONE"))));
		assertThat(job.get("status").asString()).isEqualTo("FAILED");
		assertThat(job.get("failureCode").asString()).isEqualTo("no_requirements");
		assertThat(entries(t, version)).hasSize(1);
	}

	// --- locked lessons -------------------------------------------------------------------------------------

	@Test
	void lockedLessonsStayAndTheRestIsGeneratedAgain() throws Exception {
		Tt t = school("gen-locked");
		standardRequirements(t);
		UUID version = draft(t, "Locks");
		UUID locked = lesson(t, version, t.class1A(), t.maths(), 3, t.p(2), t.room1(), t.t1());
		UUID loose = lesson(t, version, t.class1B(), t.english(), 2, t.p(3), null, t.t2());
		JsonNode lockedView = call(HttpMethod.PUT, t.base() + "/versions/" + version + "/entries/" + locked + "/locked", t.admin(), Map.of("locked", true), 200);
		assertThat(lockedView.get("locked").asBoolean()).isTrue();
		JsonNode summary = generated(t, version, Map.of("timeLimitSeconds", 10)).get("summary");
		assertThat(summary.get("keptLessons").asInt()).isEqualTo(1);
		assertThat(summary.get("placedLessons").asInt()).isEqualTo(13);
		List<JsonNode> lessons = entries(t, version);
		assertThat(lessons).hasSize(14);
		JsonNode kept = get(t.base() + "/versions/" + version + "/entries/" + locked, t.admin());
		assertThat(kept.get("weekday").asInt()).isEqualTo(3);
		assertThat(kept.get("periodId").asString()).isEqualTo(t.p(2).toString());
		assertThat(kept.get("roomId").asString()).isEqualTo(t.room1().toString());
		assertThat(kept.get("locked").asBoolean()).isTrue();
		assertThat(statusOf(HttpMethod.GET, t.base() + "/versions/" + version + "/entries/" + loose, t.admin(), null)).as("the loose lesson was regenerated").isEqualTo(404);
		assertThat(lessons.stream().filter((e) -> e.get("locked").asBoolean())).hasSize(1);
		// KEEP_ALL adds only what is missing: nothing, the draft is complete
		Set<String> before = slots(entries(t, version));
		JsonNode again = generated(t, version, Map.of("existing", "KEEP_ALL")).get("summary");
		assertThat(again.get("placedLessons").asInt()).isZero();
		assertThat(again.get("keptLessons").asInt()).isEqualTo(14);
		assertThat(slots(entries(t, version))).isEqualTo(before);
		// KEEP_NONE starts from nothing, the locked lesson included
		call(HttpMethod.PUT, t.base() + "/versions/" + version + "/entries/" + locked + "/locked", t.admin(), Map.of("locked", false), 200);
		JsonNode fresh = generated(t, version, Map.of("existing", "KEEP_NONE")).get("summary");
		assertThat(fresh.get("keptLessons").asInt()).isZero();
		assertThat(fresh.get("placedLessons").asInt()).isEqualTo(14);
		assertThat(entries(t, version)).hasSize(14);
		// a copy of a version keeps the locks
		call(HttpMethod.PUT, t.base() + "/versions/" + version + "/entries/" + entries(t, version).getFirst().get("id").asString() + "/locked",
				t.admin(), Map.of("locked", true), 200);
		UUID copy = id(call(HttpMethod.POST, t.base() + "/versions/" + version + "/copy", t.admin(), Map.of(), 201));
		assertThat(entries(t, copy).stream().filter((e) -> e.get("locked").asBoolean())).hasSize(1);
	}

	@Test
	void aPublishedVersionIsNeverTouched() throws Exception {
		Tt t = school("gen-published");
		standardRequirements(t);
		clockAt(MONDAY);
		UUID version = published(t, "2027-01-11");
		Set<String> before = slots(entries(t, version));
		assertThat(failure(HttpMethod.POST, t.base() + "/versions/" + version + "/generate", t.admin(), Map.of("existing", "KEEP_NONE"), 409))
			.isEqualTo("timetable.version_not_draft");
		assertThat(failure(HttpMethod.PUT, t.base() + "/versions/" + version + "/entries/" + entries(t, version).getFirst().get("id").asString() + "/locked",
				t.admin(), Map.of("locked", true), 409)).isEqualTo("timetable.version_not_draft");
		assertThat(slots(entries(t, version))).isEqualTo(before);
		// a copy is the way: generate on the copy, the published version stays as it was
		UUID copy = id(call(HttpMethod.POST, t.base() + "/versions/" + version + "/copy", t.admin(), Map.of("name", "Next"), 201));
		generated(t, copy, Map.of("existing", "KEEP_NONE"));
		assertThat(entries(t, copy)).hasSize(14);
		assertThat(slots(entries(t, version))).isEqualTo(before);
	}

	// --- the job lifecycle -------------------------------------------------------------------------------------

	@Test
	void onlyOneRunPerSchoolAndRunsCanBeCancelled() throws Exception {
		Tt t = school("gen-one");
		standardRequirements(t);
		UUID version = draft(t, "One at a time");
		// a run that is still going (no worker in this test: the row stands for it)
		UUID running = UUID.randomUUID();
		this.jdbc.update("""
				insert into timetable_generation_jobs (id, school_id, timetable_version_id, status, options, requested_by, started_at, lease_until)
				values (?, ?, ?, 'RUNNING', '{"existing":"KEEP_LOCKED","timeLimitSeconds":5,"seed":1,"weekdays":[1,2,3,4,5]}', ?, now(), now() + interval '1 hour')""",
				running, t.schoolId(), version, t.admin().userId());
		assertThat(failure(HttpMethod.POST, t.base() + "/versions/" + version + "/generate", t.admin(), Map.of(), 409)).isEqualTo("timetable.generator_running");
		// another school is not affected
		Tt other = school("gen-one-other");
		standardRequirements(other);
		generated(other, draft(other, "Parallel"), Map.of());
		// the running run is asked to stop (its worker would see the request at its next report), then it is gone
		JsonNode asked = call(HttpMethod.POST, t.base() + "/generation-jobs/" + running + "/cancel", t.admin(), null, 200);
		assertThat(asked.get("status").asString()).isEqualTo("RUNNING");
		assertThat(asked.get("cancelRequested").asBoolean()).isTrue();
		this.jdbc.update("update timetable_generation_jobs set status = 'CANCELLED', finished_at = now() where id = ?", running);
		assertThat(failure(HttpMethod.POST, t.base() + "/generation-jobs/" + running + "/cancel", t.admin(), null, 409)).isEqualTo("timetable.generation_not_cancellable");
		// a queued run is cancelled at once and its work never starts
		UUID queued = UUID.randomUUID();
		this.jdbc.update("""
				insert into timetable_generation_jobs (id, school_id, timetable_version_id, status, options, requested_by)
				values (?, ?, ?, 'QUEUED', '{"existing":"KEEP_LOCKED","timeLimitSeconds":5,"seed":1,"weekdays":[1,2,3,4,5]}', ?)""", queued, t.schoolId(),
				version, t.admin().userId());
		assertThat(call(HttpMethod.POST, t.base() + "/generation-jobs/" + queued + "/cancel", t.admin(), null, 200).get("status").asString()).isEqualTo("CANCELLED");
		assertThat(entries(t, version)).isEmpty();
		// and then a new run is accepted
		generated(t, version, Map.of());
		assertThat(failure(HttpMethod.GET, t.base() + "/generation-jobs/" + UUID.randomUUID(), t.admin(), null, 404)).isEqualTo("timetable.generation_job_not_found");
	}

	@Test
	void aRunThatLostItsWorkerIsFailedAndAStuckQueuedRunIsQueuedAgain() throws Exception {
		Tt t = school("gen-sweep");
		standardRequirements(t);
		UUID version = draft(t, "Sweep");
		UUID lost = UUID.randomUUID();
		this.jdbc.update("""
				insert into timetable_generation_jobs (id, school_id, timetable_version_id, status, options, requested_by, started_at, lease_until)
				values (?, ?, ?, 'RUNNING', '{"existing":"KEEP_LOCKED","timeLimitSeconds":5,"seed":1,"weekdays":[1,2,3,4,5]}', ?, now(), now() - interval '5 minutes')""",
				lost, t.schoolId(), version, t.admin().userId());
		assertThat(this.maintenance.sweep()).isGreaterThanOrEqualTo(1);
		JsonNode job = get(t.base() + "/generation-jobs/" + lost, t.admin());
		assertThat(job.get("status").asString()).isEqualTo("FAILED");
		assertThat(job.get("failureCode").asString()).isEqualTo("interrupted");
		assertThat(entries(t, version)).as("the draft was never touched").isEmpty();
		// a queued job whose event never ran
		UUID stuck = UUID.randomUUID();
		this.jdbc.update("""
				insert into timetable_generation_jobs (id, school_id, timetable_version_id, status, options, requested_by, queued_at)
				values (?, ?, ?, 'QUEUED', '{"existing":"KEEP_LOCKED","timeLimitSeconds":5,"seed":1,"weekdays":[1,2,3,4,5]}', ?, now() - interval '10 minutes')""",
				stuck, t.schoolId(), version, t.admin().userId());
		assertThat(this.maintenance.sweep()).isGreaterThanOrEqualTo(1);
		JsonNode done = finished(t, stuck);
		assertThat(done.get("status").asString()).isEqualTo("COMPLETED");
		assertThat(entries(t, version)).hasSize(14);
	}

	@Test
	void aSchoolSizedRunWritesEveryLessonThroughTheDatabaseIndexes() throws Exception {
		Tt t = school("gen-big");
		// ten classes, eight lesson periods a day, twelve teachers who each teach one subject to every class: 320 lessons
		List<Map<String, Object>> periods = new ArrayList<>();
		for (int p = 1; p <= 8; p++) {
			periods.add(period(p, "LESSON", String.format("%02d:00", 7 + p), String.format("%02d:50", 7 + p)));
		}
		UUID schedule = id(call(HttpMethod.POST, t.base() + "/bell-schedules", t.admin(), Map.of("name", "Big", "periods", periods), 201));
		int[] perWeek = { 3, 3, 3, 3, 3, 3, 3, 3, 2, 2, 2, 2 };
		List<UUID> subjects = new ArrayList<>();
		List<UUID> teachers = new ArrayList<>();
		for (int s = 0; s < perWeek.length; s++) {
			UUID subject = com.nemaz.school.common.id.Ids.newId();
			this.jdbc.update("insert into subjects (id, school_id, name, code) values (?, ?, ?, ?)", subject, t.schoolId(), "Subject " + s, "S" + s);
			subjects.add(subject);
			teachers.add(this.personas.newTeacher(t.schoolId(), "big-t" + s));
		}
		for (int c = 0; c < 10; c++) {
			UUID cls = this.personas.newClass(t.schoolId(), "Big " + c);
			for (int s = 0; s < perWeek.length; s++) {
				this.jdbc.update("insert into class_subjects (class_id, subject_id, school_id) values (?, ?, ?)", cls, subjects.get(s), t.schoolId());
				require(t, cls, subjects.get(s), teachers.get(s), perWeek[s], 2, null);
			}
		}
		UUID version = id(call(HttpMethod.POST, t.base() + "/versions", t.admin(),
				Map.of("name", "Big", "academicYearId", t.year(), "bellScheduleId", schedule), 201));
		JsonNode job = generated(t, version, Map.of("timeLimitSeconds", 30));
		JsonNode summary = job.get("summary");
		assertThat(summary.get("requiredLessons").asInt()).isEqualTo(320);
		assertThat(summary.get("placedLessons").asInt()).isEqualTo(320);
		assertThat(summary.get("unplacedLessons").asInt()).isZero();
		assertThat(summary.get("elapsedMillis").asLong()).isLessThan(35_000);
		assertThat(entries(t, version)).hasSize(320);
		// the database agrees: no teacher, class or slot twice
		assertThat(this.jdbc.queryForObject("select count(*) from (select teacher_id, weekday, period_id from timetable_entry_teachers "
				+ "where timetable_version_id = ? group by 1, 2, 3 having count(*) > 1) x", Integer.class, version)).isZero();
	}

	@Test
	void theOptionsAreValidated() throws Exception {
		Tt t = school("gen-options");
		standardRequirements(t);
		UUID version = draft(t, "Options");
		String url = t.base() + "/versions/" + version + "/generate";
		assertThat(failure(HttpMethod.POST, url, t.admin(), Map.of("timeLimitSeconds", 599), 400)).isEqualTo("timetable.generator_options_invalid");
		assertThat(statusOf(HttpMethod.POST, url, t.admin(), Map.of("timeLimitSeconds", 0))).isEqualTo(400);
		assertThat(statusOf(HttpMethod.POST, url, t.admin(), Map.of("weekdays", List.of(8)))).isEqualTo(400);
		assertThat(statusOf(HttpMethod.POST, url, t.admin(), Map.of("existing", "EVERYTHING"))).isEqualTo(400);
		assertThat(statusOf(HttpMethod.POST, t.base() + "/versions/" + UUID.randomUUID() + "/generate", t.admin(), Map.of())).isEqualTo(404);
		// a six-day week is a request option
		JsonNode job = generated(t, version, Map.of("weekdays", List.of(1, 2, 3, 4, 5, 6)));
		assertThat(job.get("weekdays")).hasSize(6);
	}

	@Test
	void onlyTimetableManagersUseTheGenerator() throws Exception {
		Tt t = school("gen-access");
		standardRequirements(t);
		UUID version = draft(t, "Access");
		String generate = t.base() + "/versions/" + version + "/generate";
		assertThat(statusOf(HttpMethod.POST, generate, t.teacher1(), Map.of())).isEqualTo(403);
		assertThat(statusOf(HttpMethod.POST, generate, t.gA1(), Map.of())).isEqualTo(404);
		assertThat(statusOf(HttpMethod.POST, generate, t.otherAdmin(), Map.of())).isEqualTo(404);
		assertThat(statusOf(HttpMethod.PUT, t.base() + "/teacher-availability/" + t.t1(), t.teacher1(), Map.of("unavailable", List.of()))).isEqualTo(403);
		assertThat(statusOf(HttpMethod.GET, t.base() + "/teacher-availability", t.otherAdmin(), null)).isEqualTo(404);
		JsonNode job = generated(t, version, Map.of());
		String jobUrl = t.base() + "/generation-jobs/" + job.get("id").asString();
		assertThat(statusOf(HttpMethod.GET, jobUrl, t.teacher1(), null)).isEqualTo(403);
		assertThat(statusOf(HttpMethod.GET, jobUrl, t.otherAdmin(), null)).isEqualTo(404);
		// another school's administrator cannot read this school's job through their own school either
		subscribe(t.otherSchool());
		this.configuration.setFeatureOverride("timetable", SettingScope.school(t.otherSchool()), true, null, this.personas.platformAdmin().userId());
		assertThat(statusOf(HttpMethod.GET, "/api/v1/schools/" + t.otherSchool() + "/timetable/generation-jobs/" + job.get("id").asString(), t.otherAdmin(), null))
			.isEqualTo(404);
	}

}
