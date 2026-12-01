package com.nemaz.school.platformadmin.application;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;

import com.nemaz.school.common.security.Masking;
import com.nemaz.school.platformadmin.application.SupportModels.SupportAccount;
import com.nemaz.school.platformadmin.application.SupportModels.SupportAuditEvent;
import com.nemaz.school.platformadmin.application.SupportModels.SupportDelivery;
import com.nemaz.school.platformadmin.application.SupportModels.SupportDevice;
import com.nemaz.school.platformadmin.application.SupportModels.SupportGuardianMembership;
import com.nemaz.school.platformadmin.application.SupportModels.SupportLinkCount;
import com.nemaz.school.platformadmin.application.SupportModels.SupportLockState;
import com.nemaz.school.platformadmin.application.SupportModels.SupportOtherRole;
import com.nemaz.school.platformadmin.application.SupportModels.SupportSchoolMembership;
import com.nemaz.school.platformadmin.application.SupportModels.SupportStaffMembership;
import com.nemaz.school.platformadmin.application.SupportModels.SupportStudentMembership;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The SQL behind the support view: every column that can leave the platform through it is named here, and nothing else is
 * read. Phone and email are masked as soon as they are read; a guardian's children are read only as ids to count them and
 * never leave this class; audit rows are read without ip, user agent, changes and metadata; notifications without title, body
 * and data; sessions without token hashes, family ids, addresses and user agents; push devices without tokens.
 */
@Component
class SupportAccountQueries {

	/** Recent activity: at most this many audit rows of at most {@link #AUDIT_WINDOW}. */
	static final int AUDIT_LIMIT = 50;

	static final Duration AUDIT_WINDOW = Duration.ofDays(30);

	static final int DELIVERY_LIMIT = 50;

	static final int DEVICE_LIMIT = 20;

	/** A provider's failure kind (e.g. {@code DeviceNotRegistered}); anything else (a sentence, a number) is not shown. */
	private static final Pattern FAILURE_CODE = Pattern.compile("^[A-Za-z][A-Za-z0-9_.-]{0,63}$");

	private final JdbcClient jdbc;

