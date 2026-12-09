package com.nemaz.school.fees.application;

import java.time.LocalDate;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.common.security.SchoolGate;
import com.nemaz.school.fees.application.FeeModels.ApprovalMode;
import com.nemaz.school.tenancy.CountryResolver;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.time.Clock;

/**
 * The access questions of the staff side of fees: the 404-or-403 rule of school-scoped endpoints (a school the caller cannot see is
 * 404 exactly like an unknown id, a member without the permission is 403), then 403 {@code fee.feature_disabled} while the school
 * does not have the feature. Also the school's own date (never the server's) and its currency (its country's).
 */
@Component
public class FeeAccess {

	private final SchoolGate gate;

	private final FeeSettings settings;

	private final CountryResolver countries;

	private final JdbcClient jdbc;

	private final Clock clock;

	FeeAccess(SchoolGate gate, FeeSettings settings, CountryResolver countries, JdbcClient jdbc, Clock clock) {
		this.gate = gate;
		this.settings = settings;
		this.countries = countries;
		this.jdbc = jdbc;
		this.clock = clock;
	}

	FeeSettings settings() {
		return this.settings;
	}

	/** Reading fees at the school: {@code school.fees.read}. */
	void requireRead(CurrentUser user, UUID schoolId) {
		require(user, schoolId, Permissions.SCHOOL_FEES_READ);
	}

	/** Setting fees up and running them: {@code school.fees.manage}. */
	void requireManage(CurrentUser user, UUID schoolId) {
		require(user, schoolId, Permissions.SCHOOL_FEES_MANAGE);
	}

	void require(CurrentUser user, UUID schoolId, String permission) {
		this.gate.require(user, schoolId, permission);
		requireFeature(schoolId);
	}

	void requireFeature(UUID schoolId) {
		if (!this.settings.featureEnabled(schoolId)) {
			throw ApiException.forbidden("fee.feature_disabled");
		}
	}

	/** The school's own today (its zone, never the server's). */
	LocalDate today(UUID schoolId) {
		return LocalDate.now(this.clock.withZone(this.countries.schoolZone(schoolId)));
	}

	/** The school's own date of a moment (its zone). */
	LocalDate dateAt(UUID schoolId, java.time.Instant moment) {
		return moment.atZone(this.countries.schoolZone(schoolId)).toLocalDate();
	}

	/** The currency of the school's country. */
	String currency(UUID schoolId) {
		return this.countries.forSchool(schoolId).currencyCode();
	}

	ApprovalMode approvalMode(UUID schoolId) {
		return this.settings.approvalMode(schoolId);
	}

	/**
	 * How a second-person rule is met by {@code approver} for something {@code creator} made: a different person always meets it;
	 * the same person meets it only where the school switched single-person mode on (or second approval off), which is flagged.
	 * 403 {@code fee.second_person_required} otherwise.
	 */
	ApprovalMode approval(UUID schoolId, UUID creator, UUID approver) {
		if (creator == null || !creator.equals(approver)) {
			return ApprovalMode.SECOND_PERSON;
		}
		ApprovalMode mode = this.settings.approvalMode(schoolId);
		if (mode == ApprovalMode.SECOND_PERSON) {
			throw ApiException.forbidden("fee.second_person_required");
		}
		return mode;
	}

	/**
	 * The two-person rule of <b>money</b> (manual payments, credit applications and returns): a person other than the one who
	 * recorded or requested it, or that same person only in the school's single-person mode (flagged as SINGLE_PERSON in the row
	 * and the audit). {@code fees.second_approval = false} does not relax money. 403 {@code fee.second_person_required} otherwise.
	 */
	FeePaymentModels.DecisionMode moneyDecision(UUID schoolId, UUID maker, UUID actor) {
		if (!maker.equals(actor)) {
			return FeePaymentModels.DecisionMode.SECOND_PERSON;
		}
		if (this.settings.approvalMode(schoolId) == ApprovalMode.SINGLE_PERSON) {
			return FeePaymentModels.DecisionMode.SINGLE_PERSON;
		}
		throw ApiException.forbidden("fee.second_person_required");
	}

	/** True when the student is an ACTIVE student of the school. */
	boolean activeStudent(UUID schoolId, UUID studentId) {
		return this.jdbc.sql("select exists (select 1 from school_students where school_id = :s and student_id = :st and status = 'ACTIVE')")
			.param("s", schoolId)
			.param("st", studentId)
			.query(Boolean.class)
			.single();
	}

	/** 404 {@code fee.student_not_found} unless the student is an ACTIVE student of the school. */
	void requireActiveStudent(UUID schoolId, UUID studentId) {
		if (!activeStudent(schoolId, studentId)) {
			throw ApiException.notFound("fee.student_not_found");
		}
	}

	/** 404 {@code fee.student_not_found} unless the student is or was a student of the school (statements of former students). */
	void requireSchoolStudent(UUID schoolId, UUID studentId) {
		boolean known = this.jdbc.sql("select exists (select 1 from school_students where school_id = :s and student_id = :st)")
			.param("s", schoolId)
			.param("st", studentId)
			.query(Boolean.class)
			.single();
		if (!known) {
			throw ApiException.notFound("fee.student_not_found");
		}
	}

}
