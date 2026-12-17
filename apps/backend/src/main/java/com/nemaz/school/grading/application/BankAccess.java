package com.nemaz.school.grading.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.AccessControl;
import com.nemaz.school.common.security.AccessScope;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.common.security.SchoolGate;
import com.nemaz.school.grading.application.BankModels.BankStatus;
import com.nemaz.school.grading.application.BankModels.Visibility;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Who may do what with a question bank (M42, D23), in one place. <b>Never a student or a guardian, never another school.</b>
 * <ul>
 * <li>In a school, banks are for its teachers (ACTIVE, with a lead, co-teacher or subject-teacher role on an ACTIVE class; an
 * assistant is not one) and for holders of {@code school.exams.manage}.</li>
 * <li><b>Read:</b> the owner; SCHOOL banks every such person; SUBJECT_TEAM banks the teachers of the subject and exam managers;
 * PRIVATE banks the owner only, whatever permission someone else holds. Platform banks that are ACTIVE: everyone above, read only, and only when the bank's country and
 * education system (each optional) are the school's own (follow-up 6).</li>
 * <li><b>Contribute</b> (add, approve): the owner; a SUBJECT_TEAM bank's subject teachers; exam managers for a bank that is not
 * private.</li>
 * <li><b>Manage</b> (rename, share, archive): the owner; exam managers for a bank that is not private.</li>
 * </ul>
 * A bank the caller may not read is 404, as one that does not exist.
 */
@Component
class BankAccess {

	/** The person asking: in a school, or (schoolId null) a platform writer of platform banks. */
	record Caller(UUID userId, UUID schoolId, boolean manager, Set<UUID> subjects, String countryCode, UUID educationSystemId) {

		boolean platform() {
			return this.schoolId == null;
		}

	}

	record BankRow(UUID id, UUID schoolId, UUID ownerId, String name, UUID subjectId, UUID gradeLevelId, Visibility visibility, BankStatus status,
			Instant createdAt, String countryCode, UUID educationSystemId) {

		boolean platform() {
			return this.schoolId == null;
		}

	}

	static final String COLUMNS = "b.id, b.school_id, b.owner_id, b.name, b.subject_id, b.grade_level_id, b.visibility, b.status, b.created_at, "
			+ "b.country_code, b.education_system_id";

	private final SchoolGate gate;

	private final AccessControl access;

	private final GradingAccess grading;

	private final ExamAccess exams;

	private final JdbcClient jdbc;

	BankAccess(SchoolGate gate, AccessControl access, GradingAccess grading, ExamAccess exams, JdbcClient jdbc) {
		this.gate = gate;
		this.access = access;
		this.grading = grading;
		this.exams = exams;
		this.jdbc = jdbc;
	}

	static BankRow row(ResultSet rs, int i) throws SQLException {
		return new BankRow(Rows.uuid(rs, "id"), Rows.uuid(rs, "school_id"), Rows.uuid(rs, "owner_id"), rs.getString("name"), Rows.uuid(rs, "subject_id"),
				Rows.uuid(rs, "grade_level_id"), Visibility.valueOf(rs.getString("visibility")), BankStatus.valueOf(rs.getString("status")),
				Rows.instant(rs, "created_at"), rs.getString("country_code"), Rows.uuid(rs, "education_system_id"));
	}

	/** The caller as a user of the school's banks: 404 for a school they cannot see, 403 for a member who is no teacher, then the switches. */
	Caller school(CurrentUser user, UUID schoolId) {
		this.gate.requireVisible(user, schoolId);
		boolean manager = this.exams.canManageExams(user, schoolId);
		boolean teacher = teacher(user, schoolId);
		if (!manager && !teacher) {
			throw ApiException.forbidden("exam.not_allowed");
		}
		this.exams.requireEnabled(schoolId);
		return caller(user, schoolId, manager, teacher);
	}

	/** Like {@link #school} without exceptions, for the curriculum tagging policy. */
	Optional<Caller> findSchool(CurrentUser user, UUID schoolId) {
		if (!this.gate.canSee(user, schoolId) || !this.exams.enabled(schoolId)) {
			return Optional.empty();
		}
		boolean manager = this.exams.canManageExams(user, schoolId);
		boolean teacher = teacher(user, schoolId);
		return (manager || teacher) ? Optional.of(caller(user, schoolId, manager, teacher)) : Optional.empty();
	}

	/** A writer of platform banks (the endpoints also check the permission). */
	Caller platform(CurrentUser user) {
		this.access.require(user, Permissions.PLATFORM_QUESTIONBANK_MANAGE, AccessScope.platform());
		return new Caller(user.userId(), null, true, Set.of(), null, null);
	}

	/** The school's own country and education system decide which platform banks it may browse (M42 follow-up 6). */
	private Caller caller(CurrentUser user, UUID schoolId, boolean manager, boolean teacher) {
		Set<UUID> subjects = teacher ? subjects(user, schoolId) : Set.of();
		return this.jdbc.sql("select country_code, education_system_id from schools where id = :id")
			.param("id", schoolId)
			.query((rs, i) -> new Caller(user.userId(), schoolId, manager, subjects, rs.getString("country_code"), Rows.uuid(rs, "education_system_id")))
			.single();
	}

