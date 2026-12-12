package com.nemaz.school.tutoring.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.curriculum.CurriculumCatalog;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;
import com.nemaz.school.tutoring.application.GroupModels.AgeGroup;
import com.nemaz.school.tutoring.application.GroupModels.ClassCard;
import com.nemaz.school.tutoring.application.GroupModels.ClassDetail;
import com.nemaz.school.tutoring.application.GroupModels.ClassPage;
import com.nemaz.school.tutoring.application.GroupModels.ClassTutor;
import com.nemaz.school.tutoring.application.GroupModels.AreaView;
import com.nemaz.school.tutoring.application.GroupModels.DeliveryMode;
import com.nemaz.school.tutoring.application.GroupModels.MediaFormat;
import com.nemaz.school.tutoring.application.GroupModels.PublicSection;
import com.nemaz.school.tutors.GroupClassDirectory;
import com.nemaz.school.tutors.GroupClassOffering;
import com.nemaz.school.tutors.TutorListingStatus;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The group classes families find (M47, docs 11 "Group classes" and "Class detail"), under the directory's rules: verified adults of the
 * country only ({@link GroupAudience#requireFamily}), the directory's anti-scraping limits (per person and hour and day for the search,
 * per hour for a class; the settings {@code tutor_directory.search_per_hour|search_per_day|profile_reads_per_hour}, buckets of their own,
 * fail closed), at most 20 cards a page, keyset paging, no total, and an order that never depends on money (relevance of the typed words
 * on the title and the subject, then a daily rotation).
 * <ul>
 * <li><b>What is offered</b> is one definition ({@link #OFFERED}): a PUBLISHED class of the visitor's country with at least one weekly time
 * OPEN or MIN_REACHED before its enrolment deadline and its first session, of a tutor the directory shows now
 * ({@link TutorListingStatus}: verified, listed, subscribed). The search, a class, the directory's {@code teachingType=GROUP} filter and the
 * profile's classes ({@link GroupClassDirectory}) all use it. A class that is not offered is 404 by id, whatever the reason.</li>
 * <li>Cards and the detail show the <b>approved</b> words only (a class whose words changed is back in review and not offered), the tutor
 * as the directory shows them, the price of a session and of each weekly time, and places left (the maximum minus held and paid
 * places): never a family, a child or a payment.</li>
 * </ul>
 */
@Service
@Transactional(readOnly = true)
public class GroupDirectoryService implements GroupClassDirectory {

	private static final int MAX_PAGE = 20;

	/** A weekly time that takes enrolments now (alias {@code s}; binds {@code :now}). */
	static final String SECTION_OFFERED = """
			s.status in ('OPEN', 'MIN_REACHED') and s.enrolment_deadline > :now
			and exists (select 1 from tutoring_group_sessions x1 where x1.section_id = s.id and x1.seq = 1 and x1.starts_at > :now)""";

	/** A class with a weekly time that takes enrolments now (alias {@code c}; binds {@code :now}); the tutor's visibility is asked apart. */
	static final String OFFERED = "c.status = 'PUBLISHED' and c.erased_at is null and (c.delivery_mode = 'ONLINE' or :homeOn)"
			+ " and exists (select 1 from tutoring_group_sections s where s.class_id = c.id and " + SECTION_OFFERED + ")";

	/** The search's filters. */
	public record SearchQuery(String q, UUID subjectId, UUID levelId, AgeGroup ageGroup, Long minPrice, Long maxPrice, String deliveryMode,
			MediaFormat mediaFormat, UUID tutorId, Integer day, LocalTime timeFrom, LocalTime timeTo, Boolean seatsAvailable, String cursor, Integer limit) {
	}

	private final JdbcClient jdbc;

	private final GroupAudience audience;

	private final LessonSettings lessonSettings;

	private final SettingsService settings;

	private final TutorListingStatus listings;

	private final CurriculumCatalog catalog;

	private final RateLimiter limiter;

	private final Clock clock;

	private final GroupClassOffering offering;

	GroupDirectoryService(JdbcClient jdbc, GroupAudience audience, LessonSettings lessonSettings, SettingsService settings, TutorListingStatus listings,
			CurriculumCatalog catalog, RateLimiter limiter, Clock clock, GroupClassOffering offering) {
		this.offering = offering;
		this.jdbc = jdbc;
		this.audience = audience;
		this.lessonSettings = lessonSettings;
		this.settings = settings;
		this.listings = listings;
		this.catalog = catalog;
		this.limiter = limiter;
		this.clock = clock;
	}

	private int limit(String key, String country, int fallback) {
		return this.settings.getInt(key, SettingScope.country(country)).orElse(fallback);
	}

	// --- the search ----------------------------------------------------------------------------------

	private record Row(UUID id, UUID tutorId, int relevance, String rotation) {
	}

	public ClassPage search(CurrentUser user, SearchQuery q) {
		String country = this.audience.requireFamily(user);
		String who = user.userId().toString();
		this.limiter.consume("tutoring-group-search", who, limit("tutor_directory.search_per_hour", country, 60), Duration.ofHours(1), GroupAudience.RATE_CODE,
				RateLimiter.FailureMode.CLOSED);
		this.limiter.consume("tutoring-group-search-day", who, limit("tutor_directory.search_per_day", country, 300), Duration.ofDays(1),
				GroupAudience.RATE_CODE, RateLimiter.FailureMode.CLOSED);
		int size = (q.limit() == null) ? MAX_PAGE : Math.max(1, Math.min(MAX_PAGE, q.limit()));
		String text = (q.q() == null) ? null : PlainText.clean(q.q()).toLowerCase(Locale.ROOT);
		if (text != null && text.isEmpty()) {
			text = null;
		}
		if ((text != null && (PlainText.length(text) < 2 || PlainText.length(text) > 80)) || (q.minPrice() != null && q.minPrice() < 0)
				|| (q.maxPrice() != null && q.maxPrice() < 0) || (q.minPrice() != null && q.maxPrice() != null && q.minPrice() > q.maxPrice())
				|| (q.day() != null && (q.day() < 1 || q.day() > 7)) || (q.timeFrom() == null) != (q.timeTo() == null)
				|| (q.timeFrom() != null && !q.timeTo().isAfter(q.timeFrom()))) {
			throw ApiException.badRequest("tutor.search_invalid");
		}
		Instant now = this.clock.instant();
		boolean homeOn = this.lessonSettings.homeEnabled(country);
		// M47d: HOME classes are found only where home tutorials are on too; any other delivery answers nothing
		// a search that does not say HOME asks for online classes (clients that know no home classes never see one)
		if (q.deliveryMode() != null && !"ONLINE".equals(q.deliveryMode()) && !("HOME".equals(q.deliveryMode()) && homeOn)) {
			return new ClassPage(List.of(), null);
		}
		Map<String, Object> params = new LinkedHashMap<>();
		params.put("country", country);
		params.put("now", Timestamp.from(now));
		params.put("homeOn", homeOn);
		StringBuilder section = new StringBuilder();
		if (q.day() != null) {
			section.append(" and s.day_of_week = :day");
			params.put("day", q.day());
		}
		if (q.timeFrom() != null) {
			section.append(" and s.start_time >= :timeFrom and s.start_time < :timeTo");
			params.put("timeFrom", q.timeFrom());
			params.put("timeTo", q.timeTo());
		}
		if (q.minPrice() != null) {
			section.append(" and s.price_per_session_minor >= :minPrice");
			params.put("minPrice", q.minPrice());
		}
		if (q.maxPrice() != null) {
			section.append(" and s.price_per_session_minor <= :maxPrice");
			params.put("maxPrice", q.maxPrice());
		}
		if (Boolean.TRUE.equals(q.seatsAvailable())) {
			section.append(" and ((select count(*) from tutoring_group_enrolments e where e.section_id = s.id"
					+ " and (e.status = 'CONFIRMED' or (e.status = 'HELD' and e.hold_expires_at > :now)))"
					+ " + (select count(*) from tutoring_group_places pl where pl.section_id = s.id and pl.status = 'ACCEPTED')) < s.max_learners");
		}
		StringBuilder where = new StringBuilder("where c.country_code = :country and c.status = 'PUBLISHED' and c.erased_at is null"
				+ " and (c.delivery_mode = 'ONLINE' or :homeOn)"
				+ " and exists (select 1 from tutoring_group_sections s where s.class_id = c.id and " + SECTION_OFFERED + section + ")");
		where.append(" and c.delivery_mode = :delivery");
		params.put("delivery", (q.deliveryMode() == null) ? "ONLINE" : q.deliveryMode());
		if (q.mediaFormat() != null) {
			where.append(" and c.media_format = :media");
			params.put("media", q.mediaFormat().name());
		}
		if (q.tutorId() != null) {
			where.append(" and c.tutor_id = :tutor");
			params.put("tutor", q.tutorId());
		}
		if (q.ageGroup() != null) {
			where.append(" and (c.age_groups is null or cast(:age as text) = any(c.age_groups))");
			params.put("age", q.ageGroup().name());
		}
		if (q.subjectId() != null || q.levelId() != null) {
			StringBuilder subject = new StringBuilder(" and exists (select 1 from tutor_subjects ts where ts.id = c.tutor_subject_id");
			if (q.subjectId() != null) {
				subject.append(" and ts.curriculum_subject_id = :subjectId");
				params.put("subjectId", q.subjectId());
			}
			if (q.levelId() != null) {
				CurriculumCatalog.LevelBounds bounds = this.catalog.boundsOf(q.levelId()).orElse(null);
				if (bounds == null) {
					subject.append(" and false");
				}
				else {
					subject.append(" and ts.level_from_id in (:below) and coalesce(ts.level_to_id, ts.level_from_id) in (:above)");
					params.put("below", bounds.atOrBelow());
					params.put("above", bounds.atOrAbove());
				}
			}
			where.append(subject).append(')');
		}
		String relevance = "0";
		if (text != null) {
			relevance = """
					greatest(
					  case when lower(c.title) like :like escape '\\' then 100
					       when lower(c.title) % :text then round(similarity(lower(c.title), :text) * 100)::int else 0 end,
					  coalesce((select case when lower(ts.subject_name) like :like escape '\\' then 90
					                        when lower(ts.subject_name) % :text then round(similarity(lower(ts.subject_name), :text) * 100)::int else 0 end
					              from tutor_subjects ts where ts.id = c.tutor_subject_id), 0))""";
			params.put("text", text);
			params.put("like", "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%");
		}
		String seed = LocalDate.ofInstant(now, ZoneOffset.UTC).toString();
		params.put("seed", seed);
		Integer cRel = null;
		String cRot = null;
		UUID cId = null;
		if (q.cursor() != null && !q.cursor().isBlank()) {
			List<String> parts = Cursors.decode(q.cursor(), 3);
			try {
				cRel = Integer.parseInt(parts.get(0));
				cRot = parts.get(1);
				cId = UUID.fromString(parts.get(2));
			}
			catch (RuntimeException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
		}
		// page through candidates by keyset; the tutors the directory does not show now are skipped (asked once per batch)
		String base = "select r.id, r.tutor_id, r.relevance, r.rotation from (select c.id, c.tutor_id, (" + relevance
				+ ") as relevance, md5(c.id::text || :seed) as rotation from tutoring_group_classes c " + where + ") r where "
				+ ((text != null) ? "r.relevance > 0" : "true");
		List<Row> found = new ArrayList<>();
		int guard = 0;
		while (found.size() <= size && guard++ < 10) {
			Map<String, Object> page = new HashMap<>(params);
			String keyset = "";
			if (cId != null) {
				keyset = " and (r.relevance < :cRel or (r.relevance = :cRel and (r.rotation, r.id) > (:cRot, :cId)))";
				page.put("cRel", cRel);
				page.put("cRot", cRot);
				page.put("cId", cId);
			}
			page.put("n", (size + 1) * 2);
			var statement = this.jdbc.sql(base + keyset + " order by r.relevance desc, r.rotation, r.id limit :n");
			for (var e : page.entrySet()) {
				statement = statement.param(e.getKey(), e.getValue());
			}
			List<Row> batch = statement.query((rs, i) -> new Row(Rows.uuid(rs, "id"), Rows.uuid(rs, "tutor_id"), rs.getInt("relevance"), rs.getString("rotation")))
				.list();
			if (batch.isEmpty()) {
				break;
			}
			Set<UUID> visible = this.listings.contactable(batch.stream().map(Row::tutorId).distinct().toList());
			for (Row r : batch) {
				if (visible.contains(r.tutorId())) {
					found.add(r);
					if (found.size() > size) {
						break;
					}
				}
			}
			Row last = batch.get(batch.size() - 1);
			cRel = last.relevance();
			cRot = last.rotation();
			cId = last.id();
			if (batch.size() < (size + 1) * 2) {
				break;
			}
		}
		boolean more = found.size() > size;
		List<Row> shown = more ? found.subList(0, size) : found;
		Row tail = shown.isEmpty() ? null : shown.get(shown.size() - 1);
		String next = (more && tail != null) ? Cursors.encode(Integer.toString(tail.relevance()), tail.rotation(), tail.id().toString()) : null;
		Map<UUID, Integer> relevances = new HashMap<>();
		shown.forEach((r) -> relevances.put(r.id(), r.relevance()));
		return new ClassPage(cards(shown.stream().map(Row::id).toList(), relevances, now), next);
	}

	// --- one class -----------------------------------------------------------------------------------

	public ClassDetail get(CurrentUser user, UUID classId) {
		String country = this.audience.requireFamily(user);
		this.limiter.consume("tutoring-group-class", user.userId().toString(), limit("tutor_directory.profile_reads_per_hour", country, 200), Duration.ofHours(1),
				GroupAudience.RATE_CODE, RateLimiter.FailureMode.CLOSED);
		Instant now = this.clock.instant();
		record Head(UUID tutorId, String title, String description, UUID image, UUID subject, List<AgeGroup> ages, String media, int minutes, int min, int max,
				Long price, String currency, String delivery, UUID area) {
		}
		Head head = this.jdbc.sql("select c.* from tutoring_group_classes c where c.id = :id and c.country_code = :country and " + OFFERED)
			.param("id", classId)
			.param("country", country)
			.param("now", Timestamp.from(now))
			.param("homeOn", this.lessonSettings.homeEnabled(country))
			.query((rs, i) -> new Head(Rows.uuid(rs, "tutor_id"), rs.getString("title"), rs.getString("description"), Rows.uuid(rs, "approved_image_media_id"),
					Rows.uuid(rs, "tutor_subject_id"), ages(rs.getArray("age_groups")), rs.getString("media_format"), rs.getInt("session_minutes"),
					rs.getInt("min_learners"), rs.getInt("max_learners"), (Long) rs.getObject("price_per_session_minor", Long.class),
					rs.getString("currency_code").trim(), rs.getString("delivery_mode"), Rows.uuid(rs, "area_id")))
			.optional()
			.filter((h) -> this.listings.isContactable(h.tutorId()))
			.orElseThrow(() -> ApiException.notFound("tutoring.group_class_not_found"));
		List<PublicSection> times = weeklyTimes(List.of(classId), now).getOrDefault(classId, List.of());
		// the price families pay is the weekly time's (copied when it was published), not the class's current one
		Long price = times.isEmpty() ? head.price() : times.get(0).pricePerSessionMinor();
		return new ClassDetail(classId, head.title(), head.description(), head.image(), subjectName(head.subject()), head.ages(),
				(head.media() == null) ? null : MediaFormat.valueOf(head.media()), head.minutes(), head.min(), head.max(), price, head.currency(),
				tutors(List.of(head.tutorId())).get(head.tutorId()), times, DeliveryMode.valueOf(head.delivery()), areaOf(head.area()));
	}

	// --- building cards --------------------------------------------------------------------------------

	private static List<AgeGroup> ages(java.sql.Array array) throws java.sql.SQLException {
		return (array == null) ? null : Arrays.stream((String[]) array.getArray()).map(AgeGroup::valueOf).toList();
	}

	private String subjectName(UUID subjectId) {
		if (subjectId == null) {
			return null;
		}
		return this.jdbc.sql("select subject_name from tutor_subjects where id = :s").param("s", subjectId).query(String.class).optional().orElse(null);
	}

	private List<ClassCard> cards(List<UUID> ids, Map<UUID, Integer> relevance, Instant now) {
		if (ids.isEmpty()) {
			return List.of();
		}
		record CardRow(UUID id, UUID tutorId, String title, UUID image, String subject, List<AgeGroup> ages, String media, Long price, String currency,
				int minutes, int max, String delivery, UUID area) {
		}
		Map<UUID, CardRow> rows = new HashMap<>();
		this.jdbc.sql("""
				select c.id, c.tutor_id, c.title, c.approved_image_media_id as image_media_id, ts.subject_name, c.age_groups, c.media_format, c.price_per_session_minor, c.currency_code,
				       c.session_minutes, c.max_learners, c.delivery_mode, c.area_id
				  from tutoring_group_classes c left join tutor_subjects ts on ts.id = c.tutor_subject_id where c.id in (:ids)""")
			.param("ids", ids)
			.query((rs, i) -> new CardRow(Rows.uuid(rs, "id"), Rows.uuid(rs, "tutor_id"), rs.getString("title"), Rows.uuid(rs, "image_media_id"),
					rs.getString("subject_name"), ages(rs.getArray("age_groups")), rs.getString("media_format"),
					(Long) rs.getObject("price_per_session_minor", Long.class), rs.getString("currency_code").trim(), rs.getInt("session_minutes"),
					rs.getInt("max_learners"), rs.getString("delivery_mode"), Rows.uuid(rs, "area_id")))
			.list()
			.forEach((r) -> rows.put(r.id(), r));
		Map<UUID, ClassTutor> tutors = tutors(rows.values().stream().map(CardRow::tutorId).distinct().toList());
		Map<UUID, List<PublicSection>> times = weeklyTimes(ids, now);
		Map<UUID, GroupClassOffering.AreaName> areas = this.offering.areas(rows.values().stream().map(CardRow::area).filter(java.util.Objects::nonNull).distinct().toList());
		List<ClassCard> cards = new ArrayList<>();
		for (UUID id : ids) {
			CardRow r = rows.get(id);
			if (r != null) {
				List<PublicSection> own = times.getOrDefault(id, List.of());
				Long price = own.isEmpty() ? r.price() : own.get(0).pricePerSessionMinor();   // the soonest weekly time's (copied) price
				GroupClassOffering.AreaName area = (r.area() == null) ? null : areas.get(r.area());
				cards.add(new ClassCard(r.id(), r.title(), r.image(), r.subject(), r.ages(), (r.media() == null) ? null : MediaFormat.valueOf(r.media()), price,
						r.currency(), r.minutes(), r.max(), tutors.get(r.tutorId()), own, relevance.getOrDefault(id, 0), DeliveryMode.valueOf(r.delivery()),
						(r.area() == null) ? null : new AreaView(r.area(), (area == null) ? Map.of() : area.name())));
			}
		}
		return cards;
	}

	private AreaView areaOf(UUID areaId) {
		if (areaId == null) {
			return null;
		}
		GroupClassOffering.AreaName name = this.offering.areas(List.of(areaId)).get(areaId);
		return new AreaView(areaId, (name == null) ? Map.of() : name.name());
	}

	/** The tutors as the directory shows them (public name, listing photo, headline). */
	private Map<UUID, ClassTutor> tutors(Collection<UUID> ids) {
		Map<UUID, ClassTutor> found = new HashMap<>();
		if (ids.isEmpty()) {
			return found;
		}
		this.jdbc.sql("""
				select p.user_id, u.display_name, p.photo_media_id, p.headline from tutor_profiles p join users u on u.id = p.user_id where p.user_id in (:ids)""")
			.param("ids", ids)
			.query((rs, i) -> new ClassTutor(Rows.uuid(rs, "user_id"), rs.getString("display_name"), Rows.uuid(rs, "photo_media_id"), true, rs.getString("headline")))
			.list()
			.forEach((t) -> found.put(t.id(), t));
		return found;
	}

	private static List<GroupModels.AgeGroup> ageGroups(java.sql.ResultSet rs) throws java.sql.SQLException {
		java.sql.Array groups = rs.getArray("age_groups");
		return (groups == null) ? null : java.util.Arrays.stream((String[]) groups.getArray()).map(GroupModels.AgeGroup::valueOf).toList();
	}

	/** The weekly times that take enrolments now, per class, soonest first, with the places left. */
	private Map<UUID, List<PublicSection>> weeklyTimes(Collection<UUID> classIds, Instant now) {
		Map<UUID, List<PublicSection>> found = new LinkedHashMap<>();
		if (classIds.isEmpty()) {
			return found;
		}
		this.jdbc.sql("select s.class_id, s.id, s.day_of_week, s.start_time, s.time_zone, s.session_count, s.max_learners, s.price_per_session_minor, "
				+ "s.currency_code, s.enrolment_deadline, s.age_groups, (select x.starts_at from tutoring_group_sessions x where x.section_id = s.id and x.seq = 1) as first_at, "
				+ "((select count(*) from tutoring_group_enrolments e where e.section_id = s.id and (e.status = 'CONFIRMED' "
				+ "or (e.status = 'HELD' and e.hold_expires_at > :now))) + (select count(*) from tutoring_group_places pl where pl.section_id = s.id "
				+ "and pl.status = 'ACCEPTED')) as taken from tutoring_group_sections s where s.class_id in (:ids) and "
				+ SECTION_OFFERED + " order by first_at, s.id")
			.param("ids", classIds)
			.param("now", Timestamp.from(now))
			.query((rs, i) -> {
				Long price = (Long) rs.getObject("price_per_session_minor", Long.class);
				int count = rs.getInt("session_count");
				int left = Math.max(0, rs.getInt("max_learners") - rs.getInt("taken"));
				found.computeIfAbsent(Rows.uuid(rs, "class_id"), (k) -> new ArrayList<>())
					.add(new PublicSection(Rows.uuid(rs, "id"), rs.getInt("day_of_week"), rs.getObject("start_time", LocalTime.class), rs.getString("time_zone"),
							Rows.instant(rs, "first_at"), count, left, price, (price == null) ? null : price * count, rs.getString("currency_code").trim(),
							Rows.instant(rs, "enrolment_deadline"), ageGroups(rs)));
				return null;
			})
			.list();
		return found;
	}

	// --- the directory's questions (tutors.GroupClassDirectory) ----------------------------------------

	@Override
	public java.util.Optional<String> offeringPredicate(String countryCode) {
		if (!this.lessonSettings.enabled(countryCode) || !this.lessonSettings.groupClassesEnabled(countryCode)) {
			return java.util.Optional.empty();
		}
		// the one definition (OFFERED) as a subquery of the directory's search: parameters renamed so they never meet the search's own
		// M47d: only the online classes count for the directory's filter and the tutor cards (a home class is found in the classes' own search)
		return java.util.Optional.of("exists (select 1 from tutoring_group_classes c where c.tutor_id = p.user_id and c.country_code = :" + COUNTRY_PARAM
				+ " and c.delivery_mode = 'ONLINE' and " + OFFERED.replace(":now", ":" + NOW_PARAM).replace(":homeOn", "false") + ")");
	}

	@Override
	public Map<UUID, List<Summary>> summaries(Collection<UUID> tutorIds, String countryCode, Instant now, int perTutor) {
		Map<UUID, List<Summary>> found = new HashMap<>();
		if (tutorIds.isEmpty() || !this.lessonSettings.enabled(countryCode) || !this.lessonSettings.groupClassesEnabled(countryCode)) {
			return found;
		}
		this.jdbc.sql("select c.id, c.tutor_id, c.title, c.price_per_session_minor, c.currency_code, c.session_minutes, "
				+ "(select min(x.starts_at) from tutoring_group_sections s join tutoring_group_sessions x on x.section_id = s.id and x.seq = 1 "
				+ " where s.class_id = c.id and " + SECTION_OFFERED + ") as next_at "
				+ "from tutoring_group_classes c where c.tutor_id in (:ids) and c.country_code = :country and c.delivery_mode = 'ONLINE' and " + OFFERED
				+ " order by next_at, c.id")
			.param("ids", tutorIds)
			.param("country", countryCode)
			.param("now", Timestamp.from(now))
			.param("homeOn", false)
			.query((rs, i) -> {
				List<Summary> list = found.computeIfAbsent(Rows.uuid(rs, "tutor_id"), (k) -> new ArrayList<>());
				if (list.size() < perTutor) {
					list.add(new Summary(Rows.uuid(rs, "id"), rs.getString("title"), rs.getLong("price_per_session_minor"), rs.getString("currency_code").trim(),
							rs.getInt("session_minutes"), Rows.instant(rs, "next_at")));
				}
				return null;
			})
			.list();
		return found;
	}

}
