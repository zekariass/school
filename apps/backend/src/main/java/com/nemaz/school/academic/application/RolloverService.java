package com.nemaz.school.academic.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.academic.ClassCreated;
import com.nemaz.school.academic.ClassMembershipChanged;
import com.nemaz.school.academic.ClassMembershipChanged.Change;
import com.nemaz.school.academic.ClassMembershipChanged.MemberType;
import com.nemaz.school.academic.SchoolPeople;
import com.nemaz.school.academic.StudentGraduations;
import com.nemaz.school.academic.application.RolloverModels.ClassOverride;
import com.nemaz.school.academic.application.RolloverModels.JobStatus;
import com.nemaz.school.academic.application.RolloverModels.MoveKind;
import com.nemaz.school.academic.application.RolloverModels.PlanTotals;
import com.nemaz.school.academic.application.RolloverModels.PlannedClass;
import com.nemaz.school.academic.application.RolloverModels.PlannedMove;
import com.nemaz.school.academic.application.RolloverModels.RolloverJobView;
import com.nemaz.school.academic.application.RolloverModels.RolloverOptions;
import com.nemaz.school.academic.application.RolloverModels.RolloverPlan;
import com.nemaz.school.academic.application.RolloverModels.RolloverPreview;
import com.nemaz.school.academic.application.RolloverModels.RolloverResult;
import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.common.security.SchoolGate;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The year-end rollover (U-13): the classes and students of a school move from one academic year to the next, in two steps.
 * <ul>
 * <li><b>Preview</b> ({@code school.academic.manage}): a dry run that stores a job with the request and the fingerprint of the plan
 * and returns the plan (see {@link RolloverPlanner}). A new preview of the same two years cancels the older, uncommitted one.</li>
 * <li><b>Commit</b>: computes the plan again and, the first time, refuses ({@code rollover.plan_changed}) when it no longer has the
 * preview's fingerprint. Then each source class is one transaction: its new classes are found or created, its students' memberships
 * end (PROMOTED, HELD_BACK or GRADUATED; nothing is deleted) and start in the new class, graduates also end their school
 * enrollment, and a step row is written. A re-run skips finished classes and finds, never duplicates, the classes it made, so an
 * interrupted commit is resumed by committing the same job again; committing a COMPLETED job returns its result.</li>
 * </ul>
 * Teachers are not carried over unless the request asks to copy the LEAD teacher (only the lead, only to a class that has none,
 * only while they are ACTIVE teaching staff); co-teachers, subject teachers and assistants, subjects, groups, login codes and every
 * record of the old year (rolls, points, portfolio, feed) stay as they were. The current year is not changed: the administrator
 * makes the new year current and closes the old one.
 */
@Service
public class RolloverService {

	private static final int MAX_NAME = 100;

	private static final int KEEP_JOBS = 20;

	private final JdbcClient jdbc;

	private final RolloverPlanner planner;

	private final RosterWrites roster;

	private final StudentGraduations graduations;

	private final SchoolPeople people;

	private final SchoolGate gate;

	private final AuditLog audit;

	private final ApplicationEventPublisher events;

	private final JsonMapper json;

	private final Clock clock;

	private final TransactionTemplate tx;

	RolloverService(JdbcClient jdbc, RolloverPlanner planner, RosterWrites roster, StudentGraduations graduations,
			SchoolPeople people, SchoolGate gate, AuditLog audit, ApplicationEventPublisher events, JsonMapper json, Clock clock,
			PlatformTransactionManager transactions) {
		this.jdbc = jdbc;
		this.planner = planner;
		this.roster = roster;
		this.graduations = graduations;
		this.people = people;
		this.gate = gate;
		this.audit = audit;
		this.events = events;
		this.json = json;
		this.clock = clock;
		this.tx = new TransactionTemplate(transactions);
	}

	// --- preview ----------------------------------------------------------------------------