	boolean writesPlatformBanks(CurrentUser user) {
		return this.access.can(user, Permissions.PLATFORM_QUESTIONBANK_MANAGE, AccessScope.platform());
	}

	/** An ACTIVE teacher role somewhere (not an assistant): enough to know the objectives of a platform question. */
	boolean teachesAnywhere(CurrentUser user) {
		return this.jdbc.sql("""
				select exists (select 1 from class_teachers where teacher_id = :user and status = 'ACTIVE' and role in ('LEAD', 'CO_TEACHER', 'SUBJECT_TEACHER'))""")
			.param("user", user.userId())
			.query(Boolean.class)
			.single();
	}

	private boolean teacher(CurrentUser user, UUID schoolId) {
		return this.grading.isActiveTeacher(schoolId, user.userId()) && this.grading.teaches(user, schoolId);
	}

	private Set<UUID> subjects(CurrentUser user, UUID schoolId) {
		return new HashSet<>(this.jdbc.sql("""
				select distinct ct.subject_id from class_teachers ct join classes c on c.id = ct.class_id and c.school_id = ct.school_id
				where ct.teacher_id = :user and ct.school_id = :school and ct.status = 'ACTIVE' and c.status = 'ACTIVE' and ct.subject_id is not null
				  and ct.role in ('LEAD', 'CO_TEACHER', 'SUBJECT_TEACHER')""")
			.param("user", user.userId())
			.param("school", schoolId)
			.query(UUID.class)
			.list());
	}

	/** The read rule as SQL over {@code question_banks b} for a school caller; kept next to {@link #canRead} (a test compares them). */
	String readableSql(Caller caller, Map<String, Object> params) {
		params.put("school", caller.schoolId());
		params.put("me", caller.userId());
		StringBuilder team = new StringBuilder("false");
		if (caller.manager()) {
			team = new StringBuilder("true");
		}
		else if (!caller.subjects().isEmpty()) {
			team = new StringBuilder("b.subject_id in (:subjects)");
			params.put("subjects", caller.subjects());
		}
		params.put("country", caller.countryCode());
		params.put("system", caller.educationSystemId());
		return "((b.school_id is null and b.status = 'ACTIVE' and (b.country_code is null or b.country_code = cast(:country as char(2))) "
				+ "and (b.education_system_id is null or b.education_system_id = cast(:system as uuid))) or (b.school_id = :school and (b.owner_id = :me or b.visibility = 'SCHOOL' "
				+ "or (b.visibility = 'SUBJECT_TEAM' and " + team + "))))";
	}

	boolean canRead(Caller caller, BankRow bank) {
		if (caller.platform()) {
			return bank.platform();
		}
		if (bank.platform()) {
			return bank.status() == BankStatus.ACTIVE && (bank.countryCode() == null || bank.countryCode().equals(caller.countryCode()))
					&& (bank.educationSystemId() == null || bank.educationSystemId().equals(caller.educationSystemId()));
		}
		if (!bank.schoolId().equals(caller.schoolId())) {
			return false;
		}
		return bank.ownerId().equals(caller.userId()) || switch (bank.visibility()) {
			case SCHOOL -> true;
			case SUBJECT_TEAM -> caller.manager() || caller.subjects().contains(bank.subjectId());
			case PRIVATE -> false;
		};
	}

	boolean canContribute(Caller caller, BankRow bank) {
		if (caller.platform() || bank.platform()) {
			return caller.platform() && bank.platform();
		}
		if (!canRead(caller, bank)) {
			return false;
		}
		return bank.ownerId().equals(caller.userId()) || (bank.visibility() != Visibility.PRIVATE && caller.manager())
				|| (bank.visibility() == Visibility.SUBJECT_TEAM && caller.subjects().contains(bank.subjectId()));
	}

	boolean canManage(Caller caller, BankRow bank) {
		if (caller.platform() || bank.platform()) {
			return caller.platform() && bank.platform();
		}
		return bank.schoolId().equals(caller.schoolId())
				&& (bank.ownerId().equals(caller.userId()) || (bank.visibility() != Visibility.PRIVATE && caller.manager()));
	}

	/** The author while they may contribute, and whoever manages the bank. */
	boolean canEdit(Caller caller, BankRow bank, UUID questionAuthor) {
		return canManage(caller, bank) || (questionAuthor.equals(caller.userId()) && canContribute(caller, bank));
	}

	/** A bank the caller may read, else 404 {@code exam.bank_not_found}. */
	BankRow require(Caller caller, UUID bankId, boolean lock) {
		return this.jdbc.sql("select " + COLUMNS + " from question_banks b where b.id = :id" + (lock ? " for update" : ""))
			.param("id", bankId)
			.query(BankAccess::row)
			.optional()
			.filter((b) -> canRead(caller, b))
			.orElseThrow(() -> ApiException.notFound("exam.bank_not_found"));
	}

}
