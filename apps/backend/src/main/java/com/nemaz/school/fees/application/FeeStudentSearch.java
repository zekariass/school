package com.nemaz.school.fees.application;

import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.AccessControl;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.common.security.SchoolGate;
import com.nemaz.school.common.text.PersonNames;
import com.nemaz.school.system.RateLimiter;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The fee staff's student picker. A bursar or finance manager holds no {@code school.students.manage} and is no teacher, so the
 * school's student list is refused to them; yet assigning a structure, adding a discount, filtering invoices and recording a
 * payment at the desk all start from choosing one student. This is the one narrow read for it: students of the school found by
 * name or student number, answering only an id, the display name, the current class names and the campus name (never a date of
 * birth, gender, username, number, contact or guardian). Held by {@code school.fees.read}, {@code .manage} or {@code .record}
 * at the school, or at a campus for the students of that campus only (a campus grant never covers the school); everybody else
 * gets the usual 404 or 403, then 403 {@code fee.feature_disabled}. Rate limited per person, failing closed.
 */
@Service
public class FeeStudentSearch {

	/** What a search may ask per minute and person (a type-ahead is debounced; a script is not). */
	static final int PER_MINUTE = 120;

	private static final List<String> PERMISSIONS = List.of(Permissions.SCHOOL_FEES_READ, Permissions.SCHOOL_FEES_MANAGE,
			Permissions.SCHOOL_FEES_RECORD);

	private final SchoolGate gate;

	private final AccessControl access;

	private final FeeAccess fees;

	private final RateLimiter limiter;

	private final JdbcClient jdbc;

	FeeStudentSearch(SchoolGate gate, AccessControl access, FeeAccess fees, RateLimiter limiter, JdbcClient jdbc) {
		this.gate = gate;
		this.access = access;
		this.fees = fees;
		this.limiter = limiter;
		this.jdbc = jdbc;
	}

	/** A student the fee desk may choose: only what is needed to tell two students of the same name apart. */
	@Schema(name = "FeeStudentChoice", description = "A student found for the fee screens: id, display name, the names of the current classes and the campus name. Nothing else about the child")
	public record Choice(@NotNull UUID id, @NotNull String displayName,
			@Schema(description = "Names of the student's current classes, comma separated; absent when none") String classLabel,
			@Schema(description = "Name of the student's campus; absent when none") String campusLabel) {
	}

	@Transactional(readOnly = true)
	public CursorPage<Choice> search(CurrentUser user, UUID schoolId, String q, boolean includeFormer, String cursor, Integer limit) {
		Set<UUID> campuses = reach(user, schoolId);
		this.limiter.consume("fee-student-search", user.userId().toString(), PER_MINUTE, Duration.ofMinutes(1), "fee.rate_limited",
				RateLimiter.FailureMode.CLOSED);
		int size = Cursors.clampLimit(limit);
		Map<String, Object> params = new HashMap<>();
		params.put("s", schoolId);
		StringBuilder where = new StringBuilder("ss.school_id = :s");
		if (includeFormer) {
			// one row per student: the current enrolment, else the latest
			where.append(" and ss.id = (select s2.id from school_students s2 where s2.school_id = ss.school_id and s2.student_id = ss.student_id"
					+ " order by (s2.status in ('PENDING', 'ACTIVE')) desc, s2.created_at desc, s2.id desc limit 1)");
		}
		else {
			where.append(" and ss.status = 'ACTIVE'");
		}
		if (campuses != null) {
			where.append(" and ss.campus_id in (:campuses)");
			params.put("campuses", campuses);
		}
		String text = (q == null) ? "" : q.strip();
		if (text.length() > 100) {
			throw ApiException.badRequest("fee.student_search_invalid");
		}
		if (!text.isEmpty()) {
			// the folded name key is compared only when the text folds to something: punctuation alone folds to "" and "%%" matches everybody
			String fold = PersonNames.fold(text);
			where.append(" and (u.display_name ilike :q escape '\\' or ss.student_number ilike :q escape '\\'");
			params.put("q", "%" + like(text) + "%");
			if (!fold.isEmpty()) {
				where.append(" or sp.name_fold ilike :fold escape '\\'");
				params.put("fold", "%" + like(fold) + "%");
			}
			where.append(")");
		}
		if (cursor != null && !cursor.isBlank()) {
			List<String> parts = Cursors.decode(cursor, 2);
			where.append(" and (u.display_name, ss.id) > (:cname, :cid)");
			params.put("cname", parts.get(0));
			try {
				params.put("cid", UUID.fromString(parts.get(1)));
			}
			catch (IllegalArgumentException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
		}
		List<Row> rows = this.jdbc.sql("""
				select ss.id as enrollment_id, ss.student_id, u.display_name, ca.name as campus_name,
				       (select string_agg(cl.name, ', ' order by cl.name) from class_students cs
				        join classes cl on cl.id = cs.class_id and cl.school_id = cs.school_id
				        where cs.school_id = ss.school_id and cs.student_id = ss.student_id and cs.status = 'ACTIVE'
				          and cl.status = 'ACTIVE') as class_label
				from school_students ss
				join users u on u.id = ss.student_id
				join student_profiles sp on sp.user_id = ss.student_id
				left join campuses ca on ca.id = ss.campus_id and ca.school_id = ss.school_id
				where """ + " " + where + " order by u.display_name, ss.id limit " + (size + 1))
			.params(params)
			.query((rs, i) -> new Row(Rows.uuid(rs, "enrollment_id"), Rows.uuid(rs, "student_id"), rs.getString("display_name"),
					rs.getString("class_label"), rs.getString("campus_name")))
			.list();
		CursorPage<Row> page = CursorPage.fromOverfetch(rows, size,
				(row) -> Cursors.encode(row.displayName(), row.enrollmentId().toString()));
		return page.map((row) -> new Choice(row.studentId(), row.displayName(), row.classLabel(), row.campusLabel()));
	}

	/**
	 * The caller's reach: {@code null} for the whole school, else the campuses of the school where they hold one of the fee
	 * permissions. 404 or 403 for everybody else, then 403 {@code fee.feature_disabled}.
	 */
	private Set<UUID> reach(CurrentUser user, UUID schoolId) {
		for (String permission : PERMISSIONS) {
			if (this.gate.can(user, schoolId, permission)) {
				this.gate.require(user, schoolId, permission);
				this.fees.requireFeature(schoolId);
				return null;
			}
		}
		Set<UUID> held = new LinkedHashSet<>();
		for (String permission : PERMISSIONS) {
			held.addAll(this.access.accessible(user, permission).campusIds());
		}
		Set<UUID> campuses = held.isEmpty() ? Set.of()
				: new LinkedHashSet<>(this.jdbc.sql("select id from campuses where school_id = :s and id in (:ids)")
					.param("s", schoolId)
					.param("ids", held)
					.query(UUID.class)
					.list());
		if (campuses.isEmpty()) {
			// not a holder anywhere in this school: 404 when the school is not theirs, 403 when it is
			this.gate.require(user, schoolId, Permissions.SCHOOL_FEES_READ);
			throw new AccessDeniedException("Missing " + Permissions.SCHOOL_FEES_READ);
		}
		this.fees.requireFeature(schoolId);
		return campuses;
	}

	private static String like(String text) {
		return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
	}

	private record Row(UUID enrollmentId, UUID studentId, String displayName, String classLabel, String campusLabel) {
	}

}
