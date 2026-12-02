package com.nemaz.school.grading.application;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.academic.ClassAccess;
import com.nemaz.school.academic.ClassAccess.ClassRef;
import com.nemaz.school.academic.SchoolPeople;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.common.security.SchoolGate;
import com.nemaz.school.guardians.GuardianAccess;
import com.nemaz.school.guardians.GuardianPermission;
import com.nemaz.school.tenancy.FeatureService;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The access rules of grading, in one place. The 404-or-403 rule of school-scoped endpoints: a school the caller cannot see is 404
 * {@code school.not_found}; a class they cannot see, or one of another school, is 404 {@code class.not_found}; a member who is not
 * allowed is 403; a school without grading is 403 {@code grading.feature_disabled} (after the permission checks, so the flag is not
 * revealed to strangers).
 *
 * <p>
 * <b>Who grades a class</b> ({@link ClassRights}): an ACTIVE LEAD or CO_TEACHER of the class (every subject of it), an ACTIVE
 * SUBJECT_TEACHER (the subjects of their own rows), holders of {@code school.grading.manage} (any class: write) and of
 * {@code school.grading.read} (any class: read). An ASSISTANT, a student, a guardian and a class manager who holds none of these
 * cannot read or write marks; unpublished marks are never visible to them. What a subject teacher may not read is answered 404 (as
 * if it did not exist); what a reader may read but not write is 403 {@code grading.subject_not_allowed}.
 *
 * <p>
 * <b>Who reads published results:</b> the student (ACTIVE in the school) and guardians whose link is ACTIVE, not custody-restricted
 * and allows academics, for the child's own results only (D39: also while the child is TRANSFERRED).
 */
@Component
public class GradingAccess {

	static final String FEATURE = "grading";

	private final SchoolGate gate;

	private final FeatureService features;

	private final ClassAccess classes;

	private final GuardianAccess guardians;

	private final SchoolPeople people;

	private final JdbcClient jdbc;

	GradingAccess(SchoolGate gate, FeatureService features, ClassAccess classes, GuardianAccess guardians, SchoolPeople people,
			JdbcClient jdbc) {
		this.gate = gate;
		this.features = features;
		this.classes = classes;
		this.guardians = guardians;
		this.people = people;
		this.jdbc = jdbc;
	}

	public boolean enabled(UUID schoolId) {
		return this.features.isEnabled(FEATURE, schoolId);
	}

	void requireEnabled(UUID schoolId) {
		if (!enabled(schoolId)) {
			throw ApiException.forbidden("grading.feature_disabled");
		}
	}

	boolean canManage(CurrentUser user, UUID schoolId) {
		return this.gate.can(user, schoolId, Permissions.SCHOOL_GRADING_MANAGE);
	}

	/** Holds {@code school.grading.approve} (M40): approves marklists and amendments; never one's own submission or request. */
	boolean canApprove(CurrentUser user, UUID schoolId) {
		return this.gate.can(user, schoolId, Permissions.SCHOOL_GRADING_APPROVE);
	}

	boolean canReadAll(CurrentUser user, UUID schoolId) {
		return canManage(user, schoolId) || this.gate.can(user, schoolId, Permissions.SCHOOL_GRADING_READ);
	}

	/** Schemes and rubrics (writing): the permission (404 for strangers, 403 for members), then the flag. */
	public void requireManage(CurrentUser user, UUID schoolId) {
		this.gate.require(user, schoolId, Permissions.SCHOOL_GRADING_MANAGE);
		requireEnabled(schoolId);
	}

	/** Reading the school's schemes and rubrics: members of the school and its administrators, then the flag. */
	public void requireMember(CurrentUser user, UUID schoolId) {
		this.gate.requireVisible(user, schoolId);
		requireEnabled(schoolId);
	}

	/** True for an ACTIVE LEAD, CO_TEACHER or SUBJECT_TEACHER of an ACTIVE class of the school. */
	boolean teaches(CurrentUser user, UUID schoolId) {
		return this.jdbc.sql("""
				select exists (select 1 from class_teachers ct join classes c on c.id = ct.class_id and c.school_id = ct.school_id
				  where ct.teacher_id = :user and ct.school_id = :school and ct.status = 'ACTIVE' and c.status = 'ACTIVE'
				    and ct.role in ('LEAD', 'CO_TEACHER', 'SUBJECT_TEACHER'))""")
			.param("user", user.userId())
			.param("school", schoolId)
			.query(Boolean.class)
			.single();
	}

	boolean isActiveTeacher(UUID schoolId, UUID userId) {
		return this.people.isActiveTeacher(schoolId, userId);
	}

	// --- classes --------------------------------------------------------------------------------------

	/** What the caller may do with the marks of one class. */
	public record ClassRights(ClassRef ref, boolean manage, boolean readAll, boolean allSubjects, Set<UUID> subjects) {

		/** May enter and publish marks of this subject ({@code null}: an assessment of no subject, for the lead and co-teachers). */
		public boolean canWrite(UUID subjectId) {
			return this.manage || this.allSubjects || (subjectId != null && this.subjects.contains(subjectId));
		}

		public boolean canRead(UUID subjectId) {
			return this.readAll || canWrite(subjectId);
		}

		/** True when the caller reads every assessment of the class (no per-subject narrowing). */
		public boolean readsEverything() {
			return this.readAll || this.manage || this.allSubjects;
		}

		boolean any() {
			return readsEverything() || !this.subjects.isEmpty();
		}

	}

