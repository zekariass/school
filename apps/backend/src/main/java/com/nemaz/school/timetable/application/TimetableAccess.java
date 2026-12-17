package com.nemaz.school.timetable.application;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import com.nemaz.school.academic.ClassAccess;
import com.nemaz.school.academic.ClassAccess.ClassRef;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.common.security.SchoolGate;
import com.nemaz.school.guardians.GuardianAccess;
import com.nemaz.school.guardians.GuardianPermission;
import com.nemaz.school.tenancy.FeatureService;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The access rules of the timetable, in one place. The 404-or-403 rule of school-scoped endpoints: a school the caller cannot see
 * is 404 {@code school.not_found}; a member without {@code school.timetable.manage} gets 403; a school without the timetable gets
 * 403 {@code timetable.feature_disabled} (after the permission check, so the flag is not revealed to strangers).
 *
 * <p>
 * <b>Who reads the published timetable:</b> whoever {@link ClassAccess#canView} lets see the class (its teachers and students,
 * class managers, and the guardians of its students), the teachers of the lessons and their substitutes (their own lessons), and
 * {@code school.timetable.manage}. A guardian reads the timetable of their own child's classes only and never a teacher's other
 * classes. Drafts are for managers.
 */
@Component
public class TimetableAccess {

	static final String FEATURE = "timetable";

	static final String GENERATOR_SETTING = "timetable.generator.enabled";

	private final SchoolGate gate;

	private final FeatureService features;

	private final ClassAccess classes;

	private final GuardianAccess guardians;

	private final JdbcClient jdbc;

	private final Clock clock;

	private final SettingsService settings;

	TimetableAccess(SchoolGate gate, FeatureService features, ClassAccess classes, GuardianAccess guardians, JdbcClient jdbc,
			Clock clock, SettingsService settings) {
		this.settings = settings;
		this.gate = gate;
		this.features = features;
		this.classes = classes;
		this.guardians = guardians;
		this.jdbc = jdbc;
		this.clock = clock;
	}

	public boolean enabled(UUID schoolId) {
		return this.features.isEnabled(FEATURE, schoolId);
	}

	void requireEnabled(UUID schoolId) {
		if (!enabled(schoolId)) {
			throw ApiException.forbidden("timetable.feature_disabled");
		}
	}

	/** The school's setting {@code timetable.generator.enabled} (M38, default off). */
	public boolean generatorEnabled(UUID schoolId) {
		return this.settings.getBoolean(GENERATOR_SETTING, SettingScope.school(schoolId));
	}

	/** Starting the generator: building rights (404/403, then the flag), then the setting (403 {@code timetable.generator_disabled}). */
	public void requireGenerator(CurrentUser user, UUID schoolId) {
		requireManage(user, schoolId);
		if (!generatorEnabled(schoolId)) {
			throw ApiException.forbidden("timetable.generator_disabled");
		}
	}

	public boolean canManage(CurrentUser user, UUID schoolId) {
		return this.gate.can(user, schoolId, Permissions.SCHOOL_TIMETABLE_MANAGE);
	}

	/** Building and overriding: the permission (404 when the school is not visible, 403 for members without it), then the flag. */
	public void requireManage(CurrentUser user, UUID schoolId) {
		this.gate.require(user, schoolId, Permissions.SCHOOL_TIMETABLE_MANAGE);
		requireEnabled(schoolId);
	}

	/** Reading the school's setup (bell schedules, rooms): members of the school, administrators. */
	public void requireMember(CurrentUser user, UUID schoolId) {
		this.gate.requireVisible(user, schoolId);
		requireEnabled(schoolId);
	}

	/**
	 * Reading the published timetable of a class: 404 {@code class.not_found} unless the class is in this school and the caller
	 * may view it (or manages the timetable), then the flag.
	 */
	ClassRef viewableClass(CurrentUser user, UUID schoolId, UUID classId) {
		ClassRef ref = this.classes.find(classId).filter((c) -> c.schoolId().equals(schoolId)).orElse(null);
		if (ref == null || !(this.classes.canView(user, classId) || canManage(user, schoolId))) {
			throw ApiException.notFound("class.not_found");
		}
		requireEnabled(schoolId);
		return ref;
	}

	/**
	 * A guardian reading their child's timetable: the link must be ACTIVE, not custody-restricted and allow academics, and the
	 * child an ACTIVE student of the school. Anything else is 404 {@code timetable.student_not_found}, as for an unknown id.
	 */
	void requireChild(CurrentUser user, UUID schoolId, UUID studentId) {
		boolean allowed = this.guardians.can(user.userId(), studentId, GuardianPermission.VIEW_ACADEMICS) && this.jdbc.sql("""
				select exists (select 1 from school_students where school_id = :school and student_id = :student and status = 'ACTIVE')""")
			.param("school", schoolId)
			.param("student", studentId)
			.query(Boolean.class)
			.single();
		if (!allowed) {
			throw ApiException.notFound("timetable.student_not_found");
		}
		requireEnabled(schoolId);
	}

	/** True when the user is a guardian (ACTIVE, unrestricted link) of an ACTIVE student of the school. */
	boolean guardsAChildOf(CurrentUser user, UUID schoolId) {
		return this.jdbc.sql("""
				select exists (select 1 from student_guardians sg join school_students ss on ss.student_id = sg.student_id
				  where sg.guardian_id = :user and sg.status = 'ACTIVE' and not sg.custody_restricted
				    and ss.school_id = :school and ss.status = 'ACTIVE')""")
			.param("user", user.userId())
			.param("school", schoolId)
			.query(Boolean.class)
			.single();
	}

	boolean canSee(CurrentUser user, UUID schoolId) {
		return this.gate.canSee(user, schoolId);
	}

	void requireVisible(CurrentUser user, UUID schoolId) {
		this.gate.requireVisible(user, schoolId);
	}

	// --- school-local time ----------------------------------------------------------------------

	/** The zone of a campus (when it has its own), else of the school. */
	ZoneId zone(UUID schoolId, UUID campusId) {
		String name = this.jdbc.sql("""
				select coalesce(c.timezone, s.timezone) from schools s left join campuses c on c.id = :campus and c.school_id = s.id
				where s.id = :school""")
			.param("school", schoolId)
			.param("campus", campusId)
			.query(String.class)
			.optional()
			.orElse("UTC");
		return zoneOf(name);
	}

	static ZoneId zoneOf(String name) {
		try {
			return ZoneId.of(name);
		}
		catch (DateTimeException | NullPointerException ex) {
			return ZoneId.of("UTC");
		}
	}

	LocalDate today(ZoneId zone) {
		return LocalDate.ofInstant(this.clock.instant(), zone);
	}

}
