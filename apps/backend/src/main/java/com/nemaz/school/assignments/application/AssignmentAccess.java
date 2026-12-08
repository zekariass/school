package com.nemaz.school.assignments.application;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.academic.ClassAccess;
import com.nemaz.school.academic.ClassAccess.ClassRef;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.SchoolGate;
import com.nemaz.school.guardians.GuardianAccess;
import com.nemaz.school.guardians.GuardianPermission;
import com.nemaz.school.tenancy.FeatureService;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The access questions of assignments, answered through the other modules' ports ({@link ClassAccess}, {@link GuardianAccess},
 * {@link SchoolGate}); who may see an assignment or a submission is {@link AssignmentAudience}. The 404-or-403 rule: a school, class,
 * assignment or submission the caller cannot see is 404 (exactly like an unknown id), one the caller can see but may not use for
 * this is 403. A school without the feature is 403 {@code assignments.feature_disabled}, after the visibility check.
 */
@Component
@Transactional(readOnly = true)
public class AssignmentAccess {

	public static final String FEATURE = "assignments";

	/** How a caller stands to a student: the student, a guardian with an ACTIVE unrestricted link that allows academics, or nobody. */
	enum Relation {

		SELF, GUARDIAN, NONE

	}

	private final ClassAccess classes;

	private final SchoolGate gate;

	private final GuardianAccess guardians;

	private final FeatureService features;

	private final JdbcClient jdbc;

	AssignmentAccess(ClassAccess classes, SchoolGate gate, GuardianAccess guardians, FeatureService features, JdbcClient jdbc) {
		this.classes = classes;
		this.gate = gate;
		this.guardians = guardians;
		this.features = features;
		this.jdbc = jdbc;
	}

	public boolean enabled(UUID schoolId) {
		return this.features.isEnabled(FEATURE, schoolId);
	}

	/** 404 unless the school is visible to the caller (member, administrator or a guardian of one of its students), then 403 when the feature is off. */
	void requireSchool(CurrentUser user, UUID schoolId) {
		if (!guardianOfSchool(user, schoolId)) {
			this.gate.requireVisible(user, schoolId);
		}
		requireFeature(schoolId);
	}

	void requireFeature(UUID schoolId) {
		if (!enabled(schoolId)) {
			throw ApiException.forbidden("assignments.feature_disabled");
		}
	}

	/** True for an adult with an ACTIVE, unrestricted link (with academics) to an ACTIVE student of the school. */
	boolean guardianOfSchool(CurrentUser user, UUID schoolId) {
		return this.jdbc.sql("""
				select exists (select 1 from student_guardians g join school_students ss on ss.student_id = g.student_id
				  and ss.status = 'ACTIVE' and ss.school_id = :school
				  where g.guardian_id = :user and g.status = 'ACTIVE' and not g.custody_restricted and g.can_view_academics)""")
			.param("school", schoolId)
			.param("user", user.userId())
			.query(Boolean.class)
			.single();
	}

	boolean schoolActive(UUID schoolId) {
		return this.jdbc.sql("select exists (select 1 from schools where id = :id and status = 'ACTIVE')")
			.param("id", schoolId)
			.query(Boolean.class)
			.single();
	}

	/** The class if it belongs to the school and the caller may view it; 404 {@code class.not_found} otherwise. */
	ClassRef viewableClass(CurrentUser user, UUID schoolId, UUID classId) {
		ClassRef ref = this.classes.find(classId).filter((c) -> c.schoolId().equals(schoolId)).orElse(null);
		if (ref == null || !this.classes.canView(user, classId)) {
			throw ApiException.notFound("class.not_found");
		}
		return ref;
	}

	/**
	 * May the user set an assignment of this subject in the class: an ACTIVE LEAD or CO_TEACHER (any subject of the class, or none),
	 * or a SUBJECT_TEACHER for their own subject only (a subject teacher's assignment names the subject).
	 */
	boolean mayCreate(CurrentUser user, UUID classId, UUID subjectId) {
		return this.jdbc.sql("""
				select exists (select 1 from class_teachers ct where ct.class_id = :class and ct.teacher_id = :user and ct.status = 'ACTIVE'
				  and (ct.role in ('LEAD', 'CO_TEACHER') or (ct.role = 'SUBJECT_TEACHER' and cast(:subject as uuid) is not null
				       and ct.subject_id = cast(:subject as uuid))))""")
			.param("class", classId)
			.param("user", user.userId())
			.param("subject", subjectId)
			.query(Boolean.class)
			.single();
	}

