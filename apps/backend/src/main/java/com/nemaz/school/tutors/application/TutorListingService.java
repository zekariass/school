package com.nemaz.school.tutors.application;

import java.sql.Array;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.curriculum.CurriculumCatalog;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.tutors.application.TutorAccess.Profile;
import com.nemaz.school.tutors.application.TutorDirectoryModels.AgeGroup;
import com.nemaz.school.tutors.application.TutorDirectoryModels.AvailabilityRequest;
import com.nemaz.school.tutors.application.TutorDirectoryModels.AvailabilitySlotRequest;
import com.nemaz.school.tutors.application.TutorDirectoryModels.DirectorySettingsRequest;
import com.nemaz.school.tutors.application.TutorDirectoryModels.LocationRequest;
import com.nemaz.school.tutors.application.TutorDirectoryModels.LocationsRequest;
import com.nemaz.school.tutors.application.TutorDirectoryModels.SubjectDetailsRequest;
import com.nemaz.school.tutors.application.TutorModels.ProfileView;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The tutor's side of the directory profile (M26): delivery and rate, the places they teach (areas, never an address), the weekly
 * pattern, and the curriculum link and level range of each listed subject. Everything is the caller's own profile, changed under
 * its row lock, and nothing the tutor typed goes into an audit row (field names, ids and counts only).
 *
 * <p>
 * <b>What families will read is reviewed.</b> A neighbourhood name is free text on a public page, so a change of one raises the
 * listing's content revision exactly like the headline does ({@link ListingRevision#textChanged}): a LISTED listing goes back to
 * PENDING_REVIEW. Rate, delivery, levels, areas and availability are numbers, enumerations and closed lists, so they only move the
 * activity time.
 */
@Service
@Transactional
public class TutorListingService {

	private static final int LOCATIONS_MAX = 5;

	private static final int SLOTS_MAX = 28;

	private static final int EDITS_PER_HOUR = 120;

	private final JdbcClient jdbc;

	private final TutorAccess access;

	private final TutorProfileService profiles;

	private final ListingRevision revisions;

	private final CurriculumCatalog catalog;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final Clock clock;

	private final TutorServices services;

	TutorListingService(JdbcClient jdbc, TutorAccess access, TutorProfileService profiles, ListingRevision revisions, CurriculumCatalog catalog,
			RateLimiter limiter, AuditLog audit, Clock clock, TutorServices services) {
		this.services = services;
		this.jdbc = jdbc;
		this.access = access;
		this.profiles = profiles;
		this.revisions = revisions;
		this.catalog = catalog;
		this.limiter = limiter;
		this.audit = audit;
		this.clock = clock;
	}

	private Profile own(CurrentUser user) {
		Profile p = this.access.requireOwnForUpdate(user.userId());
		this.limiter.consume("tutor-directory-edit", user.userId().toString(), EDITS_PER_HOUR, Duration.ofHours(1), TutorVerificationService.RATE_CODE,
				RateLimiter.FailureMode.CLOSED);
		return p;
	}

	// --- delivery, learners and rate ---------------------------------------------------------------

