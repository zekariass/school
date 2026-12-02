package com.nemaz.school.idcards.application;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.idcards.application.IdCardModels.CreateIdCardTemplate;
import com.nemaz.school.idcards.application.IdCardModels.SubjectType;
import com.nemaz.school.idcards.application.IdCardModels.IdCardTemplateView;
import com.nemaz.school.idcards.application.IdCardModels.UpdateIdCardTemplate;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The card templates of a school (M35): a name, a layout from a closed vocabulary ({@link IdCardModels#normalizeLayout}), whether
 * the photo and the QR are shown and how many months a card is valid. A template that cards use is never deleted, only
 * deactivated (cards keep pointing at it). {@code school.idcards.manage}, feature {@code idcards}.
 */
@Service
@Transactional
public class IdCardTemplateService {

	private static final String SELECT = """
			select id, school_id, subject_type, name, layout::text as layout, shows_photo, shows_qr, validity_months, is_active, created_at
			from id_card_templates""";

	private final JdbcClient jdbc;

	private final IdCardAccess access;

	private final AuditLog audit;

	private final JsonMapper json;

	IdCardTemplateService(JdbcClient jdbc, IdCardAccess access, AuditLog audit, JsonMapper json) {
		this.jdbc = jdbc;
		this.access = access;
		this.audit = audit;
		this.json = json;
	}

	@Transactional(readOnly = true)
	public List<IdCardTemplateView> list(CurrentUser user, UUID schoolId) {
		this.access.requireManage(user, schoolId);
		return this.jdbc.sql(SELECT + " where school_id = :s order by is_active desc, created_at desc, id desc limit 100")
			.param("s", schoolId)
			.query(this::row)
			.list();
	}

	public IdCardTemplateView create(CurrentUser user, UUID schoolId, CreateIdCardTemplate r) {
		this.access.requireManage(user, schoolId);
		if (r.name() == null || r.name().isBlank()) {
			throw ApiException.badRequest("validation.required");
		}
		SubjectType type = (r.subjectType() != null) ? r.subjectType() : SubjectType.STUDENT;
		Map<String, Object> layout = IdCardModels.normalizeLayout(r.layout(), type);
		int months = months(r.validityMonths(), 12);
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into id_card_templates (id, school_id, subject_type, name, layout, shows_photo, shows_qr, validity_months)
				values (:id, :s, :type, :name, cast(:layout as jsonb), :photo, :qr, :months)""")
			.param("id", id)
			.param("s", schoolId)
			.param("type", type.name())
			.param("name", r.name().strip())
			.param("layout", this.json.writeValueAsString(layout))
			.param("photo", r.showsPhoto() == null || r.showsPhoto())
			.param("qr", r.showsQr() == null || r.showsQr())
			.param("months", months)
			.update();
		this.audit.record(AuditEntry.of("idcard.template.create", AuditOutcome.SUCCESS)
			.target("id_card_template", id)
			.school(schoolId)
			.metadata("subjectType", type.name()));
		return get(schoolId, id);
	}

	public IdCardTemplateView update(CurrentUser user, UUID schoolId, UUID templateId, UpdateIdCardTemplate r) {
		this.access.requireManage(user, schoolId);
		IdCardTemplateView before = this.jdbc.sql(SELECT + " where id = :id and school_id = :s for update")
			.param("id", templateId)
			.param("s", schoolId)
			.query(this::row)
			.optional()
			.orElseThrow(() -> ApiException.notFound("idcard.template_not_found"));
		if (r.name() != null && r.name().isBlank()) {
			throw ApiException.badRequest("validation.required");
		}
		Map<String, Object> layout = (r.layout() != null) ? IdCardModels.normalizeLayout(r.layout(), before.subjectType()) : before.layout();
		int months = (r.validityMonths() != null) ? months(r.validityMonths(), before.validityMonths()) : before.validityMonths();
		this.jdbc.sql("""
				update id_card_templates set name = :name, layout = cast(:layout as jsonb), shows_photo = :photo, shows_qr = :qr,
				       validity_months = :months, is_active = :active, updated_at = now(), version = version + 1
				where id = :id""")
			.param("name", (r.name() != null) ? r.name().strip() : before.name())
			.param("layout", this.json.writeValueAsString(layout))
			.param("photo", (r.showsPhoto() != null) ? r.showsPhoto() : before.showsPhoto())
			.param("qr", (r.showsQr() != null) ? r.showsQr() : before.showsQr())
			.param("months", months)
			.param("active", (r.active() != null) ? r.active() : before.active())
			.param("id", templateId)
			.update();
		this.audit.record(AuditEntry.of("idcard.template.update", AuditOutcome.SUCCESS)
			.target("id_card_template", templateId)
			.school(schoolId)
			.metadata("active", (r.active() != null) ? r.active() : before.active()));
		return get(schoolId, templateId);
	}

	private IdCardTemplateView get(UUID schoolId, UUID id) {
		return this.jdbc.sql(SELECT + " where id = :id and school_id = :s")
			.param("id", id)
			.param("s", schoolId)
			.query(this::row)
			.single();
	}

	private static int months(Integer months, int fallback) {
		int value = (months != null) ? months : fallback;
		if (value < 1 || value > 36) {
			throw ApiException.badRequest("idcard.invalid_validity");
		}
		return value;
	}

	@SuppressWarnings("unchecked")
	private IdCardTemplateView row(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		return new IdCardTemplateView(Rows.uuid(rs, "id"), SubjectType.valueOf(rs.getString("subject_type")), rs.getString("name"),
				this.json.readValue(rs.getString("layout"), Map.class), rs.getBoolean("shows_photo"), rs.getBoolean("shows_qr"),
				rs.getInt("validity_months"), rs.getBoolean("is_active"), Rows.instant(rs, "created_at"));
	}

}
