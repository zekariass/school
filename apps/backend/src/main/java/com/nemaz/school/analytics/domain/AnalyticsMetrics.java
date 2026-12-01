package com.nemaz.school.analytics.domain;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The release-gate metrics of spec section 133 (D44). A metric is a name, a kind and an optional closed set of dimension codes;
 * what is stored is only a day, a school, the name, the code and two numbers.
 * <ul>
 * <li>{@link Kind#COUNTER}: events that happened on the school-local day; a week is the sum of its days.</li>
 * <li>{@link Kind#GAUGE}: a state on that day (a rolling seven-day distinct count, or a snapshot taken by the nightly job); a
 * week is the value of its last day. Gauges are stored even when zero.</li>
 * </ul>
 * A metric that {@code carriesSum} stores a count (how many were measured) and a sum (total seconds), so a mean is
 * {@code sum / count}. A snapshot is written only for the newest day of a run (it describes the state at run time, so it is
 * never rewritten for past days).
 */
public final class AnalyticsMetrics {

	public enum Kind {

		COUNTER, GAUGE

	}

	/** Which of the two stored numbers a rate reads. */
	public enum Field {

		COUNT, SUM

	}

	/**
	 * @param name the stored name (lower case, dots and underscores)
	 * @param kind how a week is formed
	 * @param carriesSum whether the sum column is used
	 * @param snapshot a state at run time, stored for the newest day only
	 * @param description what the number is, in one sentence
	 */
	public record Metric(String name, Kind kind, boolean carriesSum, boolean snapshot, String description) {
	}

	/** A dimension is an upper-case code of a closed vocabulary (a role, an import type, a sync operation type); never an id. */
	public static final Pattern DIMENSION = Pattern.compile("^[A-Z0-9_]{0,40}$");

	/** The dimension stored when a source value does not fit {@link #DIMENSION}. */
	public static final String OTHER = "OTHER";

	// ---- adoption
	/** Distinct ACTIVE teachers of the school with any write in the seven days ending that day (never their ids). */
	public static final String TEACHERS_ACTIVE = "teachers.active";

	/** ACTIVE teachers on the staff list when the job ran (denominator of the weekly active rate). */
	public static final String TEACHERS_ENROLLED = "teachers.enrolled";

	/** ACTIVE students enrolled when the job ran. */
	public static final String STUDENTS_ENROLLED = "students.enrolled";

	/** Classes created that day. */
	public static final String CLASSES_CREATED = "classes.created";

	/** Roster imports that finished COMPLETED that day, by import type. */
	public static final String IMPORT_COMPLETED = "import.completed";

	/** Roster imports that ended FAILED that day (and were not retried to success), by import type. */
	public static final String IMPORT_FAILED = "import.failed";

	// ---- family engagement
	/** Guardian links requested that day (for a student of the school), by how: INVITE_LINK, PARENT_CODE, ADMIN. */
	public static final String GUARDIAN_LINK_REQUESTED = "guardian.link.requested";

	/** Guardian links verified (completed) that day, by how they were requested. */
	public static final String GUARDIAN_LINK_COMPLETED = "guardian.link.completed";

	/** Announcements published that day, by announcement type. */
	public static final String ANNOUNCEMENT_PUBLISHED = "announcement.published";

	/** Recipients of the announcements published that day, by recipient role. */
	public static final String ANNOUNCEMENT_RECIPIENTS = "announcement.recipients";

	/** Of those, the recipients whose in-app notification exists, by recipient role. */
	public static final String ANNOUNCEMENT_DELIVERED = "announcement.delivered";

	/** Of those, the recipients who have opened the announcement (as of the last run), by recipient role. */
	public static final String ANNOUNCEMENT_READ = "announcement.read";

	// ---- classroom operations
	/** Rolls (one class, date and slot) with at least one mark, for that school-local attendance date. */
	public static final String ATTENDANCE_ROLLS_COMPLETED = "attendance.rolls.completed";

	/**
	 * count = rolls measured, sum = seconds from the roll's first mark to its last mark made within the first hour (capped at
	 * 3,600; a roll sent in one request counts 0). A proxy for "time to take the roll": the system keeps no separate submit time.
	 */
	public static final String ATTENDANCE_COMPLETION_SECONDS = "attendance.completion_seconds";

	/** Offline-sync operations the server APPLIED that day, by operation type. */
	public static final String SYNC_APPLIED = "sync.operations.applied";

	/** Operations recognized as already applied through another path. */
	public static final String SYNC_DUPLICATE = "sync.operations.duplicate";

	/** Operations REJECTED (nothing applied), by operation type. */
	public static final String SYNC_REJECTED = "sync.operations.rejected";

	/** Operations that ended in CONFLICT (nothing overwritten), by operation type. */
	public static final String SYNC_CONFLICT = "sync.operations.conflict";

	// ---- learning
	/** Portfolio items submitted that day. */
	public static final String PORTFOLIO_SUBMITTED = "portfolio.items.submitted";

	/** Portfolio items approved that day. */
	public static final String PORTFOLIO_APPROVED = "portfolio.items.approved";

	/** Distinct students with a portfolio item created in the seven days ending that day (a count only). */
	public static final String PORTFOLIO_PARTICIPATING = "portfolio.participating_students";

	// ---- safety
	/** Reports filed that day against content of the school. */
	public static final String REPORT_RECEIVED = "report.received";

	/** count = cases whose first human response (assign, decision, escalation) happened that day, sum = seconds since the case opened. */
	public static final String REPORT_FIRST_RESPONSE_SECONDS = "report.first_response_seconds";

	/** Moderation cases of the school still OPEN or ASSIGNED when the job ran. */
	public static final String REPORT_BACKLOG = "report.backlog";

	/** Every metric, in documentation order. */
	public static final List<Metric> ALL = List.of(
			new Metric(TEACHERS_ACTIVE, Kind.GAUGE, false, false, "Distinct active teachers with a write in the 7 days ending that day"),
			new Metric(TEACHERS_ENROLLED, Kind.GAUGE, false, true, "Active teachers on the staff list"),
			new Metric(STUDENTS_ENROLLED, Kind.GAUGE, false, true, "Active enrolled students"),
			new Metric(CLASSES_CREATED, Kind.COUNTER, false, false, "Classes created"),
			new Metric(IMPORT_COMPLETED, Kind.COUNTER, false, false, "Roster imports completed, by import type"),
			new Metric(IMPORT_FAILED, Kind.COUNTER, false, false, "Roster imports failed, by import type"),
			new Metric(GUARDIAN_LINK_REQUESTED, Kind.COUNTER, false, false, "Guardian links requested, by how"),
			new Metric(GUARDIAN_LINK_COMPLETED, Kind.COUNTER, false, false, "Guardian links verified, by how"),
			new Metric(ANNOUNCEMENT_PUBLISHED, Kind.COUNTER, false, false, "Announcements published, by type"),
			new Metric(ANNOUNCEMENT_RECIPIENTS, Kind.COUNTER, false, false, "Announcement recipients, by role"),
			new Metric(ANNOUNCEMENT_DELIVERED, Kind.COUNTER, false, false, "Announcement recipients notified, by role"),
			new Metric(ANNOUNCEMENT_READ, Kind.COUNTER, false, false, "Announcement recipients who opened it, by role"),
			new Metric(ATTENDANCE_ROLLS_COMPLETED, Kind.COUNTER, false, false, "Attendance rolls with at least one mark"),
			new Metric(ATTENDANCE_COMPLETION_SECONDS, Kind.COUNTER, true, false, "Seconds from first to last mark of a roll"),
			new Metric(SYNC_APPLIED, Kind.COUNTER, false, false, "Sync operations applied, by operation type"),
			new Metric(SYNC_DUPLICATE, Kind.COUNTER, false, false, "Sync operations already applied elsewhere, by operation type"),
			new Metric(SYNC_REJECTED, Kind.COUNTER, false, false, "Sync operations rejected, by operation type"),
			new Metric(SYNC_CONFLICT, Kind.COUNTER, false, false, "Sync operations in conflict, by operation type"),
			new Metric(PORTFOLIO_SUBMITTED, Kind.COUNTER, false, false, "Portfolio items submitted"),
			new Metric(PORTFOLIO_APPROVED, Kind.COUNTER, false, false, "Portfolio items approved"),
			new Metric(PORTFOLIO_PARTICIPATING, Kind.GAUGE, false, false, "Distinct students with a portfolio item in the 7 days ending that day"),
			new Metric(REPORT_RECEIVED, Kind.COUNTER, false, false, "Reports filed"),
			new Metric(REPORT_FIRST_RESPONSE_SECONDS, Kind.COUNTER, true, false, "Seconds from a case opening to its first human response"),
			new Metric(REPORT_BACKLOG, Kind.GAUGE, false, true, "Moderation cases still open"));

	private static final Map<String, Metric> BY_NAME = byName();

	private AnalyticsMetrics() {
	}

	private static Map<String, Metric> byName() {
		Map<String, Metric> map = new LinkedHashMap<>();
		ALL.forEach((m) -> map.put(m.name(), m));
		return Map.copyOf(map);
	}

	public static Metric get(String name) {
		return BY_NAME.get(name);
	}

	public static boolean known(String name) {
		return BY_NAME.containsKey(name);
	}

	/** Names of the metrics whose week is the value of its last day. */
	public static List<String> gaugeNames() {
		return ALL.stream().filter((m) -> m.kind() == Kind.GAUGE).map(Metric::name).toList();
	}

	/** A dimension that fits the closed vocabulary, else {@link #OTHER}; null and empty mean "no dimension". */
	public static String dimension(String value) {
		if (value == null || value.isEmpty()) {
			return "";
		}
		return DIMENSION.matcher(value).matches() ? value : OTHER;
	}

}