	public ProfileView updateSettings(CurrentUser user, DirectorySettingsRequest r) {
		Profile p = own(user);
		record Row(boolean online, boolean inPerson, Integer radius, List<String> ages, Long rate, String unit, String currency, boolean accepting) {
		}
		Row now = this.jdbc.sql("""
				select teaches_online, teaches_in_person, service_radius_km, age_groups, rate_from_minor, rate_unit, currency_code, accepting_learners
				  from tutor_profiles where user_id = :id""")
			.param("id", p.userId())
			.query((rs, i) -> {
				Array array = rs.getArray("age_groups");
				List<String> ages = new ArrayList<>();
				if (array != null) {
					for (Object o : (Object[]) array.getArray()) {
						ages.add((String) o);
					}
				}
				long minor = rs.getLong("rate_from_minor");
				Long rate = rs.wasNull() ? null : minor;
				String currency = rs.getString("currency_code");
				return new Row(rs.getBoolean("teaches_online"), rs.getBoolean("teaches_in_person"), rs.getObject("service_radius_km", Integer.class), ages, rate,
						rs.getString("rate_unit"), (currency == null) ? null : currency.trim(), rs.getBoolean("accepting_learners"));
			})
			.single();
		List<String> changed = new ArrayList<>();
		boolean online = pick(r.teachesOnline(), now.online(), "teachesOnline", changed);
		boolean inPerson = pick(r.teachesInPerson(), now.inPerson(), "teachesInPerson", changed);
		if (!online && !inPerson) {
			throw ApiException.badRequest("tutor.delivery_required");
		}
		boolean accepting = pick(r.acceptingLearners(), now.accepting(), "acceptingLearners", changed);
		Integer radius = now.radius();
		if (Boolean.TRUE.equals(r.clearServiceRadius())) {
			radius = null;
		}
		else if (r.serviceRadiusKm() != null) {
			radius = r.serviceRadiusKm();
		}
		if (!Objects.equals(radius, now.radius())) {
			changed.add("serviceRadiusKm");
		}
		List<String> ages = now.ages();
		if (Boolean.TRUE.equals(r.clearAgeGroups()) || (r.ageGroups() != null && r.ageGroups().isEmpty())) {
			ages = List.of();
		}
		else if (r.ageGroups() != null) {
			if (r.ageGroups().stream().anyMatch(java.util.Objects::isNull)) {
				throw ApiException.badRequest("tutor.age_groups_invalid");
			}
			ages = r.ageGroups().stream().map(AgeGroup::name).distinct().sorted().toList();
		}
		if (!new TreeSet<>(ages).equals(new TreeSet<>(now.ages()))) {
			changed.add("ageGroups");
		}
		Long rate = now.rate();
		String unit = now.unit();
		String currency = now.currency();
		if (Boolean.TRUE.equals(r.clearRate())) {
			if (r.rateFromMinor() != null || r.rateUnit() != null || r.currencyCode() != null) {
				throw ApiException.badRequest("tutor.rate_invalid");
			}
			rate = null;
			unit = null;
			currency = null;
		}
		else if (r.rateFromMinor() != null || r.rateUnit() != null || r.currencyCode() != null) {
			rate = (r.rateFromMinor() != null) ? r.rateFromMinor() : rate;
			unit = (r.rateUnit() != null) ? r.rateUnit().name() : unit;
			currency = (r.currencyCode() != null) ? r.currencyCode().toUpperCase(Locale.ROOT) : currency;
			if (rate == null || unit == null || currency == null || !currencyKnown(currency)) {
				throw ApiException.badRequest("tutor.rate_invalid");
			}
		}
		if (!Objects.equals(rate, now.rate()) || !Objects.equals(unit, now.unit()) || !Objects.equals(currency, now.currency())) {
			changed.add("rate");
		}
		// since M44 the delivery flags and the starting rate follow the tutor's services: they are changed there, not here
		if (this.services.hasServices(p.userId()) && changed.stream().anyMatch((f) -> f.equals("teachesOnline") || f.equals("teachesInPerson") || f.equals("rate"))) {
			throw ApiException.conflict("tutor.settings_from_services");
		}
		if (changed.isEmpty()) {
			return this.profiles.viewOf(p);
		}
		this.jdbc.sql("""
				update tutor_profiles set teaches_online = :online, teaches_in_person = :inPerson, service_radius_km = :radius,
				       age_groups = case when cast(:ages as text) = '' then null else string_to_array(cast(:ages as text), ',') end,
				       rate_from_minor = :rate, rate_unit = :unit, currency_code = :currency, accepting_learners = :accepting
				 where user_id = :id""")
			.param("online", online)
			.param("inPerson", inPerson)
			.param("radius", radius)
			.param("ages", String.join(",", ages))
			.param("rate", rate)
			.param("unit", unit)
			.param("currency", currency)
			.param("accepting", accepting)
			.param("id", p.userId())
			.update();
		this.revisions.touched(p.userId(), this.clock.instant());
		this.audit.record(AuditEntry.of("tutor.directory.settings", AuditOutcome.SUCCESS).target("tutor", p.userId()).metadata("fields", changed));
		return this.profiles.viewOf(this.access.require(p.userId(), false));
	}

