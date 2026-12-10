package com.nemaz.school.tutors.application;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.curriculum.CurriculumCatalog;
import com.nemaz.school.subscriptions.TutorSubscription;
import com.nemaz.school.subscriptions.TutorSubscriptions;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.tutors.application.TutorAccess.Profile;
import com.nemaz.school.tutors.application.TutorDirectoryAccess.Audience;
import com.nemaz.school.tutors.application.TutorDirectoryModels.AgeGroup;
import com.nemaz.school.tutors.application.TutorDirectoryModels.AreaOption;
import com.nemaz.school.tutors.application.TutorDirectoryModels.AreaOptions;
import com.nemaz.school.tutors.application.TutorDirectoryModels.AreaRef;
import com.nemaz.school.tutors.application.TutorDirectoryModels.CurriculumLevelOption;
import com.nemaz.school.tutors.application.TutorDirectoryModels.CurriculumOptions;
import com.nemaz.school.tutors.application.TutorDirectoryModels.CurriculumSubjectOption;
import com.nemaz.school.tutors.application.TutorDirectoryModels.DeliveryMode;
import com.nemaz.school.tutors.application.TutorDirectoryModels.DirectoryCapabilities;
import com.nemaz.school.tutors.application.TutorDirectoryModels.DirectoryCard;
import com.nemaz.school.tutors.application.TutorDirectoryModels.DirectoryPreview;
import com.nemaz.school.tutors.application.TutorDirectoryModels.DirectoryProfile;
import com.nemaz.school.tutors.application.TutorDirectoryModels.HiddenReason;
import com.nemaz.school.tutors.application.TutorDirectoryModels.OrderingFactor;
import com.nemaz.school.tutors.application.TutorDirectoryModels.RateUnit;
import com.nemaz.school.tutors.application.TutorDirectoryModels.RateView;
import com.nemaz.school.tutors.application.TutorDirectoryModels.SearchOrdering;
import com.nemaz.school.tutors.application.TutorDirectoryModels.SearchResult;
import com.nemaz.school.tutors.application.TutorModels.LanguageView;
import com.nemaz.school.tutors.application.TutorModels.ListingStatus;
import com.nemaz.school.tutors.application.TutorModels.Proficiency;
import com.nemaz.school.tutors.application.TutorModels.VerificationStatus;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What a family sees of the tutor directory (M26): search, one profile, the reference lists for the filters, and the tutor's own
 * preview. Read-only.
 *
 * <ul>
 * <li><b>Who:</b> {@link TutorDirectoryAccess#requireBrowser}: verified adults of the tutor's country only; students are 404.</li>
 * <li><b>Which tutors:</b> {@link TutorDirectoryAccess#VISIBLE} (verified, approved for listing, not suspended, an active plain
 * account) in the caller's country with the directory on. Everything a card or a profile shows comes from the tutor's profile as
 * the reviewers approved it: headline, bio and photo are held back from families the moment they change, because a changed
 * listing is no longer LISTED.</li>
 * <li><b>Order:</b> relevance of the words to the tutor's name, headline and subjects, then the week of the latest change, then a
 * daily rotation. There is no other factor and no paid placement; the factors are returned with every page.</li>
 * <li><b>Against scraping:</b> sign-in, a verified adult, 60 searches an hour and 300 a day, at most 20 results a page, no total
 * count, no export, no contact data in any answer.</li>
 * </ul>
 */
@Service
@Transactional(readOnly = true)
public class TutorDirectoryService {

	/** Most cards one page returns. */
	public static final int MAX_PAGE = 20;

	private static final int REFERENCE_PER_HOUR = 300;

	private static final int MAX_AREAS = 200;

	private static final Pattern LANGUAGE = Pattern.compile("^[A-Za-z]{2,3}([-_][A-Za-z0-9]{2,8})?$");

	private static final SearchOrdering ORDERING = new SearchOrdering(
			List.of(OrderingFactor.RELEVANCE, OrderingFactor.RECENT_ACTIVITY, OrderingFactor.DAILY_ROTATION), false);

	/** What the caller asked for. */
	public record SearchQuery(String q, UUID subjectId, UUID levelId, String language, UUID areaId, DeliveryMode mode, AgeGroup ageGroup, Long minRate,
			Long maxRate, String currencyCode, RateUnit rateUnit, Integer day, Boolean acceptingOnly, String cursor, Integer limit) {
	}

	private final JdbcClient jdbc;

	private final TutorDirectoryAccess access;

	private final TutorAccess tutors;

	private final TutorDirectoryData data;

	private final CurriculumCatalog catalog;

	private final RateLimiter limiter;

	private final ListingSettings limits;

	private final TutorSubscriptions subscriptions;

	private final Clock clock;

	TutorDirectoryService(JdbcClient jdbc, TutorDirectoryAccess access, TutorAccess tutors, TutorDirectoryData data, CurriculumCatalog catalog,
			RateLimiter limiter, ListingSettings limits, TutorSubscriptions subscriptions, Clock clock) {
		this.limits = limits;
		this.subscriptions = subscriptions;
		this.jdbc = jdbc;
		this.access = access;
		this.tutors = tutors;
		this.data = data;
		this.catalog = catalog;
		this.limiter = limiter;
		this.clock = clock;
	}

	// --- capabilities ------------------------------------------------------------------------------

	/** Always answers for an adult: enabled=false means show nothing. A student's account is 404. */
	public DirectoryCapabilities capabilities(CurrentUser user) {
		this.access.refuseStudents(user.userId());
		String country = this.access.countryOf(user.userId());
		boolean enabled = this.tutors.enabled(country);
		boolean mayUse = enabled && this.access.verifiedAdult(user.userId());
		return new DirectoryCapabilities(enabled, country, mayUse, (enabled && !mayUse) ? "NOT_VERIFIED_ADULT" : null, ORDERING, MAX_PAGE);
	}

	// --- search ------------------------------------------------------------------------------------

	public SearchResult search(CurrentUser user, SearchQuery q) {
		Audience audience = this.access.requireBrowser(user);
		this.limiter.consume("tutor-directory-search", user.userId().toString(), this.limits.searchPerHour(audience.countryCode()), Duration.ofHours(1), RATE_CODE, RateLimiter.FailureMode.CLOSED);
		this.limiter.consume("tutor-directory-search-day", user.userId().toString(), this.limits.searchPerDay(audience.countryCode()), Duration.ofDays(1), RATE_CODE,
				RateLimiter.FailureMode.CLOSED);
		int size = (q.limit() == null) ? MAX_PAGE : Math.max(1, Math.min(MAX_PAGE, q.limit()));
		String text = (q.q() == null) ? null : PlainText.clean(q.q()).toLowerCase(Locale.ROOT);
		if (text != null && text.isEmpty()) {
			text = null;
		}
		if (text != null && (PlainText.length(text) < 2 || PlainText.length(text) > 80)) {
			throw ApiException.badRequest("tutor.search_invalid");
		}
		if ((q.minRate() != null && q.minRate() < 0) || (q.maxRate() != null && q.maxRate() < 0)
				|| (q.minRate() != null && q.maxRate() != null && q.minRate() > q.maxRate()) || (q.day() != null && (q.day() < 1 || q.day() > 7))
				|| (q.language() != null && !LANGUAGE.matcher(q.language()).matches())) {
			throw ApiException.badRequest("tutor.search_invalid");
		}
		Map<String, Object> params = new LinkedHashMap<>();
		StringBuilder with = new StringBuilder();
		StringBuilder where = new StringBuilder();
		params.put("country", audience.countryCode());
		if (q.mode() == DeliveryMode.ONLINE) {
			where.append(" and p.teaches_online");
		}
		else if (q.mode() == DeliveryMode.IN_PERSON) {
			where.append(" and p.teaches_in_person");
		}
		if (q.language() != null) {
			where.append(" and exists (select 1 from tutor_languages l where l.tutor_id = p.user_id and l.language_code = :lang)");
			params.put("lang", q.language().replace('_', '-').toLowerCase(Locale.ROOT));
		}
		if (q.subjectId() != null || q.levelId() != null) {
			StringBuilder subject = new StringBuilder(" and exists (select 1 from tutor_subjects s where s.tutor_id = p.user_id");
			if (q.subjectId() != null) {
				subject.append(" and s.curriculum_subject_id = :subjectId");
				params.put("subjectId", q.subjectId());
			}
			if (q.levelId() != null) {
				CurriculumCatalog.LevelBounds bounds = this.catalog.boundsOf(q.levelId()).orElse(null);
				if (bounds == null) {
					subject.append(" and false");
				}
				else {
					subject.append(" and s.level_from_id in (:below) and coalesce(s.level_to_id, s.level_from_id) in (:above)");
					params.put("below", bounds.atOrBelow());
					params.put("above", bounds.atOrAbove());
				}
			}
			where.append(subject).append(')');
		}
		if (q.areaId() != null) {
			with.append("""
					with recursive area_tree as (
					  select id from administrative_areas where id = :areaId and country_code = :country
					  union all
					  select c.id from administrative_areas c join area_tree t on c.parent_id = t.id) """);
			where.append(" and exists (select 1 from tutor_locations tl where tl.tutor_id = p.user_id and tl.administrative_area_id in (select id from area_tree))");
			params.put("areaId", q.areaId());
		}
		if (q.ageGroup() != null) {
			where.append(" and cast(:age as text) = any(p.age_groups)");
			params.put("age", q.ageGroup().name());
		}
		if (q.minRate() != null || q.maxRate() != null || q.rateUnit() != null) {
			String currency = (q.currencyCode() != null) ? q.currencyCode().toUpperCase(Locale.ROOT)
					: this.jdbc.sql("select default_currency_code from countries where code = :c").param("c", audience.countryCode()).query(String.class).single().trim();
			where.append(" and p.rate_from_minor is not null and p.currency_code = :currency");
			params.put("currency", currency);
			if (q.minRate() != null) {
				where.append(" and p.rate_from_minor >= :minRate");
				params.put("minRate", q.minRate());
			}
			if (q.maxRate() != null) {
				where.append(" and p.rate_from_minor <= :maxRate");
				params.put("maxRate", q.maxRate());
			}
			if (q.rateUnit() != null) {
				where.append(" and p.rate_unit = :unit");
				params.put("unit", q.rateUnit().name());
			}
		}
		if (q.day() != null) {
			where.append(" and exists (select 1 from tutor_availability a where a.tutor_id = p.user_id and a.is_active and a.day_of_week = :day)");
			params.put("day", q.day());
		}
		if (Boolean.TRUE.equals(q.acceptingOnly())) {
			where.append(" and p.accepting_learners");
		}
		String relevance = "0";
		StringBuilder outer = new StringBuilder(" where true");
		if (text != null) {
			relevance = """
					greatest(
					  coalesce((select max(case when lower(s.subject_name) like :like escape '\\' then 100
					                            else round(similarity(lower(s.subject_name), :text) * 100)::int end)
					              from tutor_subjects s where s.tutor_id = p.user_id
					               and (lower(s.subject_name) like :like escape '\\' or lower(s.subject_name) % :text)), 0),
					  case when lower(u.display_name) like :like escape '\\' then 80
					       when lower(u.display_name) % :text then round(similarity(lower(u.display_name), :text) * 100)::int else 0 end,
					  case when lower(coalesce(p.headline, '')) like :like escape '\\' then 70
					       when lower(coalesce(p.headline, '')) % :text then round(similarity(lower(coalesce(p.headline, '')), :text) * 100)::int else 0 end)""";
			params.put("text", text);
			params.put("like", "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
			outer.append(" and r.relevance > 0");
		}
		String seed = LocalDate.ofInstant(this.clock.instant(), ZoneOffset.UTC).toString();
		if (q.cursor() != null) {
			List<String> c = Cursors.decode(q.cursor(), 5);
			try {
				params.put("cRel", Integer.parseInt(c.get(0)));
				params.put("cAct", Long.parseLong(c.get(1)));
				params.put("cTie", c.get(2));
				params.put("cId", UUID.fromString(c.get(3)));
			}
			catch (IllegalArgumentException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
			if (c.get(4).length() != 10) {
				throw ApiException.badRequest("invalid_cursor");
			}
			seed = c.get(4);
			outer.append(" and (r.relevance < :cRel or (r.relevance = :cRel and (r.act < :cAct or (r.act = :cAct")
				.append(" and (r.tie > :cTie or (r.tie = :cTie and r.user_id > :cId))))))");
		}
		params.put("seed", seed);
		params.put("listingNow", this.access.now());
		params.put("n", size + 1);
		String sql = with + " select r.* from (select p.user_id, u.display_name, p.headline, p.photo_media_id, p.years_experience, p.teaches_online, "
				+ "p.teaches_in_person, p.rate_from_minor, p.rate_unit, p.currency_code, p.accepting_learners, " + relevance + " as relevance, "
				+ "floor(extract(epoch from p.last_active_at) / 604800)::bigint as act, md5(p.user_id::text || cast(:seed as text)) as tie "
				+ "from tutor_profiles p join users u on u.id = p.user_id where p.country_code = :country and " + TutorDirectoryAccess.VISIBLE + where
				+ ") r" + outer + " order by r.relevance desc, r.act desc, r.tie, r.user_id limit :n";
		record Row(UUID id, String name, String headline, UUID photo, Integer years, boolean online, boolean inPerson, RateView rate, boolean accepting,
				int relevance, long act, String tie) {
		}
		List<Row> rows = this.jdbc.sql(sql).params(params).query((rs, i) -> new Row(Rows.uuid(rs, "user_id"), rs.getString("display_name"),
				rs.getString("headline"), Rows.uuid(rs, "photo_media_id"), Rows.integer(rs, "years_experience"), rs.getBoolean("teaches_online"),
				rs.getBoolean("teaches_in_person"), TutorDirectoryData.rate(rs), rs.getBoolean("accepting_learners"), rs.getInt("relevance"), rs.getLong("act"),
				rs.getString("tie"))).list();
		boolean more = rows.size() > size;
		List<Row> page = more ? rows.subList(0, size) : rows;
		List<UUID> ids = page.stream().map(Row::id).toList();
		Map<UUID, List<String>> subjects = new LinkedHashMap<>();
		Map<UUID, List<String>> languages = new LinkedHashMap<>();
		if (!ids.isEmpty()) {
			this.jdbc.sql("select tutor_id, subject_name from tutor_subjects where tutor_id in (:ids) order by tutor_id, lower(subject_name), id")
				.param("ids", ids)
				.query((rs, i) -> {
					subjects.computeIfAbsent(Rows.uuid(rs, "tutor_id"), (k) -> new ArrayList<>()).add(rs.getString("subject_name"));
					return null;
				})
				.list();
			this.jdbc.sql("select tutor_id, language_code from tutor_languages where tutor_id in (:ids) order by tutor_id, language_code")
				.param("ids", ids)
				.query((rs, i) -> {
					languages.computeIfAbsent(Rows.uuid(rs, "tutor_id"), (k) -> new ArrayList<>()).add(rs.getString("language_code"));
					return null;
				})
				.list();
		}
		Map<UUID, List<AreaRef>> areas = this.data.areasOf(ids);
		List<DirectoryCard> cards = new ArrayList<>();
		for (Row row : page) {
			cards.add(new DirectoryCard(row.id(), row.name(), row.photo(), true, row.headline(), row.years(), subjects.getOrDefault(row.id(), List.of()),
					languages.getOrDefault(row.id(), List.of()), areas.getOrDefault(row.id(), List.of()), row.online(), row.inPerson(), row.rate(),
					row.accepting(), row.relevance(), LocalDate.ofEpochDay(row.act() * 7)));
		}
		String next = null;
		if (more) {
			Row last = page.getLast();
			next = Cursors.encode(Integer.toString(last.relevance()), Long.toString(last.act()), last.tie(), last.id().toString(), seed);
		}
		return new SearchResult(cards, next, ORDERING);
	}

	// --- one profile -------------------------------------------------------------------------------

	/** The public profile of one tutor in the directory; 404 {@code tutor.directory_not_found} for anybody else, however it fails. */
	public DirectoryProfile profile(CurrentUser user, UUID tutorId) {
		Audience audience = this.access.requireBrowser(user);
		this.limiter.consume("tutor-directory-profile", user.userId().toString(), this.limits.profileReadsPerHour(audience.countryCode()), Duration.ofHours(1), RATE_CODE,
				RateLimiter.FailureMode.CLOSED);
		boolean listed = this.jdbc.sql("""
				select exists (select 1 from tutor_profiles p join users u on u.id = p.user_id
				                where p.user_id = :id and p.country_code = :country and\s""" + TutorDirectoryAccess.VISIBLE + ")")
			.param("id", tutorId)
			.param("country", audience.countryCode())
			.param("listingNow", this.access.now())
			.query(Boolean.class)
			.single();
		if (!listed) {
			throw ApiException.notFound("tutor.directory_not_found");
		}
		return build(tutorId);
	}

	/** The profile of a tutor as families read it, whatever its state (the callers decide whether it may be seen). */
	private DirectoryProfile build(UUID tutorId) {
		record Head(String name, String headline, String bio, Integer years, UUID photo) {
		}
		Head head = this.jdbc.sql("""
				select u.display_name, p.headline, p.bio, p.years_experience, p.photo_media_id from tutor_profiles p join users u on u.id = p.user_id
				 where p.user_id = :id""")
			.param("id", tutorId)
			.query((rs, i) -> new Head(rs.getString("display_name"), rs.getString("headline"), rs.getString("bio"), Rows.integer(rs, "years_experience"),
					Rows.uuid(rs, "photo_media_id")))
			.single();
		List<LanguageView> languages = this.jdbc.sql("select language_code, proficiency from tutor_languages where tutor_id = :t order by language_code")
			.param("t", tutorId)
			.query((rs, i) -> new LanguageView(rs.getString("language_code"), Proficiency.valueOf(rs.getString("proficiency"))))
			.list();
		return new DirectoryProfile(tutorId, head.name(), head.photo(), true, head.headline(), head.bio(), head.years(), this.data.directorySubjects(tutorId),
				languages, this.data.locations(tutorId), this.data.settings(tutorId), this.data.availability(tutorId, true));
	}

	// --- the tutor's own preview -------------------------------------------------------------------

	/** The caller's own listing as families would see it, with the reasons it is not in the directory yet (if it is not). */
	public DirectoryPreview preview(CurrentUser user) {
		Profile p = this.tutors.requireOwn(user.userId());
		String account = this.jdbc.sql("select status from users where id = :id and deleted_at is null").param("id", user.userId()).query(String.class)
			.optional().orElse("DELETED");
		List<HiddenReason> reasons = new ArrayList<>();
		if (p.verification() == VerificationStatus.SUSPENDED) {
			reasons.add(HiddenReason.SUSPENDED);
		}
		else if (p.verification() != VerificationStatus.VERIFIED) {
			reasons.add(HiddenReason.NOT_VERIFIED);
		}
		if (p.listing() == ListingStatus.SUSPENDED) {
			reasons.add(HiddenReason.SUSPENDED);
		}
		else if (p.listing() != ListingStatus.LISTED) {
			reasons.add(HiddenReason.LISTING_NOT_APPROVED);
		}
		if (!"ACTIVE".equals(account)) {
			reasons.add(HiddenReason.ACCOUNT_INACTIVE);
		}
		TutorSubscription run = this.subscriptions.current(user.userId()).orElse(null);
		if (run == null) {
			reasons.add(HiddenReason.NO_SUBSCRIPTION);
		}
		else if (!ListingPeriods.inForce(run, this.clock.instant())) {
			reasons.add(HiddenReason.SUBSCRIPTION_ENDED);
		}
		return new DirectoryPreview(reasons.isEmpty(), reasons.stream().distinct().toList(), build(user.userId()));
	}

	// --- reference lists ---------------------------------------------------------------------------

	/** The areas of the caller's country: the top level, or the children of {@code parentId} (a parent of another country is empty). */
	public AreaOptions areas(CurrentUser user, UUID parentId) {
		Audience audience = this.access.requireReference(user);
		this.limiter.consume("tutor-directory-reference", user.userId().toString(), REFERENCE_PER_HOUR, Duration.ofHours(1), RATE_CODE,
				RateLimiter.FailureMode.CLOSED);
		var sql = this.jdbc.sql("""
				select id, parent_id, level, code, name_i18n::text as name from administrative_areas
				 where country_code = :c and""" + ((parentId == null) ? " parent_id is null" : " parent_id = :p") + " order by code, id limit :n")
			.param("c", audience.countryCode())
			.param("n", MAX_AREAS);
		if (parentId != null) {
			sql = sql.param("p", parentId);
		}
		List<AreaOption> areas = sql.query((rs, i) -> new AreaOption(Rows.uuid(rs, "id"), Rows.uuid(rs, "parent_id"), rs.getInt("level"), rs.getString("code"),
				this.data.labels(rs.getString("name")))).list();
		return new AreaOptions(audience.countryCode(), areas);
	}

	/** The national curriculum's subjects and levels offered to the caller's country today. */
	public CurriculumOptions curriculum(CurrentUser user) {
		Audience audience = this.access.requireReference(user);
		this.limiter.consume("tutor-directory-reference", user.userId().toString(), REFERENCE_PER_HOUR, Duration.ofHours(1), RATE_CODE,
				RateLimiter.FailureMode.CLOSED);
		List<CurriculumSubjectOption> subjects = this.catalog.subjectsFor(audience.countryCode())
			.stream()
			.map((s) -> new CurriculumSubjectOption(s.id(), s.versionId(), s.code(), s.name()))
			.toList();
		List<CurriculumLevelOption> levels = this.catalog.levelsFor(audience.countryCode())
			.stream()
			.map((l) -> new CurriculumLevelOption(l.id(), l.versionId(), l.code(), l.name(), l.sequence()))
			.toList();
		return new CurriculumOptions(audience.countryCode(), subjects, levels);
	}

	/** The problem code of every directory rate limit. */
	static final String RATE_CODE = TutorVerificationService.RATE_CODE;

}
