package com.nemaz.school.authorization;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.nemaz.school.support.Personas.Name;

/**
 * The legend of the personas of {@link AuthorizationMatrixTest}: what each one is (role, scope, school membership). Every persona
 * of {@code Personas.Name} must be described here, or the document test fails: a new persona gets its row in the same change.
 */
final class MatrixPersonas {

	/** Personas that only the moderation and safeguarding cases add (they are made in {@code m13Personas}). */
	static final List<String> EXTRA = List.of("LEAD_A", "LEAD_B", "PLATFORM_MODERATOR", "SUPPORT_AGENT", "PLATFORM_LEAD", "TUTOR", "DIRECTORY_ADULT",
			"TUTORING_OPS", "TUTORING_FINANCE");

	/** name, then {role, scope, membership}. */
	static final Map<String, String[]> LEGEND = new LinkedHashMap<>();

	static {
		put("PLATFORM_ADMIN", "PLATFORM_ADMIN", "platform", "none");
		put("COUNTRY_ADMIN_ET", "COUNTRY_ADMIN", "country ET (the country of schools A and B and of the organization)", "none");
		put("COUNTRY_ADMIN_KE", "COUNTRY_ADMIN", "country KE (school KE only)", "none");
		put("ORG_ADMIN", "ORGANIZATION_ADMIN", "the fixture organization, which owns schools A and B", "none");
		put("SCHOOL_ADMIN_A", "SCHOOL_ADMIN", "school A", "none (a role, not a staff row)");
		put("SCHOOL_ADMIN_B", "SCHOOL_ADMIN", "school B (the other school's administrator)", "none");
		put("CAMPUS_ADMIN_A", "CAMPUS_ADMIN", "campus A of school A", "none");
		put("PLAIN_USER", "none", "none", "none (an active account with no role)");
		put("SUSPENDED_USER", "none", "none", "account SUSPENDED: every call is 401");
		put("TEACHER_LEAD_A", "none", "none", "ACTIVE teacher of school A; LEAD of class 8A");
		put("TEACHER_SUBJECT_A", "none", "none", "ACTIVE teacher of school A; SUBJECT_TEACHER (Mathematics) of class 8A");
		put("TEACHER_OTHER_A", "none", "none", "ACTIVE teacher of school A; LEAD of class 7B (not of 8A)");
		put("STUDENT_A1", "none", "none", "managed student of school A, ACTIVE in class 8A");
		put("STUDENT_A2", "none", "none", "managed student of school A, ACTIVE in class 7B");
		put("STUDENT_FORMER_A", "none", "none", "managed student of school A whose class 8A row is FORMER (left)");
		put("STUDENT_B1", "none", "none", "managed student of school B, ACTIVE in class 9B");
		put("GUARDIAN_A1", "none", "none", "guardian of A1: link ACTIVE, not custody-restricted");
		put("GUARDIAN_PENDING_A1", "none", "none", "guardian of A1: link PENDING (not verified)");
		put("GUARDIAN_RESTRICTED_A1", "none", "none", "guardian of A1: link ACTIVE but custody-restricted");
		put("GUARDIAN_REVOKED_A1", "none", "none", "guardian of A1: link REVOKED");
		put("GUARDIAN_OF_A2", "none", "none", "guardian of A2: link ACTIVE (a guardian of another child of the same school)");
		put("UNRELATED_ADULT", "none", "none", "active account, no role, no link to any child");
		put("LEAD_A", "SAFEGUARDING_LEAD", "school A", "ACTIVE support staff of school A (moderation cases only)");
		put("LEAD_B", "SAFEGUARDING_LEAD", "school B", "ACTIVE support staff of school B (moderation cases only)");
		put("PLATFORM_MODERATOR", "PLATFORM_MODERATOR", "platform", "none (moderation cases only)");
		put("SUPPORT_AGENT", "SUPPORT_AGENT", "platform", "none (moderation cases only)");
		put("PLATFORM_LEAD", "PLATFORM_SAFEGUARDING_LEAD", "platform", "none (moderation cases only)");
		put("TUTOR", "none", "none", "an adult with a tutor profile, not yet verified (tutor cases only)");
		put("DIRECTORY_ADULT", "none", "none", "a verified adult for the tutor directory: verified phone, date of birth 40 years ago, no link to a child (tutor directory cases only)");
		put("TUTORING_OPS", "a test role with platform.tutoring.manage only", "platform", "none (moderation and marketplace cases only)");
		put("TUTORING_FINANCE", "a test role with platform.tutoring.finance only", "platform", "none (moderation and marketplace cases only)");
	}

	private MatrixPersonas() {
	}

	private static void put(String name, String role, String scope, String membership) {
		LEGEND.put(name, new String[] { role, scope, membership });
	}

	/** Every persona the matrix can use, in a stable order: the fixture's, then the extra ones. */
	static List<String> all() {
		List<String> names = new ArrayList<>();
		for (Name name : Name.values()) {
			names.add(name.name());
		}
		names.addAll(EXTRA);
		return names;
	}

}