	private static boolean pick(Boolean requested, boolean current, String field, List<String> changed) {
		if (requested == null || requested == current) {
			return current;
		}
		changed.add(field);
		return requested;
	}

	private boolean currencyKnown(String code) {
		return this.jdbc.sql("select exists (select 1 from currencies where code = :c)").param("c", code).query(Boolean.class).single();
	}

	// --- places ------------------------------------------------------------------------------------

	/** Replaces the places: areas of the tutor's own country, at most five, one primary. */
	public ProfileView replaceLocations(CurrentUser user, LocationsRequest r) {
		Profile p = own(user);
		Map<UUID, LocationRequest> byArea = new LinkedHashMap<>();
		int primaries = 0;
		for (LocationRequest l : r.locations()) {
			if (byArea.put(l.areaId(), l) != null) {
				throw ApiException.badRequest("tutor.location_invalid");
			}
			primaries += Boolean.TRUE.equals(l.primary()) ? 1 : 0;
		}
		if (byArea.size() > LOCATIONS_MAX || primaries > 1) {
			throw ApiException.badRequest("tutor.location_invalid");
		}
		if (!byArea.isEmpty()) {
			long inCountry = this.jdbc.sql("select count(*) from administrative_areas where country_code = :c and id in (:ids)")
				.param("c", p.countryCode())
				.param("ids", byArea.keySet())
				.query(Long.class)
				.single();
			if (inCountry != byArea.size()) {
				throw ApiException.badRequest("tutor.location_invalid");
			}
		}
		Set<String> before = neighbourhoods(p.userId());
		Set<String> after = new TreeSet<>();
		// rows of an area that stays are kept (the services of the tutor point at them); the primary flag moves in two steps because only one row may hold it
		this.jdbc.sql("update tutor_locations set is_primary = false where tutor_id = :t and is_primary").param("t", p.userId()).update();
		if (byArea.isEmpty()) {
			this.jdbc.sql("delete from tutor_locations where tutor_id = :t").param("t", p.userId()).update();
		}
		else {
			this.jdbc.sql("delete from tutor_locations where tutor_id = :t and administrative_area_id not in (:areas)")
				.param("t", p.userId())
				.param("areas", byArea.keySet())
				.update();
		}
		boolean first = true;
		for (LocationRequest l : byArea.values()) {
			String name = neighbourhood(l.neighbourhood());
			if (name != null) {
				after.add(name.toLowerCase(Locale.ROOT));
			}
			boolean primary = (primaries == 1) ? Boolean.TRUE.equals(l.primary()) : first;
			first = false;
			int updated = this.jdbc.sql("update tutor_locations set neighbourhood = :n, is_primary = :p where tutor_id = :t and administrative_area_id = :a")
				.param("n", name)
				.param("p", primary)
				.param("t", p.userId())
				.param("a", l.areaId())
				.update();
			if (updated == 0) {
				this.jdbc.sql("insert into tutor_locations (id, tutor_id, administrative_area_id, neighbourhood, is_primary) values (:id, :t, :a, :n, :p)")
					.param("id", Ids.newId())
					.param("t", p.userId())
					.param("a", l.areaId())
					.param("n", name)
					.param("p", primary)
					.update();
			}
		}
		Instant now = this.clock.instant();
		if (!before.equals(after)) {
			this.revisions.textChanged(p.userId(), now);
		}
		else {
			this.revisions.touched(p.userId(), now);
		}
		this.services.reconcile(p.userId());
		this.audit.record(AuditEntry.of("tutor.directory.locations", AuditOutcome.SUCCESS).target("tutor", p.userId()).metadata("count", byArea.size()));
		return this.profiles.viewOf(this.access.require(p.userId(), false));
	}