	@Transactional
	public RolloverPreview preview(CurrentUser user, UUID schoolId, UUID fromYearId, UUID toYearId, RolloverOptions options) {
		this.gate.require(user, schoolId, Permissions.SCHOOL_ACADEMIC_MANAGE);
		requireYears(schoolId, fromYearId, toYearId);
		for (ClassOverride o : options.classOverrides()) {
			if (o.name() != null && o.name().trim().length() > MAX_NAME) {
				throw ApiException.badRequest("validation.tooLong");
			}
		}
		lockSchool(schoolId);
		if (this.jdbc.sql("""
				select exists (select 1 from rollover_jobs where school_id = :s and from_year_id = :f and to_year_id = :t
				               and status = 'COMMITTING')""")
			.param("s", schoolId)
			.param("f", fromYearId)
			.param("t", toYearId)
			.query(Boolean.class)
			.single()) {
			throw ApiException.conflict("rollover.in_progress");
		}
		RolloverPlan plan = this.planner.plan(schoolId, fromYearId, toYearId, options);
		this.jdbc.sql("""
				update rollover_jobs set status = 'CANCELLED', updated_at = now(), version = version + 1
				where school_id = :s and from_year_id = :f and to_year_id = :t and status = 'PREVIEWED'""")
			.param("s", schoolId)
			.param("f", fromYearId)
			.param("t", toYearId)
			.update();
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into rollover_jobs (id, school_id, from_year_id, to_year_id, options, plan_fingerprint, plan_summary, created_by)
				values (:id, :s, :f, :t, cast(:options as jsonb), :fp, cast(:summary as jsonb), :by)""")
			.param("id", id)
			.param("s", schoolId)
			.param("f", fromYearId)
			.param("t", toYearId)
			.param("options", this.json.writeValueAsString(options))
			.param("fp", plan.fingerprint())
			.param("summary", this.json.writeValueAsString(plan.totals()))
			.param("by", user.userId())
			.update();
		this.audit.record(AuditEntry.of("rollover.preview", AuditOutcome.SUCCESS)
			.target("rollover", id)
			.school(schoolId)
			.metadata("fromYearId", fromYearId.toString())
			.metadata("toYearId", toYearId.toString())
			.metadata("promoted", plan.totals().promoted())
			.metadata("heldBack", plan.totals().heldBack())
			.metadata("graduating", plan.totals().graduating())
			.metadata("conflicts", plan.totals().conflicts()));
		return new RolloverPreview(id, fromYearId, toYearId, plan);
	}

	// --- commit -----------------------------------------------------------------------------

	/** Carries the job out (or resumes it); not one transaction on purpose: every source class commits by itself. */
	public RolloverJobView commit(CurrentUser user, UUID schoolId, UUID jobId) {
		this.gate.require(user, schoolId, Permissions.SCHOOL_ACADEMIC_MANAGE);
		Job job = this.tx.execute((s) -> load(schoolId, jobId));
		switch (job.status()) {
			case COMPLETED -> {
				return view(schoolId, jobId);
			}
			case CANCELLED -> throw ApiException.conflict("rollover.cancelled");
			default -> {
			}
		}
		requireYears(schoolId, job.fromYearId(), job.toYearId());
		RolloverPlan plan = this.planner.plan(schoolId, job.fromYearId(), job.toYearId(), job.options());
		if (job.status() == JobStatus.PREVIEWED) {
			if (!plan.fingerprint().equals(job.fingerprint())) {
				throw ApiException.conflict("rollover.plan_changed");
			}
			this.tx.execute((s) -> {
				int n = this.jdbc.sql("""
						update rollover_jobs set status = 'COMMITTING', started_at = now(), committed_by = :by, last_error_code = null,
						       updated_at = now(), version = version + 1
						where id = :id and school_id = :s and status = 'PREVIEWED'""")
					.param("by", user.userId())
					.param("id", jobId)
					.param("s", schoolId)
					.update();
				if (n > 0) {
					this.audit.record(AuditEntry.of("rollover.commit", AuditOutcome.SUCCESS)
						.target("rollover", jobId)
						.school(schoolId)
						.metadata("fromYearId", job.fromYearId().toString())
						.metadata("toYearId", job.toYearId().toString()));
				}
				return n;
			});
			// started == 0: another request started it between our read and update; carry on as a resume
		}
		try {
			for (PlannedClass cls : plan.classes()) {
				if (!cls.moves().isEmpty()) {
					this.tx.executeWithoutResult((s) -> runStep(user, schoolId, jobId, job, cls));
				}
			}
		}
		catch (RuntimeException ex) {
			String code = (ex instanceof ApiException api) ? api.code() : ex.getClass().getSimpleName();
			this.tx.executeWithoutResult((s) -> this.jdbc
				.sql("update rollover_jobs set last_error_code = :c, updated_at = now() where id = :id")
				.param("c", code)
				.param("id", jobId)
				.update());
			throw ex;
		}
		this.tx.executeWithoutResult((s) -> complete(schoolId, jobId));
		return view(schoolId, jobId);
	}

	/** One source class: its new classes, its students' moves and its step row, in one transaction. */
	private void runStep(CurrentUser user, UUID schoolId, UUID jobId, Job job, PlannedClass cls) {
		UUID actor = user.userId();
		lockSchool(schoolId);
		SourceRow source = this.jdbc.sql("select campus_id, icon, color from classes where id = :c and school_id = :s for update")
			.param("c", cls.sourceClassId())
			.param("s", schoolId)
			.query((rs, i) -> new SourceRow(Rows.uuid(rs, "campus_id"), rs.getString("icon"), rs.getString("color")))
			.single();
		if (this.jdbc.sql("select exists (select 1 from rollover_steps where job_id = :j and source_class_id = :c)")
			.param("j", jobId)
			.param("c", cls.sourceClassId())
			.query(Boolean.class)
			.single()) {
			return;
		}
		int promoted = 0;
		int heldBack = 0;
		int graduated = 0;
		Set<UUID> targets = new LinkedHashSet<>();
		for (PlannedMove move : cls.moves()) {
			if (move.kind() == MoveKind.GRADUATE) {
				List<UUID> leaving = new ArrayList<>();
				for (UUID student : move.studentIds()) {
					if (this.roster.endStudent(schoolId, cls.sourceClassId(), student, "GRADUATED", actor) > 0) {
						endOtherMemberships(schoolId, student, cls.sourceClassId(), null, "GRADUATED", actor);
						leaving.add(student);
					}
				}
				graduated += this.graduations.graduate(schoolId, leaving, actor);
				continue;
			}
			UUID target = targetClass(schoolId, jobId, job.toYearId(), source, move, actor);
			targets.add(target);
			String reason = (move.kind() == MoveKind.PROMOTE) ? "PROMOTED" : "HELD_BACK";
			for (UUID student : move.studentIds()) {
				if (this.roster.endStudent(schoolId, cls.sourceClassId(), student, reason, actor) == 0) {
					continue;
				}
				endOtherMemberships(schoolId, student, cls.sourceClassId(), job.fromYearId(), reason, actor);
				if (!isLiveMember(target, student)) {
					this.roster.addStudent(schoolId, target, student, actor);
				}
				if (move.kind() == MoveKind.PROMOTE) {
					promoted++;
				}
				else {
					heldBack++;
				}
			}
			if (job.options().copyLeadTeacher()) {
				copyLead(schoolId, cls.sourceClassId(), target, actor);
			}
		}
		this.jdbc.sql("""
				insert into rollover_steps (job_id, source_class_id, school_id, students_promoted, students_held_back,
				                            students_graduated, target_class_ids)
				values (:j, :c, :s, :p, :h, :g, cast(string_to_array(:t, ',') as uuid[]))""")
			.param("j", jobId)
			.param("c", cls.sourceClassId())
			.param("s", schoolId)
			.param("p", promoted)
			.param("h", heldBack)
			.param("g", graduated)
			.param("t", String.join(",", targets.stream().map(UUID::toString).toList()))
			.update();
		this.audit.record(AuditEntry.of("rollover.class", AuditOutcome.SUCCESS)
			.target("class", cls.sourceClassId())
			.school(schoolId)
			.metadata("rolloverId", jobId.toString())
			.metadata("promoted", promoted)
			.metadata("heldBack", heldBack)
			.metadata("graduated", graduated));
	}

	/** The class of the new year the move goes to: an existing one, or a new one that carries the job's id. */
	private UUID targetClass(UUID schoolId, UUID jobId, UUID toYearId, SourceRow source, PlannedMove move, UUID actor) {
		UUID found = this.planner.findExisting(schoolId, toYearId, move.targetGradeLevelId(), move.targetClassName(), source.campusId());
		if (found != null) {
			return found;
		}
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into classes (id, school_id, campus_id, academic_year_id, grade_level_id, name, class_type, icon, color,
				                     created_by, rollover_job_id)
				values (:id, :s, :campus, :year, :grade, :name, 'HOMEROOM', :icon, :color, :by, :job)""")
			.param("id", id)
			.param("s", schoolId)
			.param("campus", source.campusId())
			.param("year", toYearId)
			.param("grade", move.targetGradeLevelId())
			.param("name", move.targetClassName())
			.param("icon", source.icon())
			.param("color", source.color())
			.param("by", actor)
			.param("job", jobId)
			.update();
		this.events.publishEvent(new ClassCreated(id, schoolId, source.campusId(), toYearId, actor));
		this.audit.record(AuditEntry.of("class.create", AuditOutcome.SUCCESS)
			.target("class", id)
			.school(schoolId)
			.metadata("rolloverId", jobId.toString()));
		return id;
	}

	/**
	 * Ends the student's other live memberships of the old year (a club or subject class of that year); for a graduate every live
	 * membership of the school ({@code yearId} null).
	 */
	private void endOtherMemberships(UUID schoolId, UUID studentId, UUID exceptClassId, UUID yearId, String reason, UUID actor) {
		List<UUID> classIds = this.jdbc.sql("""
				select cs.class_id from class_students cs join classes c on c.id = cs.class_id and c.school_id = cs.school_id
				where cs.school_id = :s and cs.student_id = :st and cs.status in ('PENDING', 'ACTIVE') and cs.class_id <> :except
				  and (cast(:year as uuid) is null or c.academic_year_id = :year)""")
			.param("s", schoolId)
			.param("st", studentId)
			.param("except", exceptClassId)
			.param("year", yearId)
			.query(UUID.class)
			.list();
		for (UUID classId : classIds) {
			this.roster.endStudent(schoolId, classId, studentId, reason, actor);
		}
	}

	private boolean isLiveMember(UUID classId, UUID studentId) {
		return this.jdbc.sql("select exists (select 1 from class_students where class_id = :c and student_id = :st and status in ('PENDING', 'ACTIVE'))")
			.param("c", classId)
			.param("st", studentId)
			.query(Boolean.class)
			.single();
	}

	/** Gives the target the source's ACTIVE LEAD teacher when the target has no ACTIVE lead and the teacher still teaches here. */
	private void copyLead(UUID schoolId, UUID sourceClassId, UUID targetClassId, UUID actor) {
		if (this.jdbc.sql("select exists (select 1 from class_teachers where class_id = :c and role = 'LEAD' and status = 'ACTIVE')")
			.param("c", targetClassId)
			.query(Boolean.class)
			.single()) {
			return;
		}
		List<UUID> leads = this.jdbc.sql("""
				select teacher_id from class_teachers where class_id = :c and role = 'LEAD' and status = 'ACTIVE'
				order by joined_at, id""")
			.param("c", sourceClassId)
			.query(UUID.class)
			.list();
		for (UUID teacher : leads) {
			if (!this.people.isActiveTeacher(schoolId, teacher)) {
				continue;
			}
			this.jdbc.sql("""
					insert into class_teachers (id, class_id, school_id, teacher_id, role, status, joined_at, added_by)
					values (:id, :c, :s, :t, 'LEAD', 'ACTIVE', :now, :by)""")
				.param("id", Ids.newId())
				.param("c", targetClassId)
				.param("s", schoolId)
				.param("t", teacher)
				.param("now", Timestamp.from(this.clock.instant()))
				.param("by", actor)
				.update();
			this.events.publishEvent(new ClassMembershipChanged(targetClassId, schoolId, teacher, MemberType.TEACHER, Change.JOINED,
					"LEAD", null, actor));
			return;
		}
	}

	private void complete(UUID schoolId, UUID jobId) {
		int done = this.jdbc.sql("""
				update rollover_jobs set status = 'COMPLETED', completed_at = now(), last_error_code = null,
				       options = jsonb_set(options, '{heldBackStudentIds}', '[]'::jsonb), updated_at = now(), version = version + 1
				where id = :id and school_id = :s and status = 'COMMITTING'""")
			.param("id", jobId)
			.param("s", schoolId)
			.update();
		if (done > 0) {
			RolloverResult r = result(jobId);
			this.audit.record(AuditEntry.of("rollover.complete", AuditOutcome.SUCCESS)
				.target("rollover", jobId)
				.school(schoolId)
				.metadata("classesCreated", r.classesCreated())
				.metadata("promoted", r.promoted())
				.metadata("heldBack", r.heldBack())
				.metadata("graduated", r.graduated()));
		}
	}

	// --- reads ------------------------------------------------------------------------------

	@Transactional(readOnly = true)
	public RolloverJobView job(CurrentUser user, UUID schoolId, UUID jobId) {
		this.gate.require(user, schoolId, Permissions.SCHOOL_ACADEMIC_MANAGE);
		return view(schoolId, jobId);
	}

	/** The school's latest rollovers, newest first (a short list: at most {@value #KEEP_JOBS}). */
	@Transactional(readOnly = true)
	public List<RolloverJobView> jobs(CurrentUser user, UUID schoolId) {
		this.gate.require(user, schoolId, Permissions.SCHOOL_ACADEMIC_MANAGE);
		List<UUID> ids = this.jdbc.sql("select id from rollover_jobs where school_id = :s order by created_at desc, id desc limit :n")
			.param("s", schoolId)
			.param("n", KEEP_JOBS)
			.query(UUID.class)
			.list();
		return ids.stream().map((id) -> view(schoolId, id)).toList();
	}

	private RolloverJobView view(UUID schoolId, UUID jobId) {
		Job job = load(schoolId, jobId);
		PlanTotals planned = this.json.readValue(job.summary(), PlanTotals.class);
		return new RolloverJobView(job.id(), job.fromYearId(), job.toYearId(), job.status(), planned, result(jobId),
				job.options().copyLeadTeacher(), job.createdAt(), job.startedAt(), job.completedAt(), job.lastErrorCode());
	}

	private RolloverResult result(UUID jobId) {
		int[] sums = this.jdbc.sql("""
				select coalesce(sum(students_promoted), 0) p, coalesce(sum(students_held_back), 0) h,
				       coalesce(sum(students_graduated), 0) g, count(*) n from rollover_steps where job_id = :j""")
			.param("j", jobId)
			.query((rs, i) -> new int[] { rs.getInt("p"), rs.getInt("h"), rs.getInt("g"), rs.getInt("n") })
			.single();
		int created = this.jdbc.sql("select count(*) from classes where rollover_job_id = :j").param("j", jobId).query(Integer.class).single();
		int targets = this.jdbc.sql("select count(distinct t) from rollover_steps, unnest(target_class_ids) t where job_id = :j")
			.param("j", jobId)
			.query(Integer.class)
			.single();
		return new RolloverResult(created, Math.max(0, targets - created), sums[0], sums[1], sums[2], sums[3]);
	}

	private Job load(UUID schoolId, UUID jobId) {
		return this.jdbc.sql("""
				select id, from_year_id, to_year_id, status, options::text as options, plan_fingerprint, plan_summary::text as summary,
				       created_at, started_at, completed_at, last_error_code
				from rollover_jobs where id = :id and school_id = :s""")
			.param("id", jobId)
			.param("s", schoolId)
			.query((rs, i) -> new Job(Rows.uuid(rs, "id"), Rows.uuid(rs, "from_year_id"), Rows.uuid(rs, "to_year_id"),
					JobStatus.valueOf(rs.getString("status")), this.json.readValue(rs.getString("options"), RolloverOptions.class),
					rs.getString("plan_fingerprint"), rs.getString("summary"), Rows.instant(rs, "created_at"),
					Rows.instant(rs, "started_at"), Rows.instant(rs, "completed_at"), rs.getString("last_error_code")))
			.optional()
			.orElseThrow(() -> ApiException.notFound("rollover.not_found"));
	}

	/** Serializes rollovers of one school (previews, steps) for the rest of the transaction. */
	private void lockSchool(UUID schoolId) {
		this.jdbc.sql("select pg_advisory_xact_lock(hashtextextended(:k, 0))::text").param("k", "rollover:" + schoolId).query(String.class).optional();
	}

	/** Both years belong to the school, differ and are in order; the new year is not CLOSED. */
	private void requireYears(UUID schoolId, UUID fromYearId, UUID toYearId) {
		if (fromYearId.equals(toYearId)) {
			throw ApiException.badRequest("rollover.same_year");
		}
		Year from = year(schoolId, fromYearId);
		Year to = year(schoolId, toYearId);
		if (!to.startsOn().isAfter(from.startsOn())) {
			throw ApiException.conflict("rollover.years_out_of_order");
		}
		if ("CLOSED".equals(to.status())) {
			throw ApiException.conflict("academic.year_closed");
		}
	}

	private record Year(LocalDate startsOn, String status) {
	}

	private Year year(UUID schoolId, UUID yearId) {
		return this.jdbc.sql("select starts_on, status from academic_years where id = :y and school_id = :s")
			.param("y", yearId)
			.param("s", schoolId)
			.query((rs, i) -> new Year(Rows.date(rs, "starts_on"), rs.getString("status")))
			.optional()
			.orElseThrow(() -> ApiException.notFound("academic.year_not_found"));
	}

	private record SourceRow(UUID campusId, String icon, String color) {
	}

	private record Job(UUID id, UUID fromYearId, UUID toYearId, JobStatus status, RolloverOptions options, String fingerprint,
			String summary, Instant createdAt, Instant startedAt, Instant completedAt, String lastErrorCode) {
	}

}
