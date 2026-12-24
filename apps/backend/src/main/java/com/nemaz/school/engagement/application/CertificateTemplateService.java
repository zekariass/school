package com.nemaz.school.engagement.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.engagement.application.CertificateModels.ArtKind;
import com.nemaz.school.engagement.application.CertificateModels.CertificateArtView;
import com.nemaz.school.engagement.application.CertificateModels.CertificateTemplateView;
import com.nemaz.school.engagement.application.CertificateModels.CreateCertificateArt;
import com.nemaz.school.engagement.application.CertificateModels.CreateCertificateTemplate;
import com.nemaz.school.engagement.application.CertificateModels.SignatureInput;
import com.nemaz.school.engagement.application.CertificateModels.SignatureView;
import com.nemaz.school.engagement.application.CertificateModels.UpdateCertificateArt;
import com.nemaz.school.engagement.application.CertificateModels.UpdateCertificateTemplate;
import com.nemaz.school.media.MediaContext;
import com.nemaz.school.media.MediaPurpose;
import com.nemaz.school.media.MediaService;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The certificate templates and the school's own art (rule book C4, C5): who manages ({@code school.points.manage} and the feature
 * {@code certificates}, see {@link CertificateAccess}), the closed vocabulary ({@link CertificateTemplates}), the limits (50 templates,
 * 100 art rows: 409 {@code certificate.limit_reached}) and the audit rows of C7.3 (ids, codes and counts, never a name or a text).
 * <ul>
 * <li><b>One default.</b> Making a template the default clears the previous one in the same transaction; deactivating the default
 * clears the flag; an inactive template cannot be the default. All changes of a school's templates take one advisory lock.</li>
 * <li><b>A badge has one template.</b> Listing a badge in {@code badgeIds} moves it from the template that had it.</li>
 * <li><b>Art</b> is registered from an upload of purpose CERTIFICATE_ART ({@link MediaService#requireAttachable}); deleting unused art
 * discards the file, art that a template or a signature uses is 409 {@code certificate.art_in_use}.</li>
 * </ul>
 */
@Service
@Transactional
public class CertificateTemplateService {

	private static final TypeReference<Map<String, Map<String, String>>> TEXTS = new TypeReference<>() {
	};

	private static final TypeReference<Map<String, Boolean>> OPTIONS = new TypeReference<>() {
	};

	private static final TypeReference<Map<String, String>> TITLES = new TypeReference<>() {
	};

	private static final String TEMPLATE_SELECT = """
			select id, school_id, name, design, palette, page_size, orientation, texts::text as texts, options::text as options,
			       background_art_id, emblem_art_id, is_default, is_active, created_at, updated_at
			from certificate_templates""";

	private static final String ART_SELECT = """
			select a.id, a.kind, a.name, a.media_id, a.is_active, a.created_at,
			       (exists (select 1 from certificate_templates t where t.school_id = a.school_id
			                  and (t.background_art_id = a.id or t.emblem_art_id = a.id))
			        or exists (select 1 from certificate_template_signatures s where s.school_id = a.school_id and s.art_id = a.id)) as in_use
			from certificate_art a""";

	private final JdbcClient jdbc;

	private final CertificateAccess access;

	private final CertificateLanguages languages;

	private final MediaService media;

	private final AuditLog audit;

	private final JsonMapper json;

	private final Clock clock;

	CertificateTemplateService(JdbcClient jdbc, CertificateAccess access, CertificateLanguages languages, MediaService media, AuditLog audit,
			JsonMapper json, Clock clock) {
		this.jdbc = jdbc;
		this.access = access;
		this.languages = languages;
		this.media = media;
		this.audit = audit;
		this.json = json;
		this.clock = clock;
	}

	// --- templates --------------------------------------------------------------------------------

	@Transactional(readOnly = true)
	public List<CertificateTemplateView> list(CurrentUser user, UUID schoolId) {
		this.access.requireManage(user, schoolId);
		List<Row> rows = this.jdbc.sql(TEMPLATE_SELECT + " where school_id = :s order by is_active desc, is_default desc, created_at desc, id desc limit 100")
			.param("s", schoolId)
			.query(this::row)
			.list();
		Map<UUID, List<UUID>> badges = new LinkedHashMap<>();
		this.jdbc.sql("select template_id, badge_id from certificate_template_badges where school_id = :s order by badge_id")
			.param("s", schoolId)
			.query((rs, i) -> {
				badges.computeIfAbsent(Rows.uuid(rs, "template_id"), (k) -> new ArrayList<>()).add(Rows.uuid(rs, "badge_id"));
				return 0;
			})
			.list();
		Map<UUID, List<SignatureView>> signatures = new LinkedHashMap<>();
		this.jdbc.sql("select template_id, position, name, titles::text as titles, art_id from certificate_template_signatures where school_id = :s order by template_id, position")
			.param("s", schoolId)
			.query((rs, i) -> {
				signatures.computeIfAbsent(Rows.uuid(rs, "template_id"), (k) -> new ArrayList<>()).add(signature(rs));
				return 0;
			})
			.list();
		return rows.stream().map((r) -> view(r, badges.getOrDefault(r.id(), List.of()), signatures.getOrDefault(r.id(), List.of()))).toList();
	}

	public CertificateTemplateView create(CurrentUser user, UUID schoolId, CreateCertificateTemplate r) {
		this.access.requireManage(user, schoolId);
		lock("templates", schoolId);
		if (count("certificate_templates", schoolId) >= CertificateTemplates.MAX_TEMPLATES) {
			throw ApiException.conflict("certificate.limit_reached");
		}
		Set<String> languageCodes = this.languages.contentLanguages(schoolId);
		String name = CertificateTemplates.name(r.name());
		String design = CertificateTemplates.choice(r.design(), CertificateTemplates.DESIGNS, CertificateTemplates.DEFAULT_DESIGN);
		String palette = CertificateTemplates.choice(r.palette(), CertificateTemplates.PALETTES, CertificateTemplates.DEFAULT_PALETTE);
		String pageSize = CertificateTemplates.choice(r.pageSize(), CertificateTemplates.PAGE_SIZES, CertificateTemplates.DEFAULT_PAGE_SIZE);
		String orientation = CertificateTemplates.choice(r.orientation(), CertificateTemplates.ORIENTATIONS, CertificateTemplates.DEFAULT_ORIENTATION);
		Map<String, Map<String, String>> texts = CertificateTemplates.normalizeTexts(r.texts(), languageCodes);
		Map<String, Boolean> options = CertificateTemplates.normalizeOptions(r.options());
		requireArt(schoolId, r.backgroundArtId(), ArtKind.BACKGROUND);
		requireArt(schoolId, r.emblemArtId(), ArtKind.EMBLEM);
		List<SignatureRow> signatures = signatures(schoolId, r.signatures(), languageCodes);
		List<UUID> badgeIds = requireBadges(schoolId, r.badgeIds());
		boolean isDefault = Boolean.TRUE.equals(r.isDefault());
		UUID id = Ids.newId();
		if (isDefault) {
			clearDefault(schoolId);
		}
		this.jdbc.sql("""
				insert into certificate_templates (id, school_id, name, design, palette, page_size, orientation, texts, options,
				                                   background_art_id, emblem_art_id, is_default, created_by)
				values (:id, :s, :name, :design, :palette, :size, :orientation, cast(:texts as jsonb), cast(:options as jsonb),
				        :bg, :emblem, :def, :by)""")
			.param("id", id)
			.param("s", schoolId)
			.param("name", name)
			.param("design", design)
			.param("palette", palette)
			.param("size", pageSize)
			.param("orientation", orientation)
			.param("texts", this.json.writeValueAsString(texts))
			.param("options", this.json.writeValueAsString(options))
			.param("bg", r.backgroundArtId())
			.param("emblem", r.emblemArtId())
			.param("def", isDefault)
			.param("by", user.userId())
			.update();
		writeSignatures(schoolId, id, signatures);
		assignBadges(schoolId, id, badgeIds);
		this.audit.record(AuditEntry.of("certificate.template.create", AuditOutcome.SUCCESS)
			.target("certificate_template", id)
			.school(schoolId)
			.metadata("design", design)
			.metadata("palette", palette)
			.metadata("isDefault", isDefault)
			.metadata("signatures", signatures.size())
			.metadata("badges", badgeIds.size()));
		return get(schoolId, id);
	}

	public CertificateTemplateView update(CurrentUser user, UUID schoolId, UUID templateId, UpdateCertificateTemplate r) {
		this.access.requireManage(user, schoolId);
		lock("templates", schoolId);
		Row before = this.jdbc.sql(TEMPLATE_SELECT + " where id = :id and school_id = :s for update")
			.param("id", templateId)
			.param("s", schoolId)
			.query(this::row)
			.optional()
			.orElseThrow(() -> ApiException.notFound("certificate.template_not_found"));
		Set<String> languageCodes = this.languages.contentLanguages(schoolId);
		List<String> fields = new ArrayList<>();
		String name = before.name();
		if (r.name() != null) {
			name = CertificateTemplates.name(r.name());
			fields.add("name");
		}
		String design = before.design();
		if (r.design() != null) {
			design = CertificateTemplates.choice(r.design(), CertificateTemplates.DESIGNS, design);
			fields.add("design");
		}
		String palette = before.palette();
		if (r.palette() != null) {
			palette = CertificateTemplates.choice(r.palette(), CertificateTemplates.PALETTES, palette);
			fields.add("palette");
		}
		String pageSize = before.pageSize();
		if (r.pageSize() != null) {
			pageSize = CertificateTemplates.choice(r.pageSize(), CertificateTemplates.PAGE_SIZES, pageSize);
			fields.add("pageSize");
		}
		String orientation = before.orientation();
		if (r.orientation() != null) {
			orientation = CertificateTemplates.choice(r.orientation(), CertificateTemplates.ORIENTATIONS, orientation);
			fields.add("orientation");
		}
		Map<String, Map<String, String>> texts = before.texts();
		if (r.texts() != null) {
			texts = CertificateTemplates.normalizeTexts(r.texts(), languageCodes);
			fields.add("texts");
		}
		Map<String, Boolean> options = before.options();
		if (r.options() != null) {
			options = CertificateTemplates.normalizeOptions(r.options());
			fields.add("options");
		}
		UUID background = before.backgroundArtId();
		if (r.backgroundArtId() != null) {
			requireArt(schoolId, r.backgroundArtId(), ArtKind.BACKGROUND);
			background = r.backgroundArtId();
			fields.add("background");
		}
		else if (Boolean.TRUE.equals(r.clearBackground())) {
			background = null;
			fields.add("background");
		}
		UUID emblem = before.emblemArtId();
		if (r.emblemArtId() != null) {
			requireArt(schoolId, r.emblemArtId(), ArtKind.EMBLEM);
			emblem = r.emblemArtId();
			fields.add("emblem");
		}
		else if (Boolean.TRUE.equals(r.clearEmblem())) {
			emblem = null;
			fields.add("emblem");
		}
		boolean active = (r.active() != null) ? r.active() : before.active();
		boolean isDefault = (r.isDefault() != null) ? r.isDefault() : before.isDefault();
		if (r.active() != null) {
			fields.add("active");
		}
		if (r.isDefault() != null) {
			fields.add("isDefault");
		}
		if (!active) {
			if (Boolean.TRUE.equals(r.isDefault())) {
				throw ApiException.badRequest(CertificateTemplates.INVALID); // an inactive template cannot be the default
			}
			isDefault = false; // deactivating the default clears the flag
		}
		if (isDefault && !before.isDefault()) {
			clearDefault(schoolId);
		}
		this.jdbc.sql("""
				update certificate_templates set name = :name, design = :design, palette = :palette, page_size = :size, orientation = :orientation,
				       texts = cast(:texts as jsonb), options = cast(:options as jsonb), background_art_id = :bg, emblem_art_id = :emblem,
				       is_default = :def, is_active = :active, updated_at = :now, version = version + 1
				where id = :id""")
			.param("name", name)
			.param("design", design)
			.param("palette", palette)
			.param("size", pageSize)
			.param("orientation", orientation)
			.param("texts", this.json.writeValueAsString(texts))
			.param("options", this.json.writeValueAsString(options))
			.param("bg", background)
			.param("emblem", emblem)
			.param("def", isDefault)
			.param("active", active)
			.param("now", Timestamp.from(this.clock.instant()))
			.param("id", templateId)
			.update();
		int signatureCount = -1;
		if (r.signatures() != null) {
			List<SignatureRow> signatures = signatures(schoolId, r.signatures(), languageCodes);
			this.jdbc.sql("delete from certificate_template_signatures where template_id = :t").param("t", templateId).update();
			writeSignatures(schoolId, templateId, signatures);
			signatureCount = signatures.size();
			fields.add("signatures");
		}
		int badgeCount = -1;
		if (r.badgeIds() != null) {
			List<UUID> badgeIds = requireBadges(schoolId, r.badgeIds());
			this.jdbc.sql("delete from certificate_template_badges where template_id = :t").param("t", templateId).update();
			assignBadges(schoolId, templateId, badgeIds);
			badgeCount = badgeIds.size();
			fields.add("badges");
		}
		AuditEntry entry = AuditEntry.of("certificate.template.update", AuditOutcome.SUCCESS)
			.target("certificate_template", templateId)
			.school(schoolId)
			.metadata("fields", fields)
			.metadata("active", active)
			.metadata("isDefault", isDefault);
		if (signatureCount >= 0) {
			entry.metadata("signatures", signatureCount);
		}
		if (badgeCount >= 0) {
			entry.metadata("badges", badgeCount);
		}
		this.audit.record(entry);
		return get(schoolId, templateId);
	}

	private CertificateTemplateView get(UUID schoolId, UUID id) {
		Row row = this.jdbc.sql(TEMPLATE_SELECT + " where id = :id and school_id = :s")
			.param("id", id)
			.param("s", schoolId)
			.query(this::row)
			.single();
		List<UUID> badges = this.jdbc.sql("select badge_id from certificate_template_badges where template_id = :t order by badge_id")
			.param("t", id)
			.query(UUID.class)
			.list();
		List<SignatureView> signatures = this.jdbc.sql("select position, name, titles::text as titles, art_id from certificate_template_signatures where template_id = :t order by position")
			.param("t", id)
			.query((rs, i) -> signature(rs))
			.list();
		return view(row, badges, signatures);
	}

	private void clearDefault(UUID schoolId) {
		this.jdbc.sql("update certificate_templates set is_default = false, updated_at = :now, version = version + 1 where school_id = :s and is_default")
			.param("s", schoolId)
			.param("now", Timestamp.from(this.clock.instant()))
			.update();
	}

	private record SignatureRow(int position, String name, Map<String, String> titles, UUID artId) {
	}

	private List<SignatureRow> signatures(UUID schoolId, List<SignatureInput> given, Set<String> languageCodes) {
		CertificateTemplates.checkSignatureCount(given);
		List<SignatureRow> rows = new ArrayList<>();
		if (given == null) {
			return rows;
		}
		for (SignatureInput input : given) {
			if (input == null) {
				throw ApiException.badRequest(CertificateTemplates.INVALID);
			}
			requireArt(schoolId, input.artId(), ArtKind.SIGNATURE);
			rows.add(new SignatureRow(rows.size() + 1, CertificateTemplates.name(input.name()),
					CertificateTemplates.normalizeTitles(input.titles(), languageCodes), input.artId()));
		}
		return rows;
	}

	private void writeSignatures(UUID schoolId, UUID templateId, List<SignatureRow> signatures) {
		for (SignatureRow s : signatures) {
			this.jdbc.sql("""
					insert into certificate_template_signatures (template_id, school_id, position, name, titles, art_id)
					values (:t, :s, :p, :name, cast(:titles as jsonb), :art)""")
				.param("t", templateId)
				.param("s", schoolId)
				.param("p", s.position())
				.param("name", s.name())
				.param("titles", this.json.writeValueAsString(s.titles()))
				.param("art", s.artId())
				.update();
		}
	}

	/** The badges are the school's own (any status: a deactivated badge keeps its certificate); duplicates are folded. */
	private List<UUID> requireBadges(UUID schoolId, List<UUID> given) {
		if (given == null || given.isEmpty()) {
			return List.of();
		}
		Set<UUID> distinct = new LinkedHashSet<>(given);
		int known = this.jdbc.sql("select count(*) from badges where school_id = :s and id in (:ids)")
			.param("s", schoolId)
			.param("ids", distinct)
			.query(Integer.class)
			.single();
		if (known != distinct.size()) {
			throw ApiException.badRequest(CertificateTemplates.INVALID);
		}
		return List.copyOf(distinct);
	}

	/** Gives the badges to the template, taking them from whichever template had them. */
	private void assignBadges(UUID schoolId, UUID templateId, List<UUID> badgeIds) {
		for (UUID badgeId : badgeIds) {
			this.jdbc.sql("""
					insert into certificate_template_badges (school_id, badge_id, template_id) values (:s, :b, :t)
					on conflict (badge_id) do update set template_id = excluded.template_id""")
				.param("s", schoolId)
				.param("b", badgeId)
				.param("t", templateId)
				.update();
		}
	}

	/** Art of this school, of the kind, active: anything else is the template's 400. {@code artId} null is nothing to check. */
	private void requireArt(UUID schoolId, UUID artId, ArtKind kind) {
		if (artId == null) {
			return;
		}
		boolean ok = this.jdbc.sql("select exists (select 1 from certificate_art where id = :id and school_id = :s and kind = :k and is_active)")
			.param("id", artId)
			.param("s", schoolId)
			.param("k", kind.name())
			.query(Boolean.class)
			.single();
		if (!ok) {
			throw ApiException.badRequest(CertificateTemplates.INVALID);
		}
	}

	// --- art --------------------------------------------------------------------------------------

	@Transactional(readOnly = true)
	public List<CertificateArtView> listArt(CurrentUser user, UUID schoolId) {
		this.access.requireManage(user, schoolId);
		return this.jdbc.sql(ART_SELECT + " where a.school_id = :s order by a.is_active desc, a.kind, a.created_at desc, a.id desc limit 200")
			.param("s", schoolId)
			.query(this::artRow)
			.list();
	}

	public CertificateArtView createArt(CurrentUser user, UUID schoolId, CreateCertificateArt r) {
		this.access.requireManage(user, schoolId);
		lock("art", schoolId);
		if (count("certificate_art", schoolId) >= CertificateTemplates.MAX_ART) {
			throw ApiException.conflict("certificate.limit_reached");
		}
		String name = CertificateTemplates.name(r.name());
		this.media.requireAttachable(r.mediaId(), MediaPurpose.CERTIFICATE_ART, MediaContext.school(schoolId), user);
		boolean registered = this.jdbc.sql("select exists (select 1 from certificate_art where media_id = :m)")
			.param("m", r.mediaId())
			.query(Boolean.class)
			.single();
		if (registered) {
			throw ApiException.conflict("media.invalid_state");
		}
		UUID id = Ids.newId();
		this.jdbc.sql("insert into certificate_art (id, school_id, kind, name, media_id, created_by) values (:id, :s, :k, :n, :m, :by)")
			.param("id", id)
			.param("s", schoolId)
			.param("k", r.kind().name())
			.param("n", name)
			.param("m", r.mediaId())
			.param("by", user.userId())
			.update();
		this.audit.record(AuditEntry.of("certificate.art.create", AuditOutcome.SUCCESS)
			.target("certificate_art", id)
			.school(schoolId)
			.metadata("kind", r.kind().name()));
		return getArt(schoolId, id);
	}

	public CertificateArtView updateArt(CurrentUser user, UUID schoolId, UUID artId, UpdateCertificateArt r) {
		this.access.requireManage(user, schoolId);
		lock("art", schoolId);
		CertificateArtView before = findArt(schoolId, artId).orElseThrow(() -> ApiException.notFound("certificate.art_not_found"));
		List<String> fields = new ArrayList<>();
		String name = before.name();
		if (r.name() != null) {
			name = CertificateTemplates.name(r.name());
			fields.add("name");
		}
		boolean active = before.active();
		if (r.active() != null) {
			active = r.active();
			fields.add("active");
		}
		this.jdbc.sql("update certificate_art set name = :n, is_active = :a, updated_at = :now, version = version + 1 where id = :id")
			.param("n", name)
			.param("a", active)
			.param("now", Timestamp.from(this.clock.instant()))
			.param("id", artId)
			.update();
		this.audit.record(AuditEntry.of("certificate.art.update", AuditOutcome.SUCCESS)
			.target("certificate_art", artId)
			.school(schoolId)
			.metadata("fields", fields)
			.metadata("active", active));
		return getArt(schoolId, artId);
	}

	public void deleteArt(CurrentUser user, UUID schoolId, UUID artId) {
		this.access.requireManage(user, schoolId);
		lock("art", schoolId);
		lock("templates", schoolId);
		CertificateArtView art = findArt(schoolId, artId).orElseThrow(() -> ApiException.notFound("certificate.art_not_found"));
		if (art.inUse()) {
			throw ApiException.conflict("certificate.art_in_use");
		}
		this.jdbc.sql("delete from certificate_art where id = :id").param("id", artId).update();
		this.media.discard(art.mediaId());
		this.audit.record(AuditEntry.of("certificate.art.delete", AuditOutcome.SUCCESS)
			.target("certificate_art", artId)
			.school(schoolId)
			.metadata("kind", art.kind().name()));
	}

	private Optional<CertificateArtView> findArt(UUID schoolId, UUID artId) {
		return this.jdbc.sql(ART_SELECT + " where a.id = :id and a.school_id = :s")
			.param("id", artId)
			.param("s", schoolId)
			.query(this::artRow)
			.optional();
	}

	private CertificateArtView getArt(UUID schoolId, UUID artId) {
		return findArt(schoolId, artId).orElseThrow();
	}

	private CertificateArtView artRow(ResultSet rs, int i) throws SQLException {
		return new CertificateArtView(Rows.uuid(rs, "id"), ArtKind.valueOf(rs.getString("kind")), rs.getString("name"),
				Rows.uuid(rs, "media_id"), rs.getBoolean("is_active"), rs.getBoolean("in_use"), Rows.instant(rs, "created_at"));
	}

	// --- helpers ----------------------------------------------------------------------------------

	private void lock(String what, UUID schoolId) {
		Locks.advisory(this.jdbc, "certificate-" + what + ":" + schoolId);
	}

	private int count(String table, UUID schoolId) {
		return this.jdbc.sql("select count(*) from " + table + " where school_id = :s").param("s", schoolId).query(Integer.class).single();
	}

	private record Row(UUID id, String name, String design, String palette, String pageSize, String orientation,
			Map<String, Map<String, String>> texts, Map<String, Boolean> options, UUID backgroundArtId, UUID emblemArtId,
			boolean isDefault, boolean active, java.time.Instant createdAt, java.time.Instant updatedAt) {
	}

	private Row row(ResultSet rs, int i) throws SQLException {
		return new Row(Rows.uuid(rs, "id"), rs.getString("name"), rs.getString("design"), rs.getString("palette"), rs.getString("page_size"),
				rs.getString("orientation"), this.json.readValue(rs.getString("texts"), TEXTS),
				this.json.readValue(rs.getString("options"), OPTIONS), Rows.uuid(rs, "background_art_id"), Rows.uuid(rs, "emblem_art_id"),
				rs.getBoolean("is_default"), rs.getBoolean("is_active"), Rows.instant(rs, "created_at"), Rows.instant(rs, "updated_at"));
	}

	private SignatureView signature(ResultSet rs) throws SQLException {
		return new SignatureView(rs.getInt("position"), rs.getString("name"), this.json.readValue(rs.getString("titles"), TITLES),
				Rows.uuid(rs, "art_id"));
	}

	private static CertificateTemplateView view(Row r, List<UUID> badgeIds, List<SignatureView> signatures) {
		Map<String, Boolean> options = new LinkedHashMap<>(CertificateTemplates.OPTION_DEFAULTS);
		options.putAll(r.options());
		return new CertificateTemplateView(r.id(), r.name(), r.design(), r.palette(), r.pageSize(), r.orientation(), r.texts(), options,
				r.backgroundArtId(), r.emblemArtId(), r.isDefault(), r.active(), List.copyOf(badgeIds), List.copyOf(signatures), r.createdAt(),
				r.updatedAt());
	}

}