	SupportAccountQueries(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	SupportAccount account(UUID userId) {
		return this.jdbc.sql("""
				select id, display_name, status, account_type, created_at, last_login_at, phone_e164, email,
				       preferred_language_code, home_country_code
				from users where id = :u""")
			.param("u", userId)
			.query((rs, i) -> new SupportAccount(rs.getObject("id", UUID.class), rs.getString("display_name"),
					rs.getString("status"), rs.getString("account_type"), rs.getTimestamp("created_at").toInstant(),
					instant(rs.getTimestamp("last_login_at")), Masking.phone(rs.getString("phone_e164")),
					Masking.email(rs.getString("email")), rs.getString("preferred_language_code"),
					trim(rs.getString("home_country_code"))))
			.single();
	}

	/** Per school: role codes, the staff and student records, and a guardian's links as counts. Sorted by school name. */
	List<SupportSchoolMembership> memberships(UUID userId) {
		Map<UUID, List<String>> roles = new HashMap<>();
		Map<UUID, SupportStaffMembership> staff = new HashMap<>();
		Map<UUID, SupportStudentMembership> student = new HashMap<>();
		Map<UUID, Map<String, Integer>> linkCounts = new HashMap<>();
		Map<UUID, Set<UUID>> children = new HashMap<>();
		Set<UUID> schools = new HashSet<>();

		this.jdbc.sql("""
				select ra.role_code, coalesce(ra.school_id, c.school_id) as school_id
				from role_assignments ra left join campuses c on c.id = ra.campus_id
				where ra.user_id = :u and ra.status = 'ACTIVE' and ra.scope_type in ('SCHOOL', 'CAMPUS')""")
			.param("u", userId)
			.query((rs) -> {
				UUID school = rs.getObject("school_id", UUID.class);
				schools.add(school);
				List<String> codes = roles.computeIfAbsent(school, (k) -> new ArrayList<>());
				if (!codes.contains(rs.getString("role_code"))) {
					codes.add(rs.getString("role_code"));
				}
			});
		// the most recent staff record per school (a person may have left and come back)
		this.jdbc.sql("""
				select distinct on (school_id) school_id, staff_type, status from school_staff where user_id = :u
				order by school_id, created_at desc""")
			.param("u", userId)
			.query((rs) -> {
				UUID school = rs.getObject("school_id", UUID.class);
				schools.add(school);
				staff.put(school, new SupportStaffMembership(rs.getString("staff_type"), rs.getString("status")));
			});
		this.jdbc.sql("""
				select distinct on (school_id) school_id, status from school_students where student_id = :u
				order by school_id, created_at desc""")
			.param("u", userId)
			.query((rs) -> {
				UUID school = rs.getObject("school_id", UUID.class);
				schools.add(school);
				student.put(school, new SupportStudentMembership(rs.getString("status")));
			});
		// a guardian's links, grouped under the child's current school (null when the child has none); the child's id is only
		// counted here and never leaves this method
		this.jdbc.sql("""
				select sg.student_id, sg.status, cur.school_id
				from student_guardians sg
				left join lateral (select ss.school_id from school_students ss
				                   where ss.student_id = sg.student_id and ss.status in ('ACTIVE', 'PENDING')
				                   order by ss.created_at desc limit 1) cur on true
				where sg.guardian_id = :u""")
			.param("u", userId)
			.query((rs) -> {
				UUID school = rs.getObject("school_id", UUID.class);
				if (school != null) {
					schools.add(school);
				}
				linkCounts.computeIfAbsent(school, (k) -> new TreeMap<>()).merge(rs.getString("status"), 1, Integer::sum);
				children.computeIfAbsent(school, (k) -> new HashSet<>()).add(rs.getObject("student_id", UUID.class));
			});

		Map<UUID, String> names = schoolNames(schools);
		List<SupportSchoolMembership> result = new ArrayList<>();
		for (UUID school : schools) {
			result.add(new SupportSchoolMembership(school, names.get(school), roles.getOrDefault(school, List.of()),
					staff.get(school), student.get(school), guardian(linkCounts.get(school), children.get(school))));
		}
		result.sort((a, b) -> String.valueOf(a.schoolName()).compareToIgnoreCase(String.valueOf(b.schoolName())));
		if (linkCounts.containsKey(null)) {
			// links to children who have no current school
			result.add(new SupportSchoolMembership(null, null, List.of(), null, null,
					guardian(linkCounts.get(null), children.get(null))));
		}
		return result;
	}

	/** Roles held above a school that are not platform staff (an organization): code and level, no ids. */
	List<SupportOtherRole> otherRoles(UUID userId) {
		return this.jdbc.sql("""
				select distinct role_code, scope_type from role_assignments
				where user_id = :u and status = 'ACTIVE' and scope_type = 'ORGANIZATION' order by role_code""")
			.param("u", userId)
			.query((rs, i) -> new SupportOtherRole(rs.getString("role_code"), rs.getString("scope_type")))
			.list();
	}

	/** Active sessions (one per token family, newest activity first) with their push device, then push devices without one. */
	List<SupportDevice> devices(UUID userId, Instant now) {
		record Push(UUID family, String platform, String appVersion, Instant createdAt, Instant lastSeenAt) {
		}
		List<Push> pushes = this.jdbc.sql("""
				select session_family_id, platform, app_version, created_at, last_seen_at from push_devices
				where user_id = :u and revoked_at is null order by created_at desc""")
			.param("u", userId)
			.query((rs, i) -> new Push(rs.getObject("session_family_id", UUID.class), rs.getString("platform"),
					rs.getString("app_version"), rs.getTimestamp("created_at").toInstant(),
					instant(rs.getTimestamp("last_seen_at"))))
			.list();
		Map<UUID, Push> byFamily = new LinkedHashMap<>();
		for (Push push : pushes) {
			if (push.family() != null) {
				byFamily.putIfAbsent(push.family(), push);
			}
		}
		List<SupportDevice> result = new ArrayList<>();
		Set<UUID> shown = new HashSet<>();
		this.jdbc.sql("""
				select a.token_family_id, a.auth_method, a.created_at, a.last_seen_at, a.expires_at,
				       (select min(f.created_at) from auth_sessions f where f.token_family_id = a.token_family_id) as started_at
				from auth_sessions a
				where a.user_id = :u and a.revoked_at is null and a.expires_at > :now
				order by coalesce(a.last_seen_at, a.created_at) desc limit :limit""")
			.param("u", userId)
			.param("now", Timestamp.from(now))
			.param("limit", DEVICE_LIMIT)
			.query((rs) -> {
				UUID family = rs.getObject("token_family_id", UUID.class);
				shown.add(family);
				Push push = byFamily.get(family);
				Instant lastSeen = instant(rs.getTimestamp("last_seen_at"));
				result.add(new SupportDevice(true, instant(rs.getTimestamp("started_at")),
						(lastSeen != null) ? lastSeen : rs.getTimestamp("created_at").toInstant(),
						rs.getTimestamp("expires_at").toInstant(), rs.getString("auth_method"),
						(push != null) ? push.platform() : null, (push != null) ? push.appVersion() : null, push != null));
			});
		for (Push push : pushes) {
			if (result.size() >= DEVICE_LIMIT) {
				break;
			}
			if (push.family() == null || !shown.contains(push.family())) {
				result.add(new SupportDevice(false, push.createdAt(), push.lastSeenAt(), null, null, push.platform(),
						push.appVersion(), true));
			}
		}
		return result;
	}

	/**
	 * The latest audit rows where the account acted or was the target, of the last 30 days: action, outcome, school and the
	 * relation only. Safeguarding and support actions are not shown to support (decision 2 of the rule book: incidents are for
	 * leads; who else looked at the account is for platform administrators).
	 */
	List<SupportAuditEvent> recentActivity(UUID userId, Instant now) {
		return this.jdbc.sql("""
				select occurred_at, action, outcome, school_id, (actor_user_id is not distinct from :u) as as_actor
				from audit_logs
				where occurred_at >= :since and (actor_user_id = :u or target_id = :u)
				  and action not like 'safeguarding.%' and action not like 'support.%'
				order by occurred_at desc, id desc limit :limit""")
			.param("u", userId)
			.param("since", Timestamp.from(now.minus(AUDIT_WINDOW)))
			.param("limit", AUDIT_LIMIT)
			.query((rs, i) -> new SupportAuditEvent(rs.getTimestamp("occurred_at").toInstant(), rs.getString("action"),
					rs.getString("outcome"), rs.getObject("school_id", UUID.class),
					rs.getBoolean("as_actor") ? "ACTOR" : "TARGET"))
			.list();
	}

	/** The latest deliveries of notifications to the account: type, channel, status and times. */
	List<SupportDelivery> deliveries(UUID userId) {
		return this.jdbc.sql("""
				select n.type_code, d.channel, d.status, d.suppressed_reason, d.last_error, n.created_at, d.sent_at
				from notification_deliveries d join notifications n on n.id = d.notification_id
				where n.user_id = :u order by d.queued_at desc, d.id desc limit :limit""")
			.param("u", userId)
			.param("limit", DELIVERY_LIMIT)
			.query((rs, i) -> new SupportDelivery(rs.getString("type_code"), rs.getString("channel"), rs.getString("status"),
					rs.getTimestamp("created_at").toInstant(), instant(rs.getTimestamp("sent_at")),
					failureCode(rs.getString("status"), rs.getString("suppressed_reason"), rs.getString("last_error"))))
			.list();
	}

	SupportLockState lockState(UUID userId, String accountStatus) {
		return this.jdbc.sql("""
				select action, reason_code, occurred_at from account_lock_actions where user_id = :u
				order by occurred_at desc, id desc limit 1""")
			.param("u", userId)
			.query((rs, i) -> new SupportLockState("LOCKED".equals(accountStatus), rs.getString("action"),
					rs.getString("reason_code"), rs.getTimestamp("occurred_at").toInstant()))
			.optional()
			.orElse(new SupportLockState("LOCKED".equals(accountStatus), null, null, null));
	}

	/**
	 * A suppressed delivery shows its reason (QUIET_HOURS, PREFERENCE, NO_DEVICE, BLOCKED); a failed one the kind of the
	 * provider's error (the part before the first colon), only when it looks like a code.
	 */
	static String failureCode(String status, String suppressedReason, String lastError) {
		if ("SUPPRESSED".equals(status)) {
			return suppressedReason;
		}
		if (!"FAILED".equals(status) || lastError == null) {
			return null;
		}
		String kind = lastError.split(":", 2)[0].trim();
		return FAILURE_CODE.matcher(kind).matches() ? kind : "OTHER";
	}

	private Map<UUID, String> schoolNames(Set<UUID> ids) {
		Map<UUID, String> names = new HashMap<>();
		if (ids.isEmpty()) {
			return names;
		}
		this.jdbc.sql("select id, name from schools where id in (:ids)")
			.param("ids", List.copyOf(ids))
			.query((rs) -> {
				names.put(rs.getObject("id", UUID.class), rs.getString("name"));
			});
		return names;
	}

	private static SupportGuardianMembership guardian(Map<String, Integer> counts, Set<UUID> linkedChildren) {
		if (counts == null) {
			return null;
		}
		List<SupportLinkCount> links = new ArrayList<>();
		counts.forEach((status, count) -> links.add(new SupportLinkCount(status, count)));
		return new SupportGuardianMembership((linkedChildren != null) ? linkedChildren.size() : 0, links);
	}

	private static Instant instant(Timestamp value) {
		return (value != null) ? value.toInstant() : null;
	}

	private static String trim(String value) {
		return (value != null) ? value.trim() : null;
	}

}
