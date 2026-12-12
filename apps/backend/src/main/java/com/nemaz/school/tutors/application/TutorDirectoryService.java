package com.nemaz.school.tutors.application;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.CursorPage;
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
import com.nemaz.school.tutors.application.TutorDirectoryModels.CardService;
import com.nemaz.school.tutors.application.TutorDirectoryModels.CurriculumLevelOption;
import com.nemaz.school.tutors.application.TutorDirectoryModels.CurriculumOptions;
import com.nemaz.school.tutors.application.TutorDirectoryModels.CurriculumSubjectOption;
import com.nemaz.school.tutors.application.TutorDirectoryModels.DeliveryMode;
import com.nemaz.school.tutors.application.TutorDirectoryModels.DirectoryCapabilities;
import com.nemaz.school.tutors.application.TutorDirectoryModels.DirectoryCard;
import com.nemaz.school.tutors.application.TutorDirectoryModels.DirectoryPreview;
import com.nemaz.school.tutors.application.TutorDirectoryModels.DirectoryProfile;
import com.nemaz.school.tutors.application.TutorDirectoryModels.HiddenReason;
import com.nemaz.school.tutors.application.TutorDirectoryModels.ListingMode;
import com.nemaz.school.tutors.application.TutorDirectoryModels.OrderingFactor;
import com.nemaz.school.tutors.application.TutorDirectoryModels.RateUnit;
import com.nemaz.school.tutors.application.TutorDirectoryModels.RateView;
import com.nemaz.school.tutors.application.TutorDirectoryModels.SearchOrdering;
import com.nemaz.school.tutors.application.TutorDirectoryModels.SearchResult;
import com.nemaz.school.tutors.application.TutorModels.LanguageView;
import com.nemaz.school.tutors.application.TutorModels.ListingStatus;
import com.nemaz.school.tutors.application.TutorModels.Proficiency;
import com.nemaz.school.tutors.application.TutorModels.VerificationStatus;
import com.nemaz.school.tutors.application.TutorServiceModels.PriceView;
import com.nemaz.school.tutors.application.TutorServiceModels.ServiceDelivery;
import com.nemaz.school.tutors.application.TutorServiceModels.ServiceMedia;
import com.nemaz.school.tutors.application.TutorServiceModels.TeachingType;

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

	/**
	 * What the caller asked for. The service filters (M44) all describe <b>one</b> ACTIVE service of the tutor: {@code teachingType},
	 * {@code deliveryMode}, {@code mediaFormat}, {@code duration} and the price range {@code minPrice}/{@code maxPrice}. A price is the
	 * price of a lesson in minor units of the currency: <b>at the chosen {@code duration} when one is given, else normalised to 60
	 * minutes</b> ({@code price x 60 / length}), so lessons of different lengths compare. {@code timeFrom}/{@code timeTo} (with the
	 * optional {@code day}) are a window in the tutor's own time; {@code areaId} with {@code deliveryMode=HOME} narrows to the places of
	 * the tutor's home services. The older {@code mode}, {@code minRate}/{@code maxRate} and {@code rateUnit} keep reading the profile's
	 * summary.
	 */
	public record SearchQuery(String q, UUID subjectId, UUID levelId, String language, UUID areaId, DeliveryMode mode, AgeGroup ageGroup, Long minRate,
			Long maxRate, String currencyCode, RateUnit rateUnit, Integer day, Boolean acceptingOnly, String cursor, Integer limit, TeachingType teachingType,
			ServiceDelivery deliveryMode, ServiceMedia mediaFormat, Integer duration, Long minPrice, Long maxPrice, LocalTime timeFrom, LocalTime timeTo) {
	}

	private final JdbcClient jdbc;

	private final TutorDirectoryAccess access;

	private final TutorAccess tutors;

	private final TutorDirectoryData data;

	private final CurriculumCatalog catalog;

	private final RateLimiter limiter;

	private final ListingSettings limits;

	private final TutorSubscriptions subscriptions;

	private final TutorServiceReads serviceReads;

	private final TutoringSettings marketplace;

	private final Clock clock;

	/** M47: the group classes of the booking module (the GROUP filter, the card's count, the profile's classes); none: nothing offered. */
	private final List<com.nemaz.school.tutors.GroupClassDirectory> groupClasses;

	/** How many of a tutor's group classes the profile lists. */
	private static final int PROFILE_GROUP_CLASSES = 10;

	/** M50: what families said about tutors (rating, recently booked, public reviews); none: nothing shown. Never read by the ordering. */
	private final List<com.nemaz.school.tutors.TutorRatings> ratings;

	TutorDirectoryService(JdbcClient jdbc, TutorDirectoryAccess access, TutorAccess tutors, TutorDirectoryData data, CurriculumCatalog catalog,
			RateLimiter limiter, ListingSettings limits, TutorSubscriptions subscriptions, TutorServiceReads serviceReads, TutoringSettings marketplace,
			Clock clock, List<com.nemaz.school.tutors.GroupClassDirectory> groupClasses, List<com.nemaz.school.tutors.TutorRatings> ratings) {
		this.groupClasses = groupClasses;
		this.ratings = ratings;
		this.serviceReads = serviceReads;
		this.marketplace = marketplace;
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
		return new DirectoryCapabilities(enabled, country, mayUse, (enabled && !mayUse) ? "NOT_VERIFIED_ADULT" : null, ORDERING, MAX_PAGE,
				this.marketplace.durations(country));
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
		if ((q.minPrice() != null && q.minPrice() < 0) || (q.maxPrice() != null && q.maxPrice() < 0)
				|| (q.minPrice() != null && q.maxPrice() != null && q.minPrice() > q.maxPrice()) || (q.duration() != null && (q.duration() < 5 || q.duration() > 480))
				|| (q.timeFrom() == null) != (q.timeTo() == null) || (q.timeFrom() != null && !q.timeTo().isAfter(q.timeFrom()))) {
			throw ApiException.badRequest("tutor.search_invalid");
		}
		Map<String, Object> params = new LinkedHashMap<>();
		StringBuilder with = new StringBuilder();
		StringBuilder where = new StringBuilder();
		params.put("country", audience.countryCode());
		boolean homeOn = this.marketplace.homeEnabled(audience.countryCode());
		params.put("homeOn", homeOn);
		// the filters that describe one ACTIVE service of the tutor (type, delivery mode, media format, length, price, area of a home service)
		boolean serviceFilter = q.teachingType() != null || q.deliveryMode() != null || q.mediaFormat() != null || q.duration() != null || q.minPrice() != null
				|| q.maxPrice() != null;
		boolean homeArea = q.areaId() != null && q.deliveryMode() == ServiceDelivery.HOME;
		if (q.teachingType() == TeachingType.GROUP) {
			// M47: tutors with a published group class that takes enrolments now (the booking module's one definition, as a subquery)
			List<String> predicates = new ArrayList<>();
			for (com.nemaz.school.tutors.GroupClassDirectory directory : this.groupClasses) {
				directory.offeringPredicate(audience.countryCode()).ifPresent(predicates::add);
			}
			if (predicates.isEmpty()) {
				where.append(" and false");
			}
			else {
				where.append(" and (").append(String.join(" or ", predicates)).append(')');
				params.put(com.nemaz.school.tutors.GroupClassDirectory.COUNTRY_PARAM, audience.countryCode());
				params.put(com.nemaz.school.tutors.GroupClassDirectory.NOW_PARAM, java.sql.Timestamp.from(this.clock.instant()));
			}
		}
		else if (serviceFilter || homeArea) {
			StringBuilder service = new StringBuilder(
					" and exists (select 1 from tutor_services sv" + ((q.duration() != null || q.minPrice() != null || q.maxPrice() != null)
							? " join tutor_service_prices sp on sp.service_id = sv.id" : "")
							+ " where sv.tutor_id = p.user_id and sv.status = 'ACTIVE' and (sv.delivery_mode <> 'HOME' or :homeOn)");
			if (q.deliveryMode() != null) {
				service.append(" and sv.delivery_mode = :svMode");
				params.put("svMode", q.deliveryMode().name());
			}
			if (q.mediaFormat() != null) {
				service.append(" and sv.media_format = :svMedia");
				params.put("svMedia", q.mediaFormat().name());
			}
			if (q.duration() != null) {
				service.append(" and sp.duration_minutes = :svDuration");
				params.put("svDuration", q.duration());
			}
			if (q.minPrice() != null || q.maxPrice() != null) {
				String currency = (q.currencyCode() != null) ? q.currencyCode().toUpperCase(Locale.ROOT) : countryCurrency(audience.countryCode());
				service.append(" and sp.currency_code = :svCurrency");
				params.put("svCurrency", currency);
				// the price of the chosen length, else normalised to 60 minutes
				String price = (q.duration() != null) ? "sp.price_minor" : "(sp.price_minor * 60.0 / sp.duration_minutes)";
				if (q.minPrice() != null) {
					service.append(" and ").append(price).append(" >= :svMin");
					params.put("svMin", q.minPrice());
				}
				if (q.maxPrice() != null) {
					service.append(" and ").append(price).append(" <= :svMax");
					params.put("svMax", q.maxPrice());
				}
			}
			if (homeArea) {
				service.append(" and exists (select 1 from tutor_service_locations sl join tutor_locations sloc on sloc.id = sl.tutor_location_id"
						+ " where sl.service_id = sv.id and sloc.administrative_area_id in (select id from area_tree))");
			}
			where.append(service).append(')');
		}
		if (q.timeFrom() != null) {
			// a weekly window of the tutor (their own time) that overlaps the asked one, on the asked day when there is one
			where.append(" and exists (select 1 from tutor_availability av where av.tutor_id = p.user_id and av.is_active"
					+ " and av.start_time < :timeTo and av.end_time > :timeFrom" + ((q.day() != null) ? " and av.day_of_week = :dayOfWeek" : "") + ")");
			params.put("timeFrom", q.timeFrom());
			params.put("timeTo", q.timeTo());
			if (q.day() != null) {
				params.put("dayOfWeek", q.day());
			}
		}
		if (q.mode() == DeliveryMode.ONLINE) {
			where.append(" and p.teaches_online");
		}
		else if (q.mode() == DeliveryMode.IN_PERSON) {
			// a tutor with services is in person only through a HOME service, which counts while home tutorials are on
			where.append(" and p.teaches_in_person and (:homeOn or not exists (select 1 from tutor_services hs where hs.tutor_id = p.user_id))");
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
			if (!homeArea) {
				where.append(" and exists (select 1 from tutor_locations tl where tl.tutor_id = p.user_id and tl.administrative_area_id in (select id from area_tree))");
			}
			params.put("areaId", q.areaId());
		}
		if (q.ageGroup() != null) {
			where.append(" and cast(:age as text) = any(p.age_groups)");
			params.put("age", q.ageGroup().name());
		}
		if (q.minRate() != null || q.maxRate() != null || q.rateUnit() != null) {
			String currency = (q.currencyCode() != null) ? q.currencyCode().toUpperCase(Locale.ROOT) : countryCurrency(audience.countryCode());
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
		List<CardRow> rows = this.jdbc.sql(sql).params(params).query(TutorDirectoryService::cardRow).list();
		boolean more = rows.size() > size;
		List<CardRow> page = more ? rows.subList(0, size) : rows;
		List<DirectoryCard> cards = cards(page, audience.countryCode(), user.userId());
		String next = null;
		if (more) {
			CardRow last = page.getLast();
			next = Cursors.encode(Integer.toString(last.relevance()), Long.toString(last.act()), last.tie(), last.id().toString(), seed);
		}
		return new SearchResult(cards, next, ORDERING);
	}

	/** The columns of a card's tutor row (what the search and the saved list select) and the ordering factors of the search. */
	record CardRow(UUID id, String name, String headline, UUID photo, Integer years, boolean online, boolean inPerson, RateView rate, boolean accepting,
			int relevance, long act, String tie) {
	}

	/** The select list of a card row: the aliases {@code p} (tutor_profiles) and {@code u} (users); the query adds the columns {@code relevance}, {@code act} and {@code tie}. */
	static final String CARD_COLUMNS = "p.user_id, u.display_name, p.headline, p.photo_media_id, p.years_experience, p.teaches_online, "
			+ "p.teaches_in_person, p.rate_from_minor, p.rate_unit, p.currency_code, p.accepting_learners";

	static CardRow cardRow(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		return new CardRow(Rows.uuid(rs, "user_id"), rs.getString("display_name"), rs.getString("headline"), Rows.uuid(rs, "photo_media_id"),
				Rows.integer(rs, "years_experience"), rs.getBoolean("teaches_online"), rs.getBoolean("teaches_in_person"), TutorDirectoryData.rate(rs),
				rs.getBoolean("accepting_learners"), rs.getInt("relevance"), rs.getLong("act"), rs.getString("tie"));
	}

	/** The cards of rows already chosen as visible: subjects, languages, areas, services and the starting price are read for the whole page at once. */
	List<DirectoryCard> cards(List<CardRow> page, String country, UUID viewer) {
		List<UUID> ids = page.stream().map(CardRow::id).toList();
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
		Map<UUID, List<CardService>> offered = this.serviceReads.cardServices(ids, country);
		Map<UUID, PriceView> startingPrices = this.serviceReads.startingPrices(ids, country);
		Map<UUID, List<TutorDirectoryModels.DirectorySubject>> levels = this.data.directorySubjectsOf(ids);
		Map<UUID, List<Integer>> days = this.data.availableDays(ids);
		// one query for the whole page: which of these tutors the caller saved
		java.util.Set<UUID> saved = new java.util.HashSet<>();
		if (viewer != null && !ids.isEmpty()) {
			saved.addAll(this.jdbc.sql("select tutor_id from tutor_saves where user_id = :u and tutor_id in (:ids)").param("u", viewer).param("ids", ids).query(UUID.class).list());
		}
		Map<UUID, Integer> groupCounts = new java.util.HashMap<>();
		if (!ids.isEmpty()) {
			for (com.nemaz.school.tutors.GroupClassDirectory directory : this.groupClasses) {
				directory.summaries(ids, country, this.clock.instant(), Integer.MAX_VALUE).forEach((tutor, list) -> groupCounts.merge(tutor, list.size(), Integer::sum));
			}
		}
		Map<UUID, com.nemaz.school.tutors.TutorRatings.Summary> said = ratingsOf(ids, country);
		List<DirectoryCard> cards = new ArrayList<>();
		for (CardRow row : page) {
			List<CardService> services = offered.getOrDefault(row.id(), List.of());
			cards.add(new DirectoryCard(row.id(), row.name(), row.photo(), true, row.headline(), row.years(), subjects.getOrDefault(row.id(), List.of()),
					languages.getOrDefault(row.id(), List.of()), areas.getOrDefault(row.id(), List.of()), row.online(), row.inPerson(), row.rate(),
					row.accepting(), row.relevance(), LocalDate.ofEpochDay(row.act() * 7), services, startingPrices.get(row.id()),
					services.stream().map(CardService::mediaFormat).filter(java.util.Objects::nonNull).distinct().sorted().toList(),
					levels.getOrDefault(row.id(), List.of()), days.getOrDefault(row.id(), List.of()), saved.contains(row.id()),
					groupCounts.getOrDefault(row.id(), 0), ratingOf(said.get(row.id())), recentlyBookedOf(said.get(row.id()))));
		}
		return cards;
	}

	/** M50: the rating and the recently-booked count of these tutors, from the booking module (empty while reviews are off). */
	private Map<UUID, com.nemaz.school.tutors.TutorRatings.Summary> ratingsOf(java.util.Collection<UUID> ids, String country) {
		Map<UUID, com.nemaz.school.tutors.TutorRatings.Summary> found = new java.util.HashMap<>();
		if (ids.isEmpty()) {
			return found;
		}
		for (com.nemaz.school.tutors.TutorRatings source : this.ratings) {
			found.putAll(source.summaries(ids, country));
		}
		return found;
	}

	private static TutorDirectoryModels.DirectoryRating ratingOf(com.nemaz.school.tutors.TutorRatings.Summary summary) {
		return (summary == null || summary.rating() == null) ? null
				: new TutorDirectoryModels.DirectoryRating(summary.rating().average(), summary.rating().count());
	}

	private static Integer recentlyBookedOf(com.nemaz.school.tutors.TutorRatings.Summary summary) {
		return (summary == null) ? null : summary.recentlyBooked();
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
		return build(tutorId, audience.countryCode(), user.userId());
	}

	/** The profile of a tutor as families read it, whatever its state (the callers decide whether it may be seen). */
	private DirectoryProfile build(UUID tutorId, String country, UUID viewer) {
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
		com.nemaz.school.tutors.TutorRatings.Summary said = ratingsOf(List.of(tutorId), country).get(tutorId);
		return new DirectoryProfile(tutorId, head.name(), head.photo(), true, head.headline(), head.bio(), head.years(), this.data.directorySubjects(tutorId),
				languages, this.data.locations(tutorId), this.data.settings(tutorId), this.data.availability(tutorId, true),
				this.serviceReads.services(tutorId, country), this.serviceReads.qualifications(tutorId),
				this.jdbc.sql("select exists (select 1 from tutor_saves where user_id = :u and tutor_id = :t)").param("u", viewer).param("t", tutorId).query(Boolean.class).single(),
				this.data.zoneOf(tutorId, country).getId(), groupClassesOf(tutorId, country), ratingOf(said), recentlyBookedOf(said));
	}

	/**
	 * M50: the published reviews of one listed tutor, newest first (404 {@code tutor.directory_not_found} for anybody who may not see the
	 * tutor, exactly as the profile). An empty page while reviews are off in the country or the tutor has fewer reviews than the platform's
	 * minimum: a single family is never picked out.
	 */
	public CursorPage<TutorDirectoryModels.DirectoryReview> reviews(CurrentUser user, UUID tutorId, String cursor, Integer limit) {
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
		List<TutorDirectoryModels.DirectoryReview> items = new ArrayList<>();
		String next = null;
		for (com.nemaz.school.tutors.TutorRatings source : this.ratings) {
			com.nemaz.school.tutors.TutorRatings.ReviewPage page = source.reviews(tutorId, audience.countryCode(), cursor, limit);
			for (com.nemaz.school.tutors.TutorRatings.Review r : page.items()) {
				items.add(new TutorDirectoryModels.DirectoryReview(r.id(), r.authorRole(), r.ageBand(), r.gradeLabel(), r.grade(), r.subject(), r.rating(), r.body(),
						r.createdAt(), r.edited(), (r.reply() == null) ? null : new TutorDirectoryModels.DirectoryReviewReply(r.reply().body(), r.reply().at())));
			}
			next = page.nextCursor();
		}
		return new CursorPage<>(items, next);
	}

	/** M47: the tutor's group classes that take enrolments now, soonest first. */
	private List<TutorDirectoryModels.DirectoryGroupClass> groupClassesOf(UUID tutorId, String country) {
		List<TutorDirectoryModels.DirectoryGroupClass> found = new ArrayList<>();
		for (com.nemaz.school.tutors.GroupClassDirectory directory : this.groupClasses) {
			directory.summaries(List.of(tutorId), country, this.clock.instant(), PROFILE_GROUP_CLASSES)
				.getOrDefault(tutorId, List.of())
				.forEach((s) -> found.add(new TutorDirectoryModels.DirectoryGroupClass(s.classId(), s.title(), s.pricePerSessionMinor(), s.currencyCode(),
						s.sessionMinutes(), s.nextStartsAt())));
		}
		return found;
	}

	private String countryCurrency(String country) {
		return this.jdbc.sql("select default_currency_code from countries where code = :c").param("c", country).query(String.class).single().trim();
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
		// in a FREE directory (tutor_listing.mode) no run is asked for, so none is a reason
		boolean free = this.limits.free(p.countryCode());
		TutorSubscription run = this.subscriptions.current(user.userId()).orElse(null);
		if (!free && run == null) {
			reasons.add(HiddenReason.NO_SUBSCRIPTION);
		}
		else if (!free && !ListingPeriods.inForce(run, this.clock.instant())) {
			reasons.add(HiddenReason.SUBSCRIPTION_ENDED);
		}
		return new DirectoryPreview(reasons.isEmpty(), reasons.stream().distinct().toList(), free ? ListingMode.FREE : ListingMode.PAID,
				build(user.userId(), p.countryCode(), user.userId()));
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
