package com.nemaz.school.sync.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportRows;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The offline-sync module's data-subject hook (M21b). {@code sync_operations} is the ledger of what a phone sent while it was
 * offline (attendance marks, point awards, card scans): the operation, its entity, status and times, and for 30 days the payload
 * and the answer ({@link SyncRetention}), which carry the marks and ids of children.
 * <ul>
 * <li><b>Export</b>, the person's own operations as the sender (type, entity kind, status, problem code, device id, times). Never
 * the payload or the answer: they describe other people (the children of a class) and are purged after 30 days anyway.</li>
 * <li><b>Erasure:</b> the sender's rows are deleted (the work they recorded lives in the attendance and points modules, which keep
 * their own rows); the payload and answer of any operation that names the person as the entity or in its text are emptied (the
 * row stays as a status record). Idempotent.</li>
 * </ul>
 */
@Component
class SyncDataSubject implements PersonalDataHook {

	private final JdbcClient jdbc;

	private final Clock clock;

	SyncDataSubject(JdbcClient jdbc, Clock clock) {
		this.jdbc = jdbc;
		this.clock = clock;
	}

	@Override
	public String module() {
		return "sync";
	}

	@Override
	public ExportSection export(DataSubject subject) {
		Map<String, Object> data = new LinkedHashMap<>();
		ExportRows.putIfAny(data, "operations", ExportRows.list(this.jdbc, """
				select operation_type, entity_type, status, problem_code, device_id, client_created_at, recorded_at, received_at
				from sync_operations where user_id = :u order by received_at, id""", "u", subject.userId()));
		return ExportRows.section(module(), data);
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		UUID id = context.subjectUserId();
		boolean any = this.jdbc.sql("delete from sync_operations where user_id = :u and (school_id is null or not (school_id = any(:held)))")
			.param("u", id)
			.param("held", context.heldSchools().toArray(UUID[]::new))
			.update() > 0;
		any |= this.jdbc.sql("""
				update sync_operations set payload = null, payload_purged_at = :now, result = null
				where (entity_id = :u or payload::text like '%' || cast(:u as text) || '%' or result::text like '%' || cast(:u as text) || '%')
				  and (payload is not null or result is not null) and (school_id is null or not (school_id = any(:held)))""")
			.param("u", id)
			.param("now", Timestamp.from(this.clock.instant()))
			.param("held", context.heldSchools().toArray(UUID[]::new))
			.update() > 0;
		boolean held = !context.heldSchools().isEmpty() && this.jdbc.sql(
				"select exists (select 1 from sync_operations where user_id = :u and school_id = any(:held))")
			.param("u", id)
			.param("held", context.heldSchools().toArray(UUID[]::new))
			.query(Boolean.class)
			.single();
		if (held) {
			return any ? ErasureResult.partlyRetained(java.util.Set.of(RetainedReason.LEGAL_HOLD))
					: ErasureResult.retained(java.util.Set.of(RetainedReason.LEGAL_HOLD));
		}
		return any ? ErasureResult.erased() : ErasureResult.nothingHeld();
	}

}
