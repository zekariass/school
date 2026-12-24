package com.nemaz.school.engagement.application;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.academic.ClassAccess.ClassRef;
import com.nemaz.school.academic.SchoolPeople.PersonCard;
import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.engagement.application.CertificateModels.CertificateBadge;
import com.nemaz.school.engagement.application.CertificateModels.CertificateOptions;
import com.nemaz.school.engagement.application.CertificateModels.CertificateSchool;
import com.nemaz.school.engagement.application.CertificateModels.CertificateSignature;
import com.nemaz.school.engagement.application.CertificateModels.CertificateTemplateData;
import com.nemaz.school.engagement.application.CertificateModels.CertificateTexts;
import com.nemaz.school.engagement.application.CertificateModels.CertificateView;
import com.nemaz.school.engagement.application.CertificateModels.ClassCertificates;
import com.nemaz.school.media.MediaService;
import com.nemaz.school.media.MediaSummary;
import com.nemaz.school.tenancy.CountryResolver;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The data of a printable certificate (rule book C1, C3, C4, C6): one earned, not revoked badge of one student, with the school, the
 * template that applies and the language; the browser draws and prints it (nothing is stored or generated here).
 * <ul>
 * <li><b>Order of answers</b> (after the access check, like {@code points.feature_disabled}): the student or class is not yours (404/403,
 * see {@link CertificateAccess}), 403 {@code certificate.feature_disabled}, 409 {@code points.badges_disabled}, 404
 * {@code certificate.not_found} (no award, a revoked award or another school's badge), 400 {@code certificate.language_unsupported}.</li>
 * <li><b>Template</b>: the badge's own when active, else the school's active default, else the built-in one. Art that was switched off
 * since is left out (its media is no longer readable by families).</li>
 * <li><b>Class sheet</b> (C3.5): the class's teachers and points managers/readers; families never. Audited as
 * {@code certificate.sheet} with the class, the badge and a count.</li>
 * </ul>
 */
@Service
@Transactional(readOnly = true)
public class CertificateService {

	/** The most certificates one class sheet returns. */
	static final int SHEET_MAX = 200;

	private static final TypeReference<Map<String, Map<String, String>>> TEXTS = new TypeReference<>() {
	};

	private static final TypeReference<Map<String, Boolean>> OPTIONS = new TypeReference<>() {
	};

	private static final TypeReference<Map<String, String>> TITLES = new TypeReference<>() {
	};

	private final JdbcClient jdbc;

	private final CertificateAccess access;

	private final EngagementAccess engagement;

	private final CertificateLanguages languages;

	private final CountryResolver countries;

	private final MediaService media;

	private final AuditLog audit;

	private final JsonMapper json;

	CertificateService(JdbcClient jdbc, CertificateAccess access, EngagementAccess engagement, CertificateLanguages languages,
			CountryResolver countries, MediaService media, AuditLog audit, JsonMapper json) {
		this.jdbc = jdbc;
		this.access = access;
		this.engagement = engagement;
		this.languages = languages;
		this.countries = countries;
		this.media = media;
		this.audit = audit;
		this.json = json;
	}

	/** One student's certificate for one badge. */
	public CertificateView forStudent(CurrentUser user, UUID schoolId, UUID studentId, UUID badgeId, String language) {
		this.access.requireMayPrint(user, schoolId, studentId);
		requireOn(schoolId);
		String chosen = this.languages.choose(schoolId, language);
		Award award = award(schoolId, studentId, badgeId).orElseThrow(() -> ApiException.notFound("certificate.not_found"));
		Map<UUID, PersonCard> cards = this.engagement.people().cards(List.of(studentId));
		Context context = context(schoolId, badgeId, chosen);
		return view(context, studentId, name(cards.get(studentId)), award.awardedAt());
	}

	/** The certificates of every active student of the class who holds the badge (C3.5). */
	@Transactional
	public ClassCertificates forClass(CurrentUser user, UUID schoolId, UUID classId, UUID badgeId, String language) {
		sheetClass(user, schoolId, classId);
		requireOn(schoolId);
		String chosen = this.languages.choose(schoolId, language);
		Badge badge = badge(schoolId, badgeId).orElseThrow(() -> ApiException.notFound("points.badge_not_found"));
		Set<UUID> students = this.engagement.memberships().activeStudentIds(classId);
		Map<UUID, Instant> holders = new LinkedHashMap<>();
		if (!students.isEmpty()) {
			this.jdbc.sql("""
					select student_id, awarded_at from student_badges
					where school_id = :s and badge_id = :b and revoked_at is null and student_id in (:ids)""")
				.param("s", schoolId)
				.param("b", badge.id())
				.param("ids", students)
				.query((rs, i) -> {
					holders.put(Rows.uuid(rs, "student_id"), Rows.instant(rs, "awarded_at"));
					return 0;
				})
				.list();
		}
		Map<UUID, PersonCard> cards = this.engagement.people().cards(holders.keySet());
		List<UUID> ordered = new ArrayList<>(holders.keySet());
		ordered.sort(Comparator.comparing((UUID id) -> name(cards.get(id)).toLowerCase(Locale.ROOT)).thenComparing(Comparator.naturalOrder()));
		boolean truncated = ordered.size() > SHEET_MAX;
		if (truncated) {
			ordered = ordered.subList(0, SHEET_MAX);
		}
		Context context = context(schoolId, badge.id(), chosen);
		List<CertificateView> certificates = new ArrayList<>();
		for (UUID id : ordered) {
			certificates.add(view(context, id, name(cards.get(id)), holders.get(id)));
		}
		this.audit.record(AuditEntry.of("certificate.sheet", AuditOutcome.SUCCESS)
			.target("class", classId)
			.school(schoolId)
			.metadata("badgeId", badge.id().toString())
			.metadata("count", certificates.size()));
		return new ClassCertificates(classId, badge.id(), chosen, context.languages(), certificates, truncated);
	}

	// --- access -----------------------------------------------------------------------------------

	/** C3.5: the class's teachers and the school's points managers and readers; 404 for a class that is not the caller's to know. */
	private ClassRef sheetClass(CurrentUser user, UUID schoolId, UUID classId) {
		ClassRef ref = this.engagement.classes().find(classId).filter((c) -> c.schoolId().equals(schoolId)).orElse(null);
		if (ref == null) {
			throw ApiException.notFound("class.not_found");
		}
		if (this.engagement.classes().canTeach(user, classId) || this.engagement.pointsReader(user, schoolId)) {
			return ref;
		}
		if (this.engagement.classes().canView(user, classId)) {
			throw ApiException.forbidden("class.access_denied");
		}
		throw ApiException.notFound("class.not_found");
	}

	private void requireOn(UUID schoolId) {
		this.access.requireFeature(schoolId);
		if (!this.access.badgesEnabled(schoolId)) {
			throw ApiException.conflict("points.badges_disabled");
		}
	}

	// --- reading ----------------------------------------------------------------------------------

	private record Award(Instant awardedAt) {
	}

	private record Badge(UUID id, String icon, Map<String, String> names, Map<String, String> descriptions) {
	}

	/** An earned award that is not revoked (C1.1, C1.3); a deactivated badge keeps its certificate (C1.3). */
	private Optional<Award> award(UUID schoolId, UUID studentId, UUID badgeId) {
		return this.jdbc.sql("""
				select awarded_at from student_badges
				where school_id = :s and student_id = :st and badge_id = :b and revoked_at is null""")
			.param("s", schoolId)
			.param("st", studentId)
			.param("b", badgeId)
			.query((rs, i) -> new Award(Rows.instant(rs, "awarded_at")))
			.optional();
	}

	private Optional<Badge> badge(UUID schoolId, UUID badgeId) {
		return this.jdbc.sql("select id, icon, name_i18n, description_i18n from badges where id = :b and school_id = :s")
			.param("b", badgeId)
			.param("s", schoolId)
			.query((rs, i) -> new Badge(Rows.uuid(rs, "id"), rs.getString("icon"), Names.read(this.json, rs.getString("name_i18n")),
					Names.read(this.json, rs.getString("description_i18n"))))
			.optional();
	}

	/** Everything that is the same for every student of one badge: the school, the badge, the template and the language. */
	private record Context(CertificateSchool school, CertificateBadge badge, CertificateTemplateData template, String language,
			List<String> languages) {
	}

	private Context context(UUID schoolId, UUID badgeId, String language) {
		Badge badge = badge(schoolId, badgeId).orElseThrow(() -> ApiException.notFound("certificate.not_found"));
		Locale locale = Locale.forLanguageTag(language);
		CertificateBadge shown = new CertificateBadge(badge.id(), Names.pick(badge.names(), locale), blankToNull(Names.pick(badge.descriptions(), locale)),
				badge.icon(), badge.names(), badge.descriptions());
		return new Context(school(schoolId), shown, template(schoolId, badgeId, language), language, this.languages.ordered(schoolId));
	}

	private CertificateSchool school(UUID schoolId) {
		return this.jdbc.sql("select id, name, default_calendar_code, logo_media_id from schools where id = :s")
			.param("s", schoolId)
			.query((rs, i) -> {
				UUID logo = Rows.uuid(rs, "logo_media_id");
				UUID logoId = (logo == null) ? null : this.media.summary(logo).map(MediaSummary::id).orElse(null);
				return new CertificateSchool(Rows.uuid(rs, "id"), rs.getString("name"), logoId, this.countries.schoolZone(schoolId).getId(),
						rs.getString("default_calendar_code"));
			})
			.single();
	}

	private record TemplateRow(UUID id, String design, String palette, String pageSize, String orientation,
			Map<String, Map<String, String>> texts, Map<String, Boolean> options, UUID backgroundMediaId, UUID emblemMediaId) {
	}

	private static final String TEMPLATE_SELECT = """
			select t.id, t.design, t.palette, t.page_size, t.orientation, t.texts::text as texts, t.options::text as options,
			       (select a.media_id from certificate_art a where a.id = t.background_art_id and a.school_id = t.school_id and a.is_active) as background_media,
			       (select a.media_id from certificate_art a where a.id = t.emblem_art_id and a.school_id = t.school_id and a.is_active) as emblem_media
			from certificate_templates t""";

	/** C4: the badge's template when active, else the school's active default, else the built-in one. */
	private CertificateTemplateData template(UUID schoolId, UUID badgeId, String language) {
		Optional<TemplateRow> row = this.jdbc.sql(TEMPLATE_SELECT + """
				 join certificate_template_badges tb on tb.template_id = t.id and tb.school_id = t.school_id
				where tb.badge_id = :b and t.school_id = :s and t.is_active""")
			.param("b", badgeId)
			.param("s", schoolId)
			.query(this::templateRow)
			.optional();
		if (row.isEmpty()) {
			row = this.jdbc.sql(TEMPLATE_SELECT + " where t.school_id = :s and t.is_default and t.is_active")
				.param("s", schoolId)
				.query(this::templateRow)
				.optional();
		}
		if (row.isEmpty()) {
			return builtIn();
		}
		TemplateRow t = row.get();
		Map<String, String> texts = t.texts().getOrDefault(language, Map.of());
		List<CertificateSignature> signatures = this.jdbc.sql("""
				select s.name, s.titles::text as titles,
				       (select a.media_id from certificate_art a where a.id = s.art_id and a.school_id = s.school_id and a.is_active) as art_media
				from certificate_template_signatures s where s.template_id = :t order by s.position""")
			.param("t", t.id())
			.query((rs, i) -> new CertificateSignature(rs.getString("name"),
					this.json.readValue(rs.getString("titles"), TITLES).get(language), Rows.uuid(rs, "art_media")))
			.list();
		return new CertificateTemplateData(t.id(), t.design(), t.palette(), t.pageSize(), t.orientation(),
				new CertificateTexts(texts.get("headline"), texts.get("presented"), texts.get("closing")), options(t.options()),
				t.backgroundMediaId(), t.emblemMediaId(), signatures);
	}

	private TemplateRow templateRow(ResultSet rs, int i) throws SQLException {
		return new TemplateRow(Rows.uuid(rs, "id"), rs.getString("design"), rs.getString("palette"), rs.getString("page_size"),
				rs.getString("orientation"), this.json.readValue(rs.getString("texts"), TEXTS),
				this.json.readValue(rs.getString("options"), OPTIONS), Rows.uuid(rs, "background_media"), Rows.uuid(rs, "emblem_media"));
	}

	/** The template a school gets before it configures anything. */
	static CertificateTemplateData builtIn() {
		return new CertificateTemplateData(null, CertificateTemplates.DEFAULT_DESIGN, CertificateTemplates.DEFAULT_PALETTE,
				CertificateTemplates.DEFAULT_PAGE_SIZE, CertificateTemplates.DEFAULT_ORIENTATION, new CertificateTexts(null, null, null),
				options(Map.of()), null, null, List.of());
	}

	private static CertificateOptions options(Map<String, Boolean> given) {
		Map<String, Boolean> all = new LinkedHashMap<>(CertificateTemplates.OPTION_DEFAULTS);
		all.putAll(given);
		return new CertificateOptions(all.get("showLogo"), all.get("showSchoolName"), all.get("showBadgeIcon"), all.get("showBadgeDescription"),
				all.get("showDate"));
	}

	private static CertificateView view(Context c, UUID studentId, String studentName, Instant awardedAt) {
		return new CertificateView(studentId, studentName, c.badge(), awardedAt, c.school(), c.language(), c.languages(), c.template());
	}

	private static String name(PersonCard card) {
		return (card != null) ? card.displayName() : "";
	}

	private static String blankToNull(String text) {
		return (text == null || text.isBlank()) ? null : text;
	}

}
