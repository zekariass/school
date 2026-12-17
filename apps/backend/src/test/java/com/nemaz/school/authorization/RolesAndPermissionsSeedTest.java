package com.nemaz.school.authorization;

import java.util.List;
import java.util.Map;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.security.Permissions;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/** The code-owned seed (R__40_roles_permissions.sql) agrees with common.security.Permissions. */
@IntegrationTest
class RolesAndPermissionsSeedTest {

	@Autowired
	JdbcTemplate jdbc;

	@Test
	void seededPermissionsAreExactlyThePermissionConstants() {
		assertThat(this.jdbc.queryForList("select code from permissions", String.class))
			.containsExactlyInAnyOrderElementsOf(Permissions.ALL);
	}

	@Test
	void systemRolesHaveTheirScopeLevels() {
		Map<String, String> levels = new java.util.HashMap<>();
		this.jdbc.query("select code, scope_level from roles where is_system",
				(rs) -> { levels.put(rs.getString(1), rs.getString(2)); });
		assertThat(levels).containsAllEntriesOf(Map.of("PLATFORM_ADMIN", "PLATFORM", "COUNTRY_ADMIN", "COUNTRY",
				"ORGANIZATION_ADMIN", "ORGANIZATION", "SCHOOL_ADMIN", "SCHOOL", "CAMPUS_ADMIN", "CAMPUS", "SCHOOL_STAFF",
				"SCHOOL", "PLATFORM_MODERATOR", "PLATFORM", "SUPPORT_AGENT", "PLATFORM", "SAFEGUARDING_LEAD", "SCHOOL",
				"PLATFORM_SAFEGUARDING_LEAD", "PLATFORM"));
		// t3 fees (M31a): the two finance roles of a school
		assertThat(levels).containsEntry("SCHOOL_BURSAR", "SCHOOL").containsEntry("SCHOOL_FINANCE_MANAGER", "SCHOOL");
		assertThat(levels).hasSize(12);
	}

