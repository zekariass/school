package com.nemaz.school.governance.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.SchoolMemberships;
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.governance.IdentityVerification;
import com.nemaz.school.governance.LegalHoldSource;
import com.nemaz.school.governance.LegalHolds;
import io.swagger.v3.oas.annotations.media.Schema;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Legal holds (M21a): placed and lifted by the platform ({@code platform.data_governance.manage}) on any person or school, and by
 * a school ({@code school.data_governance.manage}) on itself or on a person who holds a record in it. A school lifts only its own
 * holds; the platform lifts any. The note is plain text that lives only in {@code legal_holds} (never audited, logged or sent).
 * Placing takes the hold lock exclusively, so it waits for a running purge batch and every later batch sees the hold.
 */
@Service
public class GovernanceLegalHolds implements LegalHolds {

	/** The advisory lock key shared by every purge batch (shared) and every placement (exclusive). */
	static final String LOCK = "governance.legal_holds";

	static final int MAX_NOTE = 500;

	private final JdbcClient jdbc;

	private final SchoolRecords records;

	private final IdentityVerification identity;

	private final SchoolMemberships schools;

	private final AuditLog audit;

	private final Clock clock;

	private final ObjectProvider<LegalHoldSource> sources;

	GovernanceLegalHolds(JdbcClient jdbc, SchoolRecords records, IdentityVerification identity, SchoolMemberships schools,
			AuditLog audit, Clock clock, ObjectProvider<LegalHoldSource> sources) {
		this.jdbc = jdbc;
		this.records = records;
		this.identity = identity;
		this.schools = schools;
		this.audit = audit;
		this.clock = clock;
		this.sources = sources;
	}

	// --- the port ----------------------------------------------------------------------------------------------------------

	@Override
	public Snapshot inForce() {
		this.jdbc.sql("select pg_advisory_xact_lock_shared(hashtextextended(:key, 0))").param("key", LOCK).query().listOfRows();
		Set<UUID> users = new HashSet<>();
		Set<UUID> schoolIds = new HashSet<>();
		this.jdbc.sql("select target_type, target_id from legal_holds where released_at is null").query((rs) -> {
			("USER".equals(rs.getString(1)) ? users : schoolIds).add(rs.getObject(2, UUID.class));
		});
		return new Snapshot(users, schoolIds);
	}

	@Override
	public boolean isUserHeld(UUID userId) {
		boolean held = this.jdbc.sql(
				"select exists (select 1 from legal_holds where target_type = 'USER' and target_id = :id and released_at is null)")
			.param("id", userId)
			.query(Boolean.class)
			.single();
		return held || this.sources.orderedStream().anyMatch((s) -> s.holdsUser(userId));
	}

	/** True when any of the schools is held right now (no lock). */
	boolean anySchoolHeld(Set<UUID> schoolIds) {
		if (schoolIds.isEmpty()) {
			return false;
		}
		return this.jdbc.sql("""
				select exists (select 1 from legal_holds where target_type = 'SCHOOL' and target_id = any(:ids) and released_at is null)""")
			.param("ids", schoolIds.toArray(UUID[]::new))
			.query(Boolean.class)
			.single();
	}

	// --- administration ----------------------------------------------------------------------------------------------------

	public enum TargetType {

		USER, SCHOOL

	}

	public enum ReasonCode {

		LITIGATION, INVESTIGATION, REGULATOR_REQUEST, SAFEGUARDING, OTHER

	}

	/** A hold to place. {@code note}: optional plain text of at most 500 characters, kept only on the hold. */
	public record PlaceRequest(TargetType targetType, UUID targetId, ReasonCode reasonCode, String note) {

		@Override
		public String toString() {
			return "PlaceRequest[targetType=" + this.targetType + ", targetId=" + this.targetId + ", reasonCode=" + this.reasonCode
					+ ", note=<redacted>]";
		}

	}