	private Set<String> neighbourhoods(UUID tutorId) {
		Set<String> names = new TreeSet<>();
		this.jdbc.sql("select neighbourhood from tutor_locations where tutor_id = :t and neighbourhood is not null")
			.param("t", tutorId)
			.query(String.class)
			.list()
			.forEach((n) -> names.add(n.toLowerCase(Locale.ROOT)));
		return names;
	}

	private static String neighbourhood(String raw) {
		if (raw == null) {
			return null;
		}
		String text = PlainText.clean(raw);
		if (PlainText.length(text) > 80) {
			throw ApiException.badRequest("tutor.text_too_long");
		}
		return text.isEmpty() ? null : text;
	}

	// --- weekly pattern ----------------------------------------------------------------------------

	/** Replaces the weekly pattern: windows with an end after the start, no overlap within a day, a real time zone. */
	public ProfileView replaceAvailability(CurrentUser user, AvailabilityRequest r) {
		Profile p = own(user);
		if (r.slots().size() > SLOTS_MAX) {
			throw ApiException.badRequest("tutor.availability_invalid");
		}
		String defaultZone = this.jdbc.sql("select default_timezone from countries where code = :c").param("c", p.countryCode()).query(String.class).single();
		record Slot(int day, LocalTime start, LocalTime end, String zone, boolean active) {
		}
		List<Slot> slots = new ArrayList<>();
		for (AvailabilitySlotRequest s : r.slots()) {
			LocalTime start = s.startTime().truncatedTo(ChronoUnit.MINUTES);
			LocalTime end = s.endTime().truncatedTo(ChronoUnit.MINUTES);
			if (!end.isAfter(start)) {
				throw ApiException.badRequest("tutor.availability_invalid");
			}
			slots.add(new Slot(s.dayOfWeek(), start, end, zone((s.timeZone() == null || s.timeZone().isBlank()) ? defaultZone : s.timeZone().trim()),
					!Boolean.FALSE.equals(s.active())));
		}
		slots.sort(Comparator.comparingInt(Slot::day).thenComparing(Slot::start));
		for (int i = 1; i < slots.size(); i++) {
			Slot a = slots.get(i - 1);
			Slot b = slots.get(i);
			if (a.day() == b.day() && b.start().isBefore(a.end())) {
				throw ApiException.badRequest("tutor.availability_invalid");
			}
		}
		this.jdbc.sql("delete from tutor_availability where tutor_id = :t").param("t", p.userId()).update();
		for (Slot s : slots) {
			this.jdbc.sql("""
					insert into tutor_availability (id, tutor_id, day_of_week, start_time, end_time, timezone, is_active)
					values (:id, :t, :d, :s, :e, :z, :a)""")
				.param("id", Ids.newId())
				.param("t", p.userId())
				.param("d", s.day())
				.param("s", s.start())
				.param("e", s.end())
				.param("z", s.zone())
				.param("a", s.active())
				.update();
		}
		this.revisions.touched(p.userId(), this.clock.instant());
		this.audit.record(AuditEntry.of("tutor.directory.availability", AuditOutcome.SUCCESS).target("tutor", p.userId()).metadata("count", slots.size()));
		return this.profiles.viewOf(this.access.require(p.userId(), false));
	}

	/** A real IANA zone id, or 400. */
	private static String zone(String id) {
		try {
			ZoneId.of(id);
		}
		catch (DateTimeException ex) {
			throw ApiException.badRequest("tutor.availability_invalid");
		}
		if (!ZoneId.getAvailableZoneIds().contains(id)) {
			throw ApiException.badRequest("tutor.availability_invalid");
		}
		return id;
	}

	// --- subjects: curriculum link and levels -----------------------------------------------------