	@Test
	void platformAdministratorsHoldEveryPermissionExceptSafeguardingAndNoOtherRoleHoldsPlatformOnlyOnes() {
		// docs/Safeguarding_Rules.md S4.2: only safeguarding leads read incidents, platform administrators included
		assertThat(permissionsOf("PLATFORM_ADMIN")).containsExactlyInAnyOrderElementsOf(Permissions.ALL.stream()
			.filter((p) -> !p.equals(Permissions.SCHOOL_SAFEGUARDING_READ) && !p.equals(Permissions.SCHOOL_SAFEGUARDING_MANAGE))
			.toList());
		for (String role : List.of("COUNTRY_ADMIN", "ORGANIZATION_ADMIN", "SCHOOL_ADMIN", "CAMPUS_ADMIN")) {
			assertThat(permissionsOf(role)).as(role)
				.doesNotContain(Permissions.PLATFORM_FEATURES_MANAGE, Permissions.PLATFORM_SUBSCRIPTIONS_MANAGE,
						Permissions.AUDIT_READ);
		}
		assertThat(permissionsOf("SCHOOL_ADMIN")).containsExactlyInAnyOrder(Permissions.SCHOOL_READ,
				Permissions.SCHOOL_MANAGE, Permissions.SCHOOL_SETTINGS_MANAGE, Permissions.SCHOOL_ACADEMIC_MANAGE,
				Permissions.SCHOOL_STAFF_MANAGE, Permissions.SCHOOL_STUDENTS_MANAGE, Permissions.CLASS_MANAGE,
				Permissions.SCHOOL_IMPORT_MANAGE, Permissions.SCHOOL_GUARDIANS_MANAGE, Permissions.SCHOOL_POLICIES_MANAGE,
				Permissions.SCHOOL_POINTS_MANAGE, Permissions.SCHOOL_POINTS_READ, Permissions.SCHOOL_ATTENDANCE_MANAGE,
				Permissions.SCHOOL_ATTENDANCE_READ, Permissions.SCHOOL_STAFF_ATTENDANCE_MANAGE, Permissions.SCHOOL_STAFF_ATTENDANCE_READ,
				Permissions.SCHOOL_ATTENDANCE_CREDENTIALS_MANAGE,
				Permissions.SCHOOL_FEED_MANAGE, Permissions.SCHOOL_ANNOUNCEMENTS_MANAGE,
			Permissions.SCHOOL_ANNOUNCEMENTS_URGENT, Permissions.SCHOOL_MESSAGING_MODERATE, Permissions.SCHOOL_MESSAGING_REVIEW, Permissions.SCHOOL_CALENDAR_MANAGE,
			Permissions.SCHOOL_MODERATION_MANAGE, Permissions.SCHOOL_PORTFOLIOS_REVIEW, Permissions.SCHOOL_TIMETABLE_MANAGE,
			Permissions.SCHOOL_GRADING_READ, Permissions.SCHOOL_GRADING_MANAGE, Permissions.SCHOOL_CURRICULUM_MANAGE,
			// t1 marklists (M40)
			Permissions.SCHOOL_GRADING_APPROVE,
			// t6 governance (M21a)
			Permissions.SCHOOL_DATA_GOVERNANCE_MANAGE,
			Permissions.SCHOOL_FEES_READ, Permissions.SCHOOL_FEES_MANAGE, Permissions.SCHOOL_FEES_REPORT,
			// t5 library (M19)
			Permissions.SCHOOL_LIBRARY_MANAGE,
			// t2 idcards (M35)
			Permissions.SCHOOL_IDCARDS_MANAGE,
			// t2 lesson planning (M39)
			Permissions.SCHOOL_LESSON_PLANS_READ, Permissions.SCHOOL_LESSON_PLANS_REVIEW, Permissions.SCHOOL_LESSON_PLANS_MANAGE,
			// t1 exams (M42)
			Permissions.SCHOOL_EXAMS_MANAGE,
			// t1 report cards (M41)
			Permissions.SCHOOL_REPORTCARDS_ISSUE, Permissions.SCHOOL_REPORTCARDS_SIGN,
			// t5 school billing (M31)
			Permissions.SCHOOL_PLAN_MANAGE);
		// A campus administrator reads the school and manages the classes of its own campus (M3a), and reads the fee reports of
		// that campus's students (M31d, Database_Design 4.36).
		assertThat(permissionsOf("CAMPUS_ADMIN")).containsExactlyInAnyOrder(Permissions.SCHOOL_READ,
				Permissions.CLASS_MANAGE, Permissions.SCHOOL_FEES_REPORT);
		assertThat(permissionsOf("SCHOOL_STAFF")).containsExactly(Permissions.SCHOOL_READ);
	}

	@Test
	void theFinanceRolesSplitRecordingFromVerifyingAndAdministratorsCannotRecord() {
		// t3 fees (M31a, Database_Design 4.36): two real people for the two-person rules of M31b
		assertThat(permissionsOf("SCHOOL_BURSAR")).containsExactlyInAnyOrder(Permissions.SCHOOL_FEES_READ, Permissions.SCHOOL_FEES_RECORD);
		assertThat(permissionsOf("SCHOOL_FINANCE_MANAGER")).containsExactlyInAnyOrder(Permissions.SCHOOL_FEES_READ,
				Permissions.SCHOOL_FEES_MANAGE, Permissions.SCHOOL_FEES_VERIFY, Permissions.SCHOOL_FEES_VOID, Permissions.SCHOOL_FEES_REPORT);
		for (String role : List.of("COUNTRY_ADMIN", "ORGANIZATION_ADMIN", "SCHOOL_ADMIN", "CAMPUS_ADMIN", "SCHOOL_STAFF")) {
			assertThat(permissionsOf(role)).as(role).doesNotContain(Permissions.SCHOOL_FEES_RECORD, Permissions.SCHOOL_FEES_VERIFY,
					Permissions.SCHOOL_FEES_VOID);
		}
		// nobody who teaches, takes the roll or leads safeguarding holds a fee permission
		for (String role : List.of("SCHOOL_STAFF", "SAFEGUARDING_LEAD", "SUPPORT_AGENT", "PLATFORM_MODERATOR")) {
			assertThat(permissionsOf(role)).as(role).noneMatch((p) -> p.startsWith("school.fees."));
		}
		// the campus administrator has the reports (limited to the campus's students) and nothing else of fees
		assertThat(permissionsOf("CAMPUS_ADMIN").stream().filter((p) -> p.startsWith("school.fees.")))
			.containsExactly(Permissions.SCHOOL_FEES_REPORT);
	}

