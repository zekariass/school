package com.nemaz.school.tutoring.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The home tutorials in data governance (M48, M21a rules), called by {@link TutoringDataSubject}.
 * <ul>
 * <li><b>Export to the requesting adult:</b> their own requests (the tutor, the area, the times, the state, the requirements text they wrote)
 * and, while it can still be read (ACCEPTED, inside the retention window and the learner still usable: the same rules as a read, audited with the role
 * EXPORT), the address they gave: it is their own data and nobody else receives it. Without the key the export says only that an address is stored.</li>
 * <li><b>Export to a tutor:</b> the requests addressed to them as ids, state, area and times only. <b>Never</b> the family, the learner, the
 * requirements text or the address: those are the family's data, which the tutor may read through the screens while the arrangement is
 * on and which are not theirs to carry away.</li>
 * <li><b>Erasure</b> deletes every request the person made, every request addressed to them as a tutor and (through the learner's foreign
 * key) every request for a learner that is erased, the sealed address and the times with them. Nothing is kept: a home tutorial has no
 * money record.</li>
 * </ul>
 */
@Component
class HomeRequestData {

	private final JdbcClient jdbc;

	private final HomeAddressCipher cipher;

	private final SettingsService settings;

	private final LearnerService learners;

	private final AuditLog audit;

	private final Clock clock;

	HomeRequestData(JdbcClient jdbc, HomeAddressCipher cipher, SettingsService settings, LearnerService learners, AuditLog audit, Clock clock) {
		this.jdbc = jdbc;
		this.cipher = cipher;
		this.settings = settings;
		this.learners = learners;
		this.audit = audit;
		this.clock = clock;
	}

	/** The person's requests as the family, as export rows (empty when there are none). */
	List<Map<String, Object>> exportAsFamily(UUID userId) {
		int days = this.settings.getInt(HomeRequestService.RETENTION_DAYS, SettingScope.platform()).orElse(30);
		Instant now = this.clock.instant();
		return this.jdbc.sql("""
				select id, tutor_id, learner_id, area_id, time_zone, requirements, status, reason_code, closed_by, created_at, last_lesson_end_at, address_envelope
				  from tutoring_home_requests where requested_by = :u order by created_at, id""")
			.param("u", userId)
			.query((rs, i) -> {
				UUID id = Rows.uuid(rs, "id");
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("id", id.toString());
				row.put("tutorId", Rows.uuid(rs, "tutor_id").toString());
				row.put("learnerId", Rows.uuid(rs, "learner_id").toString());
				row.put("areaId", Rows.uuid(rs, "area_id").toString());
				row.put("timeZone", rs.getString("time_zone"));
				row.put("status", rs.getString("status"));
				put(row, "reasonCode", rs.getString("reason_code"));
				put(row, "closedBy", rs.getString("closed_by"));
				put(row, "requirements", rs.getString("requirements"));
				row.put("createdAt", Rows.instant(rs, "created_at").toString());
				row.put("times", times(id));
				String envelope = rs.getString("address_envelope");
				Instant lastEnd = Rows.instant(rs, "last_lesson_end_at");
				if (envelope != null) {
					row.put("addressStored", true);
					// the same rules as a read by the family: ACCEPTED, inside the window and the learner still usable (a linked child's link still holds)
					if ("ACCEPTED".equals(rs.getString("status")) && lastEnd != null && !now.isAfter(lastEnd.plus(Duration.ofDays(days)))
							&& this.learners.usable(userId, Rows.uuid(rs, "learner_id")).isPresent()) {
						try {
							row.put("address", this.cipher.decrypt(envelope, HomeAddressCipher.contextOf(id)));
							// an export reads the address like any other read: audited, ids and the role only
							this.audit.record(AuditEntry.of("tutoring.home_address.read", AuditOutcome.SUCCESS).target(HomeRequestService.SOURCE, id).metadata("role", "EXPORT"));
						}
						catch (RuntimeException ex) {
							// without the key the export says only that an address is stored
						}
					}
				}
				return row;
			})
			.list();
	}

	/** The requests addressed to the person as a tutor: ids, state, area and times, nothing of the family. */
	List<Map<String, Object>> exportAsTutor(UUID userId) {
		return this.jdbc.sql("select id, area_id, time_zone, status, reason_code, closed_by, created_at from tutoring_home_requests where tutor_id = :u order by created_at, id")
			.param("u", userId)
			.query((rs, i) -> {
				UUID id = Rows.uuid(rs, "id");
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("id", id.toString());
				row.put("areaId", Rows.uuid(rs, "area_id").toString());
				row.put("timeZone", rs.getString("time_zone"));
				row.put("status", rs.getString("status"));
				put(row, "reasonCode", rs.getString("reason_code"));
				put(row, "closedBy", rs.getString("closed_by"));
				row.put("createdAt", Rows.instant(rs, "created_at").toString());
				row.put("times", times(id));
				return row;
			})
			.list();
	}

	/** Deletes the person's requests, as the family and as the tutor (the times go with them); how many. */
	int erase(UUID userId) {
		return this.jdbc.sql("delete from tutoring_home_requests where requested_by = :u or tutor_id = :u").param("u", userId).update();
	}

	private List<Map<String, Object>> times(UUID requestId) {
		return this.jdbc.sql("select kind, position, starts_at, duration_minutes from tutoring_home_request_times where request_id = :r order by kind, position")
			.param("r", requestId)
			.query((rs, i) -> {
				Map<String, Object> time = new LinkedHashMap<>();
				time.put("kind", rs.getString("kind"));
				time.put("startsAt", Rows.instant(rs, "starts_at").toString());
				time.put("durationMinutes", rs.getInt("duration_minutes"));
				return time;
			})
			.list();
	}

	private static void put(Map<String, Object> row, String key, Object value) {
		if (value != null) {
			row.put(key, value);
		}
	}

}
