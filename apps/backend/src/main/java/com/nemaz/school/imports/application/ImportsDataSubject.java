package com.nemaz.school.imports.application;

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
 * The imports module's data-subject hook (M21b). An import stages rows of a roster file (children's and staff names, birth dates,
 * contacts) for a short time ({@code imports.purge-rows}: the cells are purged 30 days after the upload or 7 after the commit, the
 * counts and the audit stay), keeps the school's own ids for a person ({@code external_entity_mappings}) and stages the contacts of
 * a student's guardians ({@code guardian_contact_candidates}) until the guardian module invites them.
 * <ul>
 * <li><b>Export</b>, the person's own data only: the school's external id of the person; the staged rows that created or updated
 * the person (row number, file type, action, the cells as staged until purged); for a child the relationship and status of the
 * staged guardian contacts (never a name, number or address of another person); for an adult the staged contact rows that carry
 * their own name, number or address (never the child they were staged for).</li>
 * <li><b>Erasure:</b> the staged cells, the normalized values, the duplicate candidates and the problem details of the rows that
 * name the person are emptied (the row keeps its number and status, so job counts stay true); the person's external ids and the
 * staged guardian contacts of the child, or those that carry the adult's own number or address, are deleted. Rows of a school
 * under a legal hold stay ({@code LEGAL_HOLD}). The import jobs themselves (counts, file name, who ran it) are school records
 * without personal values and stay. Idempotent.</li>
 * </ul>
 */
@Component
class ImportsDataSubject implements PersonalDataHook {

	private final JdbcClient jdbc;

	ImportsDataSubject(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public String module() {
		return "imports";
	}

	private record Contact(String phone, String email) {
	}

	private Contact contact(UUID id) {
		return this.jdbc.sql("select phone_e164, lower(email::text) as email from users where id = :u")
			.param("u", id)
			.query((rs, i) -> new Contact(rs.getString("phone_e164"), rs.getString("email")))
			.optional()
			.orElse(new Contact(null, null));
	}

	@Override
	public ExportSection export(DataSubject subject) {
		UUID id = subject.userId();
		Contact me = contact(id);
		Map<String, Object> data = new LinkedHashMap<>();
		ExportRows.putIfAny(data, "externalIds", ExportRows.list(this.jdbc, """
				select m.school_id, m.entity_type, m.external_id, m.last_synced_at from external_entity_mappings m
				where m.internal_id = :u order by m.school_id, m.entity_type""", "u", id));
		ExportRows.putIfAny(data, "stagedRows", ExportRows.list(this.jdbc, """
				select j.import_type, r.row_number, r.status, r.planned_action, r.apply_result, r.applied_at,
				       r.normalized_data::text as normalized_data
				from import_job_rows r join import_jobs j on j.id = r.import_job_id and j.school_id = r.school_id
				where (r.entity_id = :u or r.resolved_entity_id = :u) and r.normalized_data is not null
				order by j.created_at, r.row_number""", "u", id));
		ExportRows.putIfAny(data, "guardianContactsStagedForYou", ExportRows.list(this.jdbc, """
				select relationship_type, status, created_at from guardian_contact_candidates where student_id = :u order by created_at, id""",
				"u", id));
		if (me.phone() != null || me.email() != null) {
			ExportRows.putIfAny(data, "yourContactStaged", ExportRows.list(this.jdbc, """
					select relationship_type, name, phone_e164, email, status, created_at from guardian_contact_candidates
					where (phone_e164 is not null and phone_e164 = :phone) or (email is not null and lower(email) = :email)
					order by created_at, id""", "phone", me.phone(), "email", me.email()));
		}
		return ExportRows.section(module(), data);
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		UUID id = context.subjectUserId();
		UUID[] held = context.heldSchools().toArray(UUID[]::new);
		Contact me = contact(id);
		boolean any = false;
		any |= this.jdbc.sql("""
				update import_job_rows set raw_data = null, normalized_data = null, row_hash = null, duplicate_candidates = null,
				       errors = null, warnings = null
				where not (school_id = any(:held))
				  and (entity_id = :u or resolved_entity_id = :u or duplicate_candidates::text like '%' || cast(:u as text) || '%')
				  and (raw_data is not null or normalized_data is not null or duplicate_candidates is not null or errors is not null
				       or warnings is not null or row_hash is not null)""")
			.param("u", id)
			.param("held", held)
			.update() > 0;
		any |= this.jdbc.sql("delete from external_entity_mappings where internal_id = :u and not (school_id = any(:held))")
			.param("u", id)
			.param("held", held)
			.update() > 0;
		any |= this.jdbc.sql("""
				delete from guardian_contact_candidates where not (school_id = any(:held))
				  and (student_id = :u or (phone_e164 is not null and phone_e164 = :phone)
				       or (email is not null and lower(email) = :email))""")
			.param("u", id)
			.param("held", held)
			.param("phone", me.phone())
			.param("email", me.email())
			.update() > 0;
		boolean kept = held.length > 0 && this.jdbc.sql("""
				select exists (select 1 from import_job_rows where school_id = any(:held)
				                 and (entity_id = :u or resolved_entity_id = :u)
				                 and (raw_data is not null or normalized_data is not null))
				    or exists (select 1 from external_entity_mappings where internal_id = :u and school_id = any(:held))
				    or exists (select 1 from guardian_contact_candidates where school_id = any(:held) and student_id = :u)""")
			.param("u", id)
			.param("held", held)
			.query(Boolean.class)
			.single();
		if (kept) {
			return any ? ErasureResult.partlyRetained(java.util.Set.of(RetainedReason.LEGAL_HOLD))
					: ErasureResult.retained(java.util.Set.of(RetainedReason.LEGAL_HOLD));
		}
		return any ? ErasureResult.erased() : ErasureResult.nothingHeld();
	}

}