	@Test
	void theSafeguardingPermissionsBelongToTheLeadRolesOnly() {
		for (String permission : List.of(Permissions.SCHOOL_SAFEGUARDING_READ, Permissions.SCHOOL_SAFEGUARDING_MANAGE)) {
			assertThat(this.jdbc.queryForList("select role_code from role_permissions where permission_code = ?", String.class,
					permission))
				.containsExactlyInAnyOrder("SAFEGUARDING_LEAD", "PLATFORM_SAFEGUARDING_LEAD");
		}
		assertThat(permissionsOf("PLATFORM_MODERATOR")).containsExactlyInAnyOrder(Permissions.PLATFORM_MODERATION_MANAGE,
				Permissions.PLATFORM_USERS_LOCK, Permissions.PLATFORM_USERS_SEARCH, Permissions.PLATFORM_TUTORS_REVIEW);
		assertThat(permissionsOf("SUPPORT_AGENT")).containsExactlyInAnyOrder(Permissions.SCHOOL_READ,
				Permissions.PLATFORM_USERS_SEARCH, Permissions.PLATFORM_SUPPORT_VIEW);
	}

	@Test
	void thePlatformAdministrationPermissionsBelongToPlatformRolesOnly() {
		// M13d: no school, campus, organization or country role ever holds them
		for (String permission : List.of(Permissions.PLATFORM_USERS_SEARCH, Permissions.PLATFORM_SUPPORT_VIEW,
				Permissions.PLATFORM_HEALTH_READ, Permissions.PLATFORM_USERS_LOCK)) {
			assertThat(this.jdbc.queryForList("""
					select rp.role_code from role_permissions rp join roles r on r.code = rp.role_code
					where rp.permission_code = ? and r.is_system and r.scope_level <> 'PLATFORM'""", String.class, permission))
				.as(permission)
				.isEmpty();
		}
		assertThat(this.jdbc.queryForList("select role_code from role_permissions where permission_code = ? and role_code in "
				+ "(select code from roles where is_system)", String.class, Permissions.PLATFORM_HEALTH_READ))
			.containsExactly("PLATFORM_ADMIN");
		assertThat(this.jdbc.queryForList("select role_code from role_permissions where permission_code = ? and role_code in "
				+ "(select code from roles where is_system)", String.class, Permissions.PLATFORM_SUPPORT_VIEW))
			.containsExactlyInAnyOrder("PLATFORM_ADMIN", "SUPPORT_AGENT");
	}

	@Test
	void everyAdministratorWhoCanGrantSchoolAdminHoldsItsPermissions() {
		// No escalation: granting SCHOOL_ADMIN needs every permission of the role at that scope.
		for (String role : List.of("COUNTRY_ADMIN", "ORGANIZATION_ADMIN")) {
			assertThat(permissionsOf(role)).as(role)
				.containsAll(permissionsOf("SCHOOL_ADMIN"));
		}
	}

	private List<String> permissionsOf(String role) {
		return this.jdbc.queryForList("select permission_code from role_permissions where role_code = ?", String.class,
				role);
	}

}