	/** True when the user may set an assignment in some class of the school (for the upload policy of purpose ASSIGNMENT). */
	boolean teachesAnywhere(UUID schoolId, UUID userId) {
		return this.jdbc.sql("""
				select exists (select 1 from class_teachers ct join classes c on c.id = ct.class_id and c.school_id = :school
				  where ct.teacher_id = :user and ct.status = 'ACTIVE' and c.status <> 'ARCHIVED'
				    and ct.role in ('LEAD', 'CO_TEACHER', 'SUBJECT_TEACHER'))""")
			.param("school", schoolId)
			.param("user", userId)
			.query(Boolean.class)
			.single();
	}

	/**
	 * How the caller stands to the student in the school: SELF for an ACTIVE student of the school, GUARDIAN for an ACTIVE,
	 * unrestricted link that allows academics to an ACTIVE student of the school, NONE otherwise (other adults, teachers, classmates).
	 */
	Relation relationTo(CurrentUser user, UUID schoolId, UUID studentId) {
		boolean active = this.jdbc.sql("select exists (select 1 from school_students where school_id = :school and student_id = :student and status = 'ACTIVE')")
			.param("school", schoolId)
			.param("student", studentId)
			.query(Boolean.class)
			.single();
		if (!active) {
			return Relation.NONE;
		}
		if (studentId.equals(user.userId())) {
			return Relation.SELF;
		}
		return this.guardians.can(user.userId(), studentId, GuardianPermission.VIEW_ACADEMICS) ? Relation.GUARDIAN : Relation.NONE;
	}

	/** True when the student is ACTIVE in the assignment's class and the assignment is addressed to them (the whole class or named). */
	boolean addressedTo(UUID assignmentId, UUID studentId) {
		return this.jdbc.sql("""
				select exists (select 1 from assignments a join class_students cs on cs.class_id = a.class_id and cs.status = 'ACTIVE'
				  where a.id = :a and cs.student_id = :student
				    and (a.assigned_to_all or exists (select 1 from assignment_targets t where t.assignment_id = a.id and t.student_id = cs.student_id)))""")
			.param("a", assignmentId)
			.param("student", studentId)
			.query(Boolean.class)
			.single();
	}

	/** The member of a group the caller acts for, and how they stand to them. */
	record Acting(UUID studentId, Relation relation) {
	}

	/** The group the student belongs to at the assignment (a group assignment), if any. */
	Optional<UUID> groupOf(UUID assignmentId, UUID studentId) {
		return this.jdbc.sql("select group_id from assignment_group_members where assignment_id = :a and student_id = :s")
			.param("a", assignmentId)
			.param("s", studentId)
			.query(UUID.class)
			.optional();
	}

	/**
	 * The member of the group the caller may act for: themself when they are a member, else a member whose guardian they are (an
	 * ACTIVE, unrestricted link that allows academics). Empty for everybody else (other members' guardians never act for a group).
	 */
	Optional<Acting> actingFor(CurrentUser user, UUID schoolId, UUID groupId) {
		List<UUID> members = this.jdbc.sql("select student_id from assignment_group_members where group_id = :g order by student_id")
			.param("g", groupId)
			.query(UUID.class)
			.list();
		if (members.contains(user.userId()) && relationTo(user, schoolId, user.userId()) == Relation.SELF) {
			return Optional.of(new Acting(user.userId(), Relation.SELF));
		}
		for (UUID member : members) {
			if (relationTo(user, schoolId, member) == Relation.GUARDIAN) {
				return Optional.of(new Acting(member, Relation.GUARDIAN));
			}
		}
		return Optional.empty();
	}

	boolean isSchoolStudent(UUID schoolId, UUID studentId) {
		return this.jdbc.sql("select exists (select 1 from school_students where school_id = :school and student_id = :student and status = 'ACTIVE')")
			.param("school", schoolId)
			.param("student", studentId)
			.query(Boolean.class)
			.single();
	}

}