	/**
	 * Links a listed subject to a curriculum subject and a range of levels. A <em>new</em> choice must be offered to the tutor's
	 * country today (an ACTIVE version in force); a choice the subject already holds may stay after its version is retired. The
	 * subject and both levels belong to one version, and the first level is not after the second.
	 */
	public ProfileView updateSubjectDetails(CurrentUser user, UUID subjectId, SubjectDetailsRequest r) {
		Profile p = own(user);
		TutorDirectoryData.SubjectRow row = this.jdbc.sql("""
				select id, subject_name, curriculum_subject_id, level_from_id, level_to_id from tutor_subjects where id = :id and tutor_id = :t""")
			.param("id", subjectId)
			.param("t", p.userId())
			.query((rs, i) -> new TutorDirectoryData.SubjectRow(rs.getObject("id", UUID.class), rs.getString("subject_name"),
					rs.getObject("curriculum_subject_id", UUID.class), rs.getObject("level_from_id", UUID.class), rs.getObject("level_to_id", UUID.class)))
			.optional()
			.orElseThrow(() -> ApiException.notFound("tutor.subject_not_found"));
		UUID subject = row.curriculumSubjectId();
		UUID from = row.levelFromId();
		UUID to = row.levelToId();
		if (Boolean.TRUE.equals(r.clearCurriculum())) {
			if (r.curriculumSubjectId() != null || r.levelFromId() != null || r.levelToId() != null) {
				throw ApiException.badRequest("tutor.curriculum_invalid");
			}
			subject = null;
			from = null;
			to = null;
		}
		else {
			subject = (r.curriculumSubjectId() != null) ? r.curriculumSubjectId() : subject;
			from = (r.levelFromId() != null) ? r.levelFromId() : from;
			to = (r.levelToId() != null) ? r.levelToId() : to;
		}
		if (to != null && from == null) {
			throw ApiException.badRequest("tutor.curriculum_invalid");
		}
		UUID version = null;
		Integer fromSequence = null;
		Integer toSequence = null;
		Set<UUID> versions = new LinkedHashSet<>();
		if (subject != null) {
			CurriculumCatalog.SubjectOption s = (subject.equals(row.curriculumSubjectId()))
					? this.catalog.subjects(List.of(subject)).get(subject) : this.catalog.offeredSubject(subject, p.countryCode()).orElse(null);
			if (s == null) {
				throw ApiException.badRequest("tutor.curriculum_invalid");
			}
			versions.add(s.versionId());
			version = s.versionId();
		}
		for (UUID level : new UUID[] { from, to }) {
			if (level == null) {
				continue;
			}
			boolean kept = level.equals(row.levelFromId()) || level.equals(row.levelToId());
			CurriculumCatalog.LevelOption l = kept ? this.catalog.levels(List.of(level)).get(level) : this.catalog.offeredLevel(level, p.countryCode()).orElse(null);
			if (l == null) {
				throw ApiException.badRequest("tutor.curriculum_invalid");
			}
			versions.add(l.versionId());
			version = l.versionId();
			if (level.equals(from)) {
				fromSequence = l.sequence();
			}
			if (level.equals(to)) {
				toSequence = l.sequence();
			}
		}
		if (versions.size() > 1 || (fromSequence != null && toSequence != null && toSequence < fromSequence)) {
			throw ApiException.badRequest("tutor.curriculum_invalid");
		}
		if (Objects.equals(subject, row.curriculumSubjectId()) && Objects.equals(from, row.levelFromId()) && Objects.equals(to, row.levelToId())) {
			return this.profiles.viewOf(p);
		}
		this.jdbc.sql("""
				update tutor_subjects set curriculum_version_id = :v, curriculum_subject_id = :s, level_from_id = :f, level_to_id = :t where id = :id""")
			.param("v", version)
			.param("s", subject)
			.param("f", from)
			.param("t", to)
			.param("id", subjectId)
			.update();
		this.revisions.touched(p.userId(), this.clock.instant());
		this.audit.record(AuditEntry.of("tutor.directory.subject", AuditOutcome.SUCCESS).target("tutor_subject", subjectId));
		return this.profiles.viewOf(this.access.require(p.userId(), false));
	}

}