	/**
	 * The caller's rights over a class of the school: 404 when the school or class is not visible to them, 403
	 * {@code grading.not_allowed} for people who may see the class but not its marks, then the flag.
	 */
	ClassRights classRights(CurrentUser user, UUID schoolId, UUID classId) {
		this.gate.requireVisible(user, schoolId);
		ClassRef ref = this.classes.find(classId).filter((c) -> c.schoolId().equals(schoolId)).orElse(null);
		boolean readAll = canReadAll(user, schoolId);
		if (ref == null || !(readAll || this.classes.canView(user, classId))) {
			throw ApiException.notFound("class.not_found");
		}
		ClassRights rights = rightsOf(user, ref, readAll);
		if (!rights.any()) {
			throw ApiException.forbidden("grading.not_allowed");
		}
		requireEnabled(schoolId);
		return rights;
	}

	/**
	 * Like {@link #classRights} but without exceptions, for the people who decide questions (the curriculum tagging policy): empty
	 * when the school is not visible, the class is not theirs to see, they hold no grading right over it or grading is off.
	 */
	Optional<ClassRights> findClassRights(CurrentUser user, UUID schoolId, UUID classId) {
		if (!this.gate.canSee(user, schoolId) || !enabled(schoolId)) {
			return Optional.empty();
		}
		ClassRef ref = this.classes.find(classId).filter((c) -> c.schoolId().equals(schoolId)).orElse(null);
		boolean readAll = canReadAll(user, schoolId);
		if (ref == null || !(readAll || this.classes.canView(user, classId))) {
			return Optional.empty();
		}
		return Optional.of(rightsOf(user, ref, readAll)).filter(ClassRights::any);
	}

	private ClassRights rightsOf(CurrentUser user, ClassRef ref, boolean readAll) {
		boolean manage = canManage(user, ref.schoolId());
		boolean all = false;
		Set<UUID> subjects = new HashSet<>();
		for (Teaching t : this.jdbc.sql("""
				select role, subject_id from class_teachers where class_id = :class and teacher_id = :user and status = 'ACTIVE'""")
			.param("class", ref.id())
			.param("user", user.userId())
			.query((rs, i) -> new Teaching(rs.getString("role"), Rows.uuid(rs, "subject_id")))
			.list()) {
			switch (t.role()) {
				case "LEAD", "CO_TEACHER" -> all = true;
				case "SUBJECT_TEACHER" -> {
					if (t.subjectId() != null) {
						subjects.add(t.subjectId());
					}
				}
				default -> {
				}
			}
		}
		return new ClassRights(ref, manage, readAll, all, Set.copyOf(subjects));
	}

	private record Teaching(String role, UUID subjectId) {
	}

	/** An ARCHIVED class takes no new marks. */
	static void requireOpen(ClassRights rights) {
		if (rights.ref().archived()) {
			throw ApiException.conflict("grading.class_archived");
		}
	}

	/** The rights to write marks of a subject: 403 {@code grading.subject_not_allowed} otherwise. */
	static void requireWrite(ClassRights rights, UUID subjectId) {
		if (!rights.canWrite(subjectId)) {
			throw ApiException.forbidden("grading.subject_not_allowed");
		}
	}

	// --- families ---------------------------------------------------------------------------------------------

	/**
	 * The child whose published results the caller reads: the student themself (ACTIVE in the school, {@code studentId} absent or
	 * their own) or a guardian (ACTIVE link, not custody-restricted, academics allowed; the child ACTIVE or TRANSFERRED in the
	 * school). Anything else is 404 {@code grading.student_not_found}, as for an unknown id. Then the flag.
	 */
	UUID familyStudent(CurrentUser user, UUID schoolId, UUID studentId) {
		UUID child = studentId;
		if (child == null || child.equals(user.userId())) {
			if (this.people.isActiveStudent(schoolId, user.userId())) {
				requireEnabled(schoolId);
				return user.userId();
			}
			if (child == null) {
				throw ApiException.badRequest("grading.student_required");
			}
			throw ApiException.notFound("grading.student_not_found");
		}
		boolean allowed = this.guardians.can(user.userId(), child, GuardianPermission.VIEW_ACADEMICS) && this.jdbc.sql("""
				select exists (select 1 from school_students where school_id = :school and student_id = :student
				  and status in ('ACTIVE', 'TRANSFERRED'))""")
			.param("school", schoolId)
			.param("student", child)
			.query(Boolean.class)
			.single();
		if (!allowed) {
			throw ApiException.notFound("grading.student_not_found");
		}
		requireEnabled(schoolId);
		return child;
	}

	/** True when the user guards (ACTIVE, unrestricted link with academics) a student ACTIVE or TRANSFERRED in the school. */
	boolean guardsAChildOf(CurrentUser user, UUID schoolId) {
		return this.jdbc.sql("""
				select exists (select 1 from student_guardians sg join school_students ss on ss.student_id = sg.student_id
				  where sg.guardian_id = :user and sg.status = 'ACTIVE' and not sg.custody_restricted and sg.can_view_academics
				    and ss.school_id = :school and ss.status in ('ACTIVE', 'TRANSFERRED'))""")
			.param("user", user.userId())
			.param("school", schoolId)
			.query(Boolean.class)
			.single();
	}

	boolean isActiveStudent(UUID schoolId, UUID userId) {
		return this.people.isActiveStudent(schoolId, userId);
	}

	boolean canSee(CurrentUser user, UUID schoolId) {
		return this.gate.canSee(user, schoolId);
	}

}