	@Schema(name = "LegalHold")
	public record Hold(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) TargetType targetType,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID targetId,
			@Schema(description = "the school that placed the hold; absent for a platform hold") UUID placedBySchoolId,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) ReasonCode reasonCode, String note,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID placedBy,
			@Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant placedAt, UUID releasedBy, Instant releasedAt) {

		@Override
		public String toString() {
			return "Hold[id=" + this.id + ", targetType=" + this.targetType + ", note=<redacted>]";
		}

	}

	/** Places a hold for the platform ({@code schoolId} null) or for a school. */
	@Transactional
	public Hold place(CurrentUser actor, UUID schoolId, PlaceRequest request) {
		if (request == null || request.targetType() == null || request.targetId() == null || request.reasonCode() == null) {
			throw ApiException.badRequest("governance.hold_invalid");
		}
		String note = note(request.note());
		switch (request.targetType()) {
			case SCHOOL -> {
				if (schoolId != null && !schoolId.equals(request.targetId())) {
					// a school holds its own data only
					throw ApiException.forbidden("governance.hold_other_school");
				}
				if (!this.schools.schoolExists(request.targetId())) {
					throw ApiException.notFound("school.not_found");
				}
			}
			case USER -> {
				if (!this.identity.isLiveAccount(request.targetId())) {
					throw ApiException.notFound("governance.subject_not_found");
				}
				if (schoolId != null && !this.records.of(request.targetId()).contains(schoolId)) {
					// a school may hold only the people it holds a record of; anybody else looks like nobody
					throw ApiException.notFound("governance.subject_not_found");
				}
			}
		}
		this.jdbc.sql("select pg_advisory_xact_lock(hashtextextended(:key, 0))").param("key", LOCK).query().listOfRows();
		UUID id = this.jdbc.sql("""
				insert into legal_holds (target_type, target_id, school_id, reason_code, note, placed_by, placed_at)
				values (:type, :target, :school, :reason, :note, :actor, :now) returning id""")
			.param("type", request.targetType().name())
			.param("target", request.targetId())
			.param("school", schoolId)
			.param("reason", request.reasonCode().name())
			.param("note", note)
			.param("actor", actor.userId())
			.param("now", Timestamp.from(this.clock.instant()))
			.query(UUID.class)
			.single();
		this.audit.record(AuditEntry.of("governance.legal_hold.place", AuditOutcome.SUCCESS)
			.target("legal_hold", id)
			.school(schoolId)
			.metadata("targetType", request.targetType().name())
			.metadata("targetId", request.targetId().toString())
			.metadata("reasonCode", request.reasonCode().name())
			.metadata("scope", (schoolId != null) ? "SCHOOL" : "PLATFORM"));
		return get(id);
	}

	/** Lifts a hold: a school only its own, the platform any. Lifting twice is 409. */
	@Transactional
	public Hold release(CurrentUser actor, UUID schoolId, UUID holdId) {
		Hold hold = this.jdbc.sql(SELECT + " where id = :id for update")
			.param("id", holdId)
			.query((rs, i) -> hold(rs))
			.optional()
			.filter((h) -> schoolId == null || schoolId.equals(h.placedBySchoolId()))
			.orElseThrow(() -> ApiException.notFound("governance.hold_not_found"));
		if (hold.releasedAt() != null) {
			throw ApiException.conflict("governance.hold_already_released");
		}
		Instant now = this.clock.instant();
		this.jdbc.sql("update legal_holds set released_by = :actor, released_at = :now where id = :id")
			.param("actor", actor.userId())
			.param("now", Timestamp.from(now))
			.param("id", holdId)
			.update();
		this.audit.record(AuditEntry.of("governance.legal_hold.release", AuditOutcome.SUCCESS)
			.target("legal_hold", holdId)
			.school(schoolId)
			.metadata("targetType", hold.targetType().name())
			.metadata("targetId", hold.targetId().toString())
			.metadata("scope", (schoolId != null) ? "SCHOOL" : "PLATFORM"));
		return get(holdId);
	}

	/** The platform's list (every hold) or a school's (the holds it placed), newest first. */
	@Transactional(readOnly = true)
	public CursorPage<Hold> list(UUID schoolId, boolean activeOnly, String cursor, Integer limit) {
		int n = Cursors.clampLimit(limit);
		UUID after = (cursor != null) ? cursorId(cursor) : null;
		List<Hold> rows = this.jdbc.sql(SELECT + " " + """
				 where (cast(:school as uuid) is null or school_id = :school)
				   and (not :active or released_at is null)
				   and (cast(:after as uuid) is null or id < :after)
				 order by id desc limit :n""")
			.param("school", schoolId)
			.param("active", activeOnly)
			.param("after", after)
			.param("n", n + 1)
			.query((rs, i) -> hold(rs))
			.list();
		return CursorPage.fromOverfetch(rows, n, (h) -> Cursors.encode(h.id().toString()));
	}

	private static UUID cursorId(String cursor) {
		try {
			return UUID.fromString(Cursors.decode(cursor, 1).getFirst());
		}
		catch (IllegalArgumentException ex) {
			throw ApiException.badRequest("invalid_cursor");
		}
	}

	private Hold get(UUID id) {
		return this.jdbc.sql(SELECT + " where id = :id").param("id", id).query((rs, i) -> hold(rs)).single();
	}

	private static final String SELECT = """
			select id, target_type, target_id, school_id, reason_code, note, placed_by, placed_at, released_by, released_at
			from legal_holds""";

	private static Hold hold(java.sql.ResultSet rs) throws java.sql.SQLException {
		Timestamp released = rs.getTimestamp("released_at");
		return new Hold(rs.getObject("id", UUID.class), TargetType.valueOf(rs.getString("target_type")),
				rs.getObject("target_id", UUID.class), rs.getObject("school_id", UUID.class),
				ReasonCode.valueOf(rs.getString("reason_code")), rs.getString("note"), rs.getObject("placed_by", UUID.class),
				rs.getTimestamp("placed_at").toInstant(), rs.getObject("released_by", UUID.class),
				(released != null) ? released.toInstant() : null);
	}

	private static String note(String raw) {
		if (raw == null) {
			return null;
		}
		String note = PlainText.clean(raw);
		if (note.isEmpty()) {
			return null;
		}
		if (PlainText.length(note) > MAX_NOTE) {
			throw ApiException.badRequest("governance.note_too_long");
		}
		return note;
	}

}
