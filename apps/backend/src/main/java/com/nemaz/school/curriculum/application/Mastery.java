package com.nemaz.school.curriculum.application;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.curriculum.application.CurriculumSchools.SchoolInfo;
import com.nemaz.school.curriculum.application.CurriculumModels.MasteryScope;
import com.nemaz.school.curriculum.application.SchoolModels.EvidenceView;
import com.nemaz.school.curriculum.application.SchoolModels.MasteryView;
import com.nemaz.school.curriculum.application.SchoolModels.ProgressAvailability;
import com.nemaz.school.curriculum.application.SchoolModels.RecordMastery;
import com.nemaz.school.guardians.GuardianAccess;
import com.nemaz.school.guardians.GuardianPermission;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Mastery decisions and the reading of a student's evidence and mastery (M16b, spec section 127: <b>evidence is not mastery</b>,
 * only a teacher decides mastery, and nothing here is automatic).
 * <p>
 * <b>Who writes:</b> an ACTIVE, non-assistant teacher (LEAD, CO_TEACHER, or a SUBJECT_TEACHER of that subject) of an active class
 * that the student is an ACTIVE member of and whose subjects include a school subject mapped to the objective's curriculum
 * subject. Nobody else: not an administrator, not a guardian, not the student, not a teacher of another class. A refusal is the
 * one 403 {@code curriculum.mastery_denied}, so nobody learns which students exist; a teacher of the student whose subject is not
 * mapped yet gets 422 {@code curriculum.subject_not_mapped} (fail closed).
 * <p>
 * <b>Who reads</b> ({@link #viewerOf}): the student themself, the ACTIVE teachers of the student's classes (any role, assistants
 * included), and the student's guardians (an ACTIVE, unrestricted link with {@code view_academics}). <b>Never classmates, other
 * children's guardians, administrators or other schools: the answer is the same 404 as for a student that does not exist.</b>
 * Staff see the teacher's basis note and who decided; the student and the guardians see level and date only (the note is a
 * teacher's reasoning about a child: the most restrictive reading). Every read by somebody other than the student is audited
 * (ids only).
 * <p>
 * A decision is a new row of {@code mastery_records}; the current level of an objective is the newest row.
 */
@Service
public class Mastery {

	/** The relation of the reader to the student (decides what is shown). */
	enum Viewer {

		STAFF, STUDENT, GUARDIAN

	}

	private static final Pattern CONTROL = Pattern.compile("[\\p{Cntrl}&&[^\\n\\t]]");

	private final JdbcClient jdbc;

	private final GuardianAccess guardians;

	private final ObjectiveRows objectiveRows;

	private final AuditLog audit;

	private final CurriculumSettings settings;

	Mastery(JdbcClient jdbc, GuardianAccess guardians, ObjectiveRows objectiveRows, AuditLog audit, CurriculumSettings settings) {
		this.settings = settings;
		this.jdbc = jdbc;
		this.guardians = guardians;
		this.objectiveRows = objectiveRows;
		this.audit = audit;
	}

	// ---- write -----------------------------------------------------------------------------------------------------

	@Transactional
	public MasteryView record(CurrentUser user, SchoolInfo school, RecordMastery r) {
		UUID userId = user.userId();
		if (!teachesStudent(userId, school.id(), r.studentId(), null)) {
			throw ApiException.forbidden("curriculum.mastery_denied");
		}
		String note = (r.basisNote() == null || r.basisNote().isBlank()) ? null : r.basisNote().strip();
		if (note != null && CONTROL.matcher(note).find()) {
			throw ApiException.unprocessable("curriculum.note_invalid");
		}
		// the objective: a version that is or was in force, of an education system the school may use
		UUID curriculumSubject = this.jdbc.sql("""
				select t.curriculum_subject_id from learning_objectives o
				join curriculum_topics t on t.id = o.curriculum_topic_id and t.curriculum_version_id = o.curriculum_version_id
				join curriculum_versions v on v.id = o.curriculum_version_id join education_systems es on es.id = v.education_system_id
				join schools s on s.id = :school
				where o.id = :objective and v.status in ('ACTIVE', 'RETIRED') and\s""" + CurriculumSchools.SYSTEM_AVAILABLE_TO_SCHOOL)
			.param("school", school.id())
			.param("objective", r.objectiveId())
			.query(UUID.class)
			.optional()
			.orElseThrow(() -> ApiException.unprocessable("curriculum.objective_unavailable"));
		List<UUID> subjects = this.jdbc.sql("select id from subjects where school_id = :school and curriculum_subject_id = :cs")
			.param("school", school.id())
			.param("cs", curriculumSubject)
			.query(UUID.class)
			.list();
		if (subjects.isEmpty()) {
			throw ApiException.unprocessable("curriculum.subject_not_mapped");
		}
		if (!teachesStudent(userId, school.id(), r.studentId(), subjects)) {
			throw ApiException.forbidden("curriculum.mastery_denied");
		}
		UUID id = Ids.newId();
		Timestamp decided = this.jdbc.sql("""
				insert into mastery_records (id, student_id, learning_objective_id, school_id, level, basis_note, decided_by)
				values (:id, :student, :objective, :school, :level, :note, :by) returning decided_at""")
			.param("id", id)
			.param("student", r.studentId())
			.param("objective", r.objectiveId())
			.param("school", school.id())
			.param("level", r.level())
			.param("note", note)
			.param("by", userId)
			.query(Timestamp.class)
			.single();
		// ids only: not the level (a child's data), never the note
		this.audit.record(AuditEntry.of("curriculum.mastery.record", AuditOutcome.SUCCESS)
			.target("mastery_record", id)
			.school(school.id())
			.metadata("studentId", r.studentId().toString())
			.metadata("objectiveId", r.objectiveId().toString()));
		return new MasteryView(id, objective(r.objectiveId()), r.level(), decided.toInstant(), note, userId);
	}

	/**
	 * True when the user is an ACTIVE teacher (never an assistant) of an active class the student is an ACTIVE member of, in a
	 * school where both are ACTIVE; with {@code subjectIds} also only for those school subjects (a LEAD or CO_TEACHER for every
	 * subject the class has, a SUBJECT_TEACHER for their own). Built from the same fragments as {@link #masteryScopes}, so the
	 * capability the clients read cannot disagree with this write rule.
	 */
	private boolean teachesStudent(UUID userId, UUID schoolId, UUID studentId, List<UUID> subjectIds) {
		String subjects = (subjectIds == null) ? "" : SUBJECT_JOIN;
		String subjectRule = (subjectIds == null) ? "" : " and csub.subject_id = any(:subjects)" + SUBJECT_RULE;
		JdbcClient.StatementSpec spec = this.jdbc.sql("select exists (select 1 " + TEACHER_FROM + STUDENT_JOIN + subjects
				+ " where " + WRITER_RULE + " and cs.student_id = :student" + subjectRule + ")")
			.param("school", schoolId)
			.param("user", userId)
			.param("student", studentId);
		if (subjectIds != null) {
			spec = spec.param("subjects", subjectIds.toArray(UUID[]::new));
		}
		return spec.query(Boolean.class).single();
	}

	/**
	 * Where the user may record mastery (the {@code canRecordMastery} capability, U-69): per ACTIVE class of the school, the school
	 * subjects of the class the user may decide for. It is the rule of {@link #record} without the student and the objective: an
	 * ACTIVE, non-assistant teacher of an ACTIVE class, a LEAD or CO_TEACHER for every subject the class has, a SUBJECT_TEACHER for
	 * their own (the same SQL fragments as {@link #teachesStudent}). Whether the objective's subject is mapped to a school subject,
	 * and that the student is in the class, are still decided per write ({@code curriculum.subject_not_mapped},
	 * {@code curriculum.mastery_denied}). Empty for everybody who is not such a teacher.
	 */
	public List<MasteryScope> masteryScopes(UUID userId, UUID schoolId) {
		java.util.Map<UUID, List<UUID>> byClass = new java.util.LinkedHashMap<>();
		this.jdbc.sql("select ct.class_id, csub.subject_id " + TEACHER_FROM + SUBJECT_JOIN + " where " + WRITER_RULE + SUBJECT_RULE
				+ " order by ct.class_id, csub.subject_id")
			.param("school", schoolId)
			.param("user", userId)
			.query((rs) -> {
				byClass.computeIfAbsent(Rows.uuid(rs, "class_id"), (k) -> new java.util.ArrayList<>()).add(Rows.uuid(rs, "subject_id"));
			});
		return byClass.entrySet().stream().map((e) -> new MasteryScope(e.getKey(), e.getValue())).toList();
	}

	/** An ACTIVE teacher of an ACTIVE class of the school: who is a teacher, in which class, and that both are active. */
	private static final String TEACHER_FROM = """
			from class_teachers ct
			 join school_staff st on st.school_id = ct.school_id and st.user_id = ct.teacher_id and st.status = 'ACTIVE'
			 join classes c on c.id = ct.class_id and c.school_id = ct.school_id and c.status = 'ACTIVE'
			""";

	/** The student is an ACTIVE member of the class and of the school. */
	private static final String STUDENT_JOIN = """
			 join class_students cs on cs.class_id = ct.class_id and cs.school_id = ct.school_id and cs.status = 'ACTIVE'
			 join school_students ss on ss.school_id = cs.school_id and ss.student_id = cs.student_id and ss.status = 'ACTIVE'
			""";

	/** The subjects the class has. */
	private static final String SUBJECT_JOIN = " join class_subjects csub on csub.class_id = ct.class_id and csub.school_id = ct.school_id ";

	/** The teacher is the user, ACTIVE in the class, and never an assistant. */
	private static final String WRITER_RULE = "ct.school_id = :school and ct.teacher_id = :user and ct.status = 'ACTIVE' and ct.role <> 'ASSISTANT'";

	/** A LEAD or CO_TEACHER decides for every subject of the class, a SUBJECT_TEACHER for their own. */
	private static final String SUBJECT_RULE = " and (ct.role in ('LEAD', 'CO_TEACHER') or ct.subject_id = csub.subject_id)";

	/** Readers: any ACTIVE teacher of the student's class (assistants included), see {@link #viewerOf}. */
	private static final String TEACHER_FROM_WITH = "select exists (select 1 " + TEACHER_FROM + STUDENT_JOIN + "{subjects}";

	// ---- read ------------------------------------------------------------------------------------------------------

	/**
	 * How the caller may read the student's evidence and mastery in this school, or empty: never classmates, other children's
	 * guardians, administrators or people of other schools. The student must be an ACTIVE student of the school.
	 */
	java.util.Optional<Viewer> viewerOf(UUID userId, UUID schoolId, UUID studentId) {
		boolean enrolled = this.jdbc.sql("select exists (select 1 from school_students where school_id = :school and student_id = :student and status = 'ACTIVE')")
			.param("school", schoolId)
			.param("student", studentId)
			.query(Boolean.class)
			.single();
		if (!enrolled) {
			return java.util.Optional.empty();
		}
		if (userId.equals(studentId)) {
			return java.util.Optional.of(Viewer.STUDENT);
		}
		boolean teacher = this.jdbc.sql(TEACHER_FROM_WITH.replace("{subjects}", "")
				+ " where ct.school_id = :school and ct.teacher_id = :user and ct.status = 'ACTIVE' and cs.student_id = :student)")
			.param("school", schoolId)
			.param("user", userId)
			.param("student", studentId)
			.query(Boolean.class)
			.single();
		if (teacher) {
			return java.util.Optional.of(Viewer.STAFF);
		}
		if (this.guardians.can(userId, studentId, GuardianPermission.VIEW_ACADEMICS)) {
			return java.util.Optional.of(Viewer.GUARDIAN);
		}
		return java.util.Optional.empty();
	}

	/**
	 * The one fact a guardian may read before asking for a child's levels: whether the school has the curriculum on. Only an
	 * ACTIVE, unrestricted guardian link with {@code view_academics} to an ACTIVE student of the school (read now, per request) gets
	 * an answer; <b>everybody else gets the same 404 as for a student that does not exist</b>. It reveals nothing but on or off, so
	 * it is not audited like a read of levels.
	 */
	public ProgressAvailability progressAvailability(CurrentUser user, UUID schoolId, UUID studentId) {
		boolean enrolled = this.jdbc.sql("select exists (select 1 from school_students where school_id = :school and student_id = :student and status = 'ACTIVE')")
			.param("school", schoolId)
			.param("student", studentId)
			.query(Boolean.class)
			.single();
		if (!enrolled || !this.guardians.can(user.userId(), studentId, GuardianPermission.VIEW_ACADEMICS)) {
			throw ApiException.notFound("curriculum.student_not_found");
		}
		return new ProgressAvailability(this.settings.featureEnabled(schoolId));
	}

	/** The current level per objective (the newest decision), in objective id order; optional subject filter. */
	@Transactional
	public CursorPage<MasteryView> read(CurrentUser user, UUID schoolId, UUID studentId, UUID subjectId, String cursor, Integer limit) {
		Viewer viewer = require(user, schoolId, studentId);
		int size = Cursors.clampLimit(limit);
		StringBuilder sql = new StringBuilder("""
				with latest as (
				  select distinct on (m.learning_objective_id) m.id as record_id, m.learning_objective_id, m.level, m.basis_note,
				         m.decided_by, m.decided_at
				  from mastery_records m where m.school_id = :school and m.student_id = :student
				  order by m.learning_objective_id, m.decided_at desc, m.id desc)
				select l.record_id, l.level, l.basis_note, l.decided_by, l.decided_at, """ + ObjectiveRows.COLUMNS + " from latest l join "
				+ ObjectiveRows.FROM + " on o.id = l.learning_objective_id where true");
		if (subjectId != null) {
			sql.append(" and t.curriculum_subject_id = :subject");
		}
		if (cursor != null) {
			sql.append(" and o.id > :after");
		}
		sql.append(" order by o.id limit :n");
		JdbcClient.StatementSpec spec = this.jdbc.sql(sql.toString())
			.param("school", schoolId)
			.param("student", studentId)
			.param("n", size + 1);
		if (subjectId != null) {
			spec = spec.param("subject", subjectId);
		}
		if (cursor != null) {
			spec = spec.param("after", uuidOf(Cursors.decode(cursor, 1).getFirst()));
		}
		boolean staff = viewer == Viewer.STAFF;
		List<MasteryView> rows = spec.query((rs, i) -> new MasteryView(Rows.uuid(rs, "record_id"), this.objectiveRows.map(rs),
				rs.getString("level"), Rows.instant(rs, "decided_at"), staff ? rs.getString("basis_note") : null,
				staff ? Rows.uuid(rs, "decided_by") : null))
			.list();
		auditRead(user, schoolId, studentId, viewer, "mastery");
		return CursorPage.fromOverfetch(rows, size, (m) -> Cursors.encode(m.objective().id().toString()));
	}

	/** Evidence of the student, newest first. */
	@Transactional
	public CursorPage<EvidenceView> evidence(CurrentUser user, UUID schoolId, UUID studentId, UUID subjectId, String cursor, Integer limit) {
		Viewer viewer = require(user, schoolId, studentId);
		int size = Cursors.clampLimit(limit);
		StringBuilder sql = new StringBuilder("""
				select e.id as evidence_id, e.source_type, e.source_id, e.score_normalized, e.observed_at, """ + ObjectiveRows.COLUMNS
				+ " from learning_evidence e join " + ObjectiveRows.FROM
				+ " on o.id = e.learning_objective_id where e.school_id = :school and e.student_id = :student");
		if (subjectId != null) {
			sql.append(" and t.curriculum_subject_id = :subject");
		}
		if (cursor != null) {
			sql.append(" and (e.observed_at, e.id) < (:afterAt, :afterId)");
		}
		sql.append(" order by e.observed_at desc, e.id desc limit :n");
		JdbcClient.StatementSpec spec = this.jdbc.sql(sql.toString())
			.param("school", schoolId)
			.param("student", studentId)
			.param("n", size + 1);
		if (subjectId != null) {
			spec = spec.param("subject", subjectId);
		}
		if (cursor != null) {
			List<String> position = Cursors.decode(cursor, 2);
			try {
				spec = spec.param("afterAt", Timestamp.from(Instant.parse(position.get(0)))).param("afterId", uuidOf(position.get(1)));
			}
			catch (java.time.format.DateTimeParseException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
		}
		List<EvidenceView> rows = spec.query((rs, i) -> new EvidenceView(Rows.uuid(rs, "evidence_id"), this.objectiveRows.map(rs),
				rs.getString("source_type"), Rows.uuid(rs, "source_id"), rs.getBigDecimal("score_normalized"),
				Rows.instant(rs, "observed_at")))
			.list();
		auditRead(user, schoolId, studentId, viewer, "evidence");
		return CursorPage.fromOverfetch(rows, size, (e) -> Cursors.encode(e.observedAt().toString(), e.id().toString()));
	}

	/** 404 {@code curriculum.student_not_found} for everybody who may not read this student: the same answer for a stranger and an unknown id. */
	private Viewer require(CurrentUser user, UUID schoolId, UUID studentId) {
		Viewer viewer = viewerOf(user.userId(), schoolId, studentId).orElseThrow(() -> ApiException.notFound("curriculum.student_not_found"));
		// only somebody who may read the student learns whether the school has the feature on
		if (!this.settings.featureEnabled(schoolId)) {
			throw ApiException.forbidden("curriculum.feature_disabled");
		}
		return viewer;
	}

	private void auditRead(CurrentUser user, UUID schoolId, UUID studentId, Viewer viewer, String what) {
		if (viewer == Viewer.STUDENT) {
			return;
		}
		this.audit.record(AuditEntry.of("curriculum.progress.read", AuditOutcome.SUCCESS)
			.target("student", studentId)
			.school(schoolId)
			.metadata("what", what)
			.metadata("viewer", viewer.name()));
	}

	private com.nemaz.school.curriculum.ObjectiveRef objective(UUID id) {
		return this.jdbc.sql("select " + ObjectiveRows.COLUMNS + " from " + ObjectiveRows.FROM + " where o.id = :id")
			.param("id", id)
			.query((rs, i) -> this.objectiveRows.map(rs))
			.single();
	}

	private static UUID uuidOf(String value) {
		try {
			return UUID.fromString(value);
		}
		catch (IllegalArgumentException ex) {
			throw ApiException.badRequest("invalid_cursor");
		}
	}

}
