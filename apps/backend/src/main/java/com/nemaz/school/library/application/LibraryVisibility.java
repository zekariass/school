package com.nemaz.school.library.application;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.academic.ClassAccess;
import com.nemaz.school.academic.SqlFragment;
import com.nemaz.school.common.security.AccessControl;
import com.nemaz.school.common.security.AccessibleScopes;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.library.application.LibraryRows.ResourceRow;
import com.nemaz.school.tenancy.FeatureService;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The one SQL definition of "may this user read this library resource", used by every list, the single reads, the collections, the
 * media policy, the curriculum policy and the moderation reporter check, so that they cannot disagree (spec section 100: nothing
 * is filtered on the client; R-06: any matching rule grants access). A resource is readable by:
 * <ul>
 * <li>its <b>creator</b>, in any state short of deleted (a resource a moderation case hid is readable by its creator only);</li>
 * <li>a <b>library manager</b> ({@code school.library.manage} covering its school) in any state short of deleted or hidden by a
 * moderation case;</li>
 * <li>anybody a rule of a <b>PUBLISHED</b> resource that no case hid reaches. {@code PUBLIC}: a person with the role anywhere on
 * the platform. {@code SCHOOL}: the role in the rule's school. {@code GRADE_LEVEL} and {@code CLASS}: the role in a non-archived
 * class of that grade or that class, which the user may also view through {@link ClassAccess#visibleClasses}. {@code USER}: that
 * person. Roles are STUDENT (an ACTIVE student), TEACHER (ACTIVE school staff, or in a class an ACTIVE class teacher or its
 * manager) and GUARDIAN (an ACTIVE, not custody-restricted link with {@code can_view_academics} to an ACTIVE student, of the
 * school or the class). No rules: nobody else.</li>
 * </ul>
 * Everything is read live, so a revoked guardian, a student who left the class or a teacher who was removed loses access at once.
 * The {@code library} feature of the resource's school must be on: callers that handle one school check it first, the cross-school
 * public list filters the schools, and {@link #find} / {@link #canRead} do it for single reads.
 */
@Component
@Transactional(readOnly = true)
class LibraryVisibility {

	static final String FEATURE = "library";

	private final ClassAccess classes;

	private final AccessControl access;

	private final FeatureService features;

	private final JdbcClient jdbc;

	LibraryVisibility(ClassAccess classes, AccessControl access, FeatureService features, JdbcClient jdbc) {
		this.classes = classes;
		this.access = access;
		this.features = features;
		this.jdbc = jdbc;
	}

	boolean featureEnabled(UUID schoolId) {
		return this.features.isEnabled(FEATURE, schoolId);
	}

	/** True for the (not deleted) resources of {@code a} that the user may read. */
	SqlFragment visible(CurrentUser user, String a) {
		Map<String, Object> params = new HashMap<>();
		params.put("lv_user", user.userId());
		SqlFragment inClass = this.classes.visibleClasses(user, "lv_c");
		SqlFragment managesClass = this.classes.manageableClasses(user, "lv_c");
		params.putAll(inClass.params());
		params.putAll(managesClass.params());
		SqlFragment manager = managerOf(user, a + ".school_id");
		params.putAll(manager.params());
		String roleAnywhere = roles("lv_r.audience_roles", null);
		String roleInSchool = roles("lv_r.audience_roles", "lv_r.school_id");
		String classRole = "(('STUDENT' = any(lv_r.audience_roles) and exists (select 1 from class_students lv_cs where lv_cs.class_id = lv_c.id"
				+ " and lv_cs.student_id = :lv_user and lv_cs.status = 'ACTIVE'))"
				+ " or ('TEACHER' = any(lv_r.audience_roles) and (exists (select 1 from class_teachers lv_ct where lv_ct.class_id = lv_c.id"
				+ " and lv_ct.teacher_id = :lv_user and lv_ct.status = 'ACTIVE') or (" + managesClass.sql() + ")))"
				+ " or ('GUARDIAN' = any(lv_r.audience_roles) and exists (select 1 from class_students lv_gcs"
				+ " join student_guardians lv_gsg on lv_gsg.student_id = lv_gcs.student_id where lv_gcs.class_id = lv_c.id"
				+ " and lv_gcs.status = 'ACTIVE' and lv_gsg.guardian_id = :lv_user and lv_gsg.status = 'ACTIVE'"
				+ " and not lv_gsg.custody_restricted and lv_gsg.can_view_academics)))";
		String rule = "((lv_r.rule_type = 'USER' and lv_r.user_id = :lv_user)"
				+ " or (lv_r.rule_type = 'PUBLIC' and " + roleAnywhere + ")"
				+ " or (lv_r.rule_type = 'SCHOOL' and " + roleInSchool + ")"
				+ " or (lv_r.rule_type in ('GRADE_LEVEL', 'CLASS') and exists (select 1 from classes lv_c"
				+ " where lv_c.school_id = lv_r.school_id and lv_c.status <> 'ARCHIVED'"
				+ " and (lv_r.class_id = lv_c.id or lv_c.grade_level_id = lv_r.grade_level_id) and (" + inClass.sql() + ")"
				+ " and " + classRole + ")))";
		String sql = a + ".deleted_at is null and (" + a + ".created_by = :lv_user or (" + a + ".moderation_hidden_at is null and ("
				+ manager.sql() + " or (" + a + ".status = 'PUBLISHED' and exists (select 1 from resource_access_rules lv_r"
				+ " where lv_r.resource_id = " + a + ".id and " + rule + ")))))";
		return new SqlFragment(sql, params);
	}

	/** The role test of a rule: {@code schoolExpr} null means the role anywhere (a PUBLIC rule). */
	private static String roles(String rolesExpr, String schoolExpr) {
		String student = " and lv_ss.school_id = " + schoolExpr;
		String staff = " and lv_st.school_id = " + schoolExpr;
		String guardian = " and lv_gs.school_id = " + schoolExpr;
		return "(('STUDENT' = any(" + rolesExpr + ") and exists (select 1 from school_students lv_ss where lv_ss.student_id = :lv_user"
				+ " and lv_ss.status = 'ACTIVE'" + ((schoolExpr != null) ? student : "") + "))"
				+ " or ('TEACHER' = any(" + rolesExpr + ") and exists (select 1 from school_staff lv_st where lv_st.user_id = :lv_user"
				+ " and lv_st.status = 'ACTIVE'" + ((schoolExpr != null) ? staff : "") + "))"
				+ " or ('GUARDIAN' = any(" + rolesExpr + ") and exists (select 1 from student_guardians lv_sg join school_students lv_gs"
				+ " on lv_gs.student_id = lv_sg.student_id and lv_gs.status = 'ACTIVE' where lv_sg.guardian_id = :lv_user"
				+ " and lv_sg.status = 'ACTIVE' and not lv_sg.custody_restricted and lv_sg.can_view_academics"
				+ ((schoolExpr != null) ? guardian : "") + ")))";
	}

	/** True for the schools (column {@code schoolExpr}) whose library the user manages. */
	SqlFragment managerOf(CurrentUser user, String schoolExpr) {
		return holders(user, schoolExpr, Permissions.SCHOOL_LIBRARY_MANAGE, "lv");
	}

	/** True for the schools (column {@code schoolExpr}) where the user holds {@code permission}; parameters are prefixed. */
	private SqlFragment holders(CurrentUser user, String schoolExpr, String permission, String prefix) {
		AccessibleScopes managed = this.access.accessible(user, permission);
		if (managed.platform()) {
			return SqlFragment.always();
		}
		Map<String, Object> params = new HashMap<>();
		List<String> any = new ArrayList<>();
		if (!managed.schoolIds().isEmpty()) {
			any.add(schoolExpr + " in (:" + prefix + "_schools)");
			params.put(prefix + "_schools", managed.schoolIds());
		}
		if (!managed.organizationIds().isEmpty()) {
			any.add(schoolExpr + " in (select " + prefix + "_o.id from schools " + prefix + "_o where " + prefix
					+ "_o.organization_id in (:" + prefix + "_orgs))");
			params.put(prefix + "_orgs", managed.organizationIds());
		}
		if (!managed.countryCodes().isEmpty()) {
			any.add(schoolExpr + " in (select " + prefix + "_k.id from schools " + prefix + "_k where " + prefix
					+ "_k.country_code in (:" + prefix + "_countries))");
			params.put(prefix + "_countries", managed.countryCodes());
		}
		return any.isEmpty() ? SqlFragment.never() : new SqlFragment("(" + String.join(" or ", any) + ")", params);
	}

	/**
	 * True for the schools (column {@code schoolExpr}) the user belongs to as ACTIVE student or staff, as the guardian of an ACTIVE
	 * student, or can see as an administrator ({@code school.read}) or manage the library of: whoever may ask for the school's
	 * library at all. Seeing the library is not reading its resources: that is the one predicate.
	 */
	SqlFragment schoolMember(CurrentUser user, String schoolExpr) {
		SqlFragment manager = managerOf(user, schoolExpr);
		SqlFragment reader = holders(user, schoolExpr, Permissions.SCHOOL_READ, "lr");
		Map<String, Object> params = new HashMap<>(manager.params());
		params.putAll(reader.params());
		params.put("lm_user", user.userId());
		String sql = "(exists (select 1 from school_students lm_ss where lm_ss.school_id = " + schoolExpr
				+ " and lm_ss.student_id = :lm_user and lm_ss.status = 'ACTIVE')"
				+ " or exists (select 1 from school_staff lm_st where lm_st.school_id = " + schoolExpr
				+ " and lm_st.user_id = :lm_user and lm_st.status = 'ACTIVE')"
				+ " or exists (select 1 from student_guardians lm_sg join school_students lm_gs on lm_gs.student_id = lm_sg.student_id"
				+ " and lm_gs.status = 'ACTIVE' where lm_sg.guardian_id = :lm_user and lm_sg.status = 'ACTIVE'"
				+ " and not lm_sg.custody_restricted and lm_sg.can_view_academics and lm_gs.school_id = " + schoolExpr + ")"
				+ " or " + manager.sql() + " or " + reader.sql() + ")";
		return new SqlFragment(sql, params);
	}

	boolean isMember(CurrentUser user, UUID schoolId) {
		SqlFragment member = schoolMember(user, ":lm_school");
		return this.jdbc.sql("select exists (select 1 from schools lm_sc where lm_sc.id = :lm_school and " + member.sql() + ")")
			.param("lm_school", schoolId)
			.params(member.params())
			.query(Boolean.class)
			.single();
	}

	/** The row whatever its state, even deleted (for the moderation and media paths); callers authorize. */
	Optional<ResourceRow> raw(UUID resourceId) {
		return this.jdbc.sql("select " + LibraryRows.COLUMNS + " from library_resources r where r.id = :id")
			.param("id", resourceId)
			.query(LibraryRows::resource)
			.optional();
	}

	/** The resource if the user may read it and its school has the library on, else empty (one answer for every reason). */
	Optional<ResourceRow> find(CurrentUser user, UUID resourceId) {
		Optional<ResourceRow> row = raw(resourceId).filter((r) -> featureEnabled(r.schoolId()));
		if (row.isEmpty()) {
			return row;
		}
		SqlFragment visible = visible(user, "r");
		boolean allowed = this.jdbc.sql("select exists (select 1 from library_resources r where r.id = :lv_id and " + visible.sql() + ")")
			.param("lv_id", resourceId)
			.params(visible.params())
			.query(Boolean.class)
			.single();
		return allowed ? row : Optional.empty();
	}

	boolean canRead(CurrentUser user, UUID resourceId) {
		return find(user, resourceId).isPresent();
	}

}
