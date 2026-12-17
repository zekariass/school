package com.nemaz.school.tutors.application;

import java.sql.Array;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.tenancy.CountryResolver;
import com.nemaz.school.tutors.application.TutorAccess.Profile;
import com.nemaz.school.tutors.application.TutorDirectoryModels.AgeGroup;
import com.nemaz.school.tutors.application.TutorDirectoryModels.LocationView;
import com.nemaz.school.tutors.application.TutorServiceModels.FloorView;
import com.nemaz.school.tutors.application.TutorServiceModels.PriceRequest;
import com.nemaz.school.tutors.application.TutorServiceModels.PriceView;
import com.nemaz.school.tutors.application.TutorServiceModels.ServiceCreateRequest;
import com.nemaz.school.tutors.application.TutorServiceModels.ServiceDelivery;
import com.nemaz.school.tutors.application.TutorServiceModels.ServiceMedia;
import com.nemaz.school.tutors.application.TutorServiceModels.ServiceStatus;
import com.nemaz.school.tutors.application.TutorServiceModels.ServiceUpdateRequest;
import com.nemaz.school.tutors.application.TutorServiceModels.ServiceView;
import com.nemaz.school.tutors.application.TutorServiceModels.ServicesView;
import com.nemaz.school.tutors.application.TutorServiceModels.SubjectRef;
import com.nemaz.school.tutors.application.TutorServiceModels.TimeOffList;
import com.nemaz.school.tutors.application.TutorServiceModels.TimeOffRequest;
import com.nemaz.school.tutors.application.TutorServiceModels.TimeOffView;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The tutor's own services (M44, docs/Tutor_Marketplace.md 4.1): individual lessons offered online or at home, their prices and the
 * days the tutor is off. Everything is the caller's own profile, changed under its row lock, and nothing the tutor typed goes into an
 * audit row (ids, codes, counts and field names only).
 *
 * <ul>
 * <li><b>The summary stays true.</b> The profile's {@code teaches_online}, {@code teaches_in_person} and {@code rate_from_*} are
 * recomputed from the ACTIVE services in the same transaction ({@link #recompute}), so the older readers (cards, filters) keep
 * working. No service is ever made from older data.</li>
 * <li><b>Reviewed words.</b> A service's description and travel description are read by families: a change while the service is
 * ACTIVE raises the listing's content revision ({@link ListingRevision#textChanged}); words changed while it is PAUSED are marked and
 * reviewed when it resumes. Prices, lengths, notice, horizon and buffer only move the activity time.</li>
 * <li><b>Price floor.</b> An ONLINE price below {@link PriceFloor} is 422 {@code tutoring.price_below_floor} with the floor; when the
 * platform takes a commission and the exchange rate of the currency is not set, online prices are refused (fail closed, 422
 * {@code tutoring.fx_rate_missing}). The floor is checked on create, on a price change and on resume.</li>
 * <li><b>Nothing is bookable here.</b> Bookings, holds and money are the booking milestone's; the marketplace switch
 * ({@code tutoring.enabled}) only decides whether the directory says a service can be booked.</li>
 * </ul>
 */
@Service
@Transactional
public class TutorServices {

	private static final int EDITS_PER_HOUR = 120;

	private static final int TIME_OFF_MAX = 100;

	private final JdbcClient jdbc;

	private final TutorAccess access;

	private final ListingRevision revisions;

	private final TutoringSettings settings;

	private final TutorDirectoryData data;

	private final CountryResolver countries;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final Clock clock;

	/** M46: the modules that book services; a service a booking points at cannot be deleted (it is paused instead). */
	private final java.util.List<com.nemaz.school.tutors.ServiceBookings> bookings;

	TutorServices(JdbcClient jdbc, TutorAccess access, ListingRevision revisions, TutoringSettings settings, TutorDirectoryData data,
			CountryResolver countries, RateLimiter limiter, AuditLog audit, Clock clock, java.util.List<com.nemaz.school.tutors.ServiceBookings> bookings) {
		this.bookings = bookings;
		this.jdbc = jdbc;
		this.access = access;
		this.revisions = revisions;
		this.settings = settings;
		this.data = data;
		this.countries = countries;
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

	// --- the console's sample (M49) --------------------------------------------------------------------

	/**
	 * The floor of a sample lesson with the settings in force for the country, for the marketplace console: the same formula and
	 * rounding as every check ({@link PriceFloor}), the inputs it used, and why there is none (commission off, no exchange rate, a
	 * configuration whose floor does not fit a number).
	 */
	@Transactional(readOnly = true)
	public TutorServiceModels.FloorPreview floorPreview(String country, ServiceMedia media, int minutes, int payingLearners) {
		if (!this.jdbc.sql("select exists (select 1 from countries where code = :c)").param("c", country).query(Boolean.class).single()) {
			throw ApiException.badRequest("tutoring.country_unknown");
		}
		String currency = currencyOf(country);
		boolean enabled = this.settings.commissionEnabled(country);
		int bps = this.settings.commissionBps(country);
		long rate = this.settings.ratePerMinuteMicro(media);
		int safety = this.settings.safetyFactorPct();
		String costCurrency = this.settings.costCurrency();
		java.math.BigDecimal fx = this.settings.exchangeRate(currency).orElse(null);
		long costMicro = PriceFloor.costMicro(rate, minutes, payingLearners, safety);
		String reason = null;
		Long floor = null;
		if (!PriceFloor.applies(enabled, bps)) {
			reason = "COMMISSION_OFF";
		}
		else if (fx == null) {
			reason = "FX_RATE_MISSING";
		}
		else {
			try {
				floor = PriceFloor.minimumMinor(new PriceFloor.Inputs(rate, minutes, payingLearners, safety, bps, fx, minorUnits(currency)));
			}
			catch (ArithmeticException ex) {
				reason = "UNREACHABLE";
			}
		}
		return new TutorServiceModels.FloorPreview(country, currency, minorUnits(currency), media, minutes, payingLearners, rate, safety, bps, enabled,
				costCurrency, fx, costMicro, floor, reason);
	}

	// --- reading -----------------------------------------------------------------------------------

	@Transactional(readOnly = true)
	public ServicesView list(CurrentUser user) {
		Profile p = this.access.requireOwn(user.userId());
		String country = p.countryCode();
		String currency = currencyOf(country);
		boolean commission = PriceFloor.applies(this.settings.commissionEnabled(country), this.settings.commissionBps(country));
		List<FloorView> floors = new ArrayList<>();
		boolean unavailable = false;
		if (commission) {
			if (this.settings.exchangeRate(currency).isEmpty()) {
				unavailable = true;
			}
			else {
				try {
					for (ServiceMedia media : ServiceMedia.values()) {
						for (int minutes : this.settings.durations(country)) {
							floors.add(new FloorView(media, minutes, floorMinor(country, currency, media, minutes)));
						}
					}
				}
				catch (ApiException ex) {
					// a floor that does not fit a number cannot be shown: online prices are refused until the rates are sane
					floors.clear();
					unavailable = true;
				}
			}
		}
		return new ServicesView(views(p.userId()), this.settings.durations(country), currency, this.settings.homeEnabled(country),
				this.settings.enabled(country), floors, unavailable);
	}

	private List<ServiceView> views(UUID tutorId) {
		List<Row> rows = rows(tutorId, null);
		Map<UUID, LocationView> locations = new LinkedHashMap<>();
		this.data.locations(tutorId).forEach((l) -> locations.put(l.id(), l));
		List<ServiceView> views = new ArrayList<>();
		for (Row row : rows) {
			List<SubjectRef> subjects = this.jdbc.sql("""
					select ts.id, ts.subject_name from tutor_service_subjects ss join tutor_subjects ts on ts.id = ss.tutor_subject_id
					 where ss.service_id = :s order by lower(ts.subject_name), ts.id""")
				.param("s", row.id())
				.query((rs, i) -> new SubjectRef(Rows.uuid(rs, "id"), rs.getString("subject_name")))
				.list();
			List<LocationView> places = this.jdbc.sql("select tutor_location_id from tutor_service_locations where service_id = :s")
				.param("s", row.id())
				.query(UUID.class)
				.list()
				.stream()
				.map(locations::get)
				.filter(Objects::nonNull)
				.sorted((a, b) -> Boolean.compare(b.primary(), a.primary()))
				.toList();
			List<PriceView> prices = prices(row.id());
			views.add(new ServiceView(row.id(), row.delivery(), row.media(), row.description(), row.status(), subjects, row.ageGroups(), row.notice(),
					row.horizon(), row.buffer(), places, row.travel(), prices));
		}
		return views;
	}

	private List<PriceView> prices(UUID serviceId) {
		return this.jdbc.sql("select duration_minutes, price_minor, currency_code from tutor_service_prices where service_id = :s order by duration_minutes")
			.param("s", serviceId)
			.query((rs, i) -> new PriceView(rs.getInt("duration_minutes"), rs.getLong("price_minor"), rs.getString("currency_code").trim()))
			.list();
	}

	// --- one row -----------------------------------------------------------------------------------

	private record Row(UUID id, ServiceDelivery delivery, ServiceMedia media, String description, ServiceStatus status, List<AgeGroup> ageGroups, int notice,
			int horizon, int buffer, String travel, boolean unreviewed) {
	}

	private List<Row> rows(UUID tutorId, UUID serviceId) {
		var sql = this.jdbc.sql("""
				select id, delivery_mode, media_format, description, status, age_groups, min_notice_hours, booking_horizon_days, buffer_minutes, travel_note,
				       unreviewed_text from tutor_services where tutor_id = :t""" + ((serviceId != null) ? " and id = :s" : "") + " order by delivery_mode, id")
			.param("t", tutorId);
		if (serviceId != null) {
			sql = sql.param("s", serviceId);
		}
		return sql.query((rs, i) -> {
			Array array = rs.getArray("age_groups");
			List<AgeGroup> ages = new ArrayList<>();
			if (array != null) {
				for (Object o : (Object[]) array.getArray()) {
					ages.add(AgeGroup.valueOf((String) o));
				}
			}
			ages.sort(java.util.Comparator.naturalOrder());
			String media = rs.getString("media_format");
			return new Row(Rows.uuid(rs, "id"), ServiceDelivery.valueOf(rs.getString("delivery_mode")), (media == null) ? null : ServiceMedia.valueOf(media),
					rs.getString("description"), ServiceStatus.valueOf(rs.getString("status")), ages, rs.getInt("min_notice_hours"),
					rs.getInt("booking_horizon_days"), rs.getInt("buffer_minutes"), rs.getString("travel_note"), rs.getBoolean("unreviewed_text"));
		}).list();
	}

	private Row row(UUID tutorId, UUID serviceId) {
		return rows(tutorId, serviceId).stream().findFirst().orElseThrow(() -> ApiException.notFound("tutor.service_not_found"));
	}

	// --- create ------------------------------------------------------------------------------------

	public ServiceView create(CurrentUser user, ServiceCreateRequest r) {
		Profile p = own(user);
		String country = p.countryCode();
		if (r.deliveryMode() == ServiceDelivery.HOME && !this.settings.homeEnabled(country)) {
			throw ApiException.forbidden("tutoring.home_disabled");
		}
		if ((r.deliveryMode() == ServiceDelivery.ONLINE) != (r.mediaFormat() != null)) {
			throw ApiException.badRequest("tutoring.service_invalid");
		}
		if (r.deliveryMode() == ServiceDelivery.HOME && (r.locationIds() == null || r.locationIds().isEmpty())) {
			throw ApiException.badRequest("tutoring.service_invalid");
		}
		if (r.deliveryMode() == ServiceDelivery.ONLINE && r.locationIds() != null && !r.locationIds().isEmpty()) {
			throw ApiException.badRequest("tutoring.service_invalid");
		}
		if (r.deliveryMode() == ServiceDelivery.ONLINE && r.travelDescription() != null) {
			throw ApiException.badRequest("tutoring.service_invalid");
		}
		boolean exists = this.jdbc.sql("select exists (select 1 from tutor_services where tutor_id = :t and teaching_type = 'INDIVIDUAL' and delivery_mode = :m)")
			.param("t", p.userId())
			.param("m", r.deliveryMode().name())
			.query(Boolean.class)
			.single();
		if (exists) {
			throw ApiException.conflict("tutoring.service_exists");
		}
		Set<UUID> subjects = ownSubjects(p.userId(), r.subjectIds());
		Set<UUID> places = (r.locationIds() == null) ? Set.of() : ownLocations(p.userId(), r.locationIds());
		Map<Integer, Long> prices = prices(country, r.prices());
		checkFloors(country, r.mediaFormat(), prices);
		String description = text(r.description(), 1000);
		String travel = text(r.travelDescription(), 200);
		List<String> ages = ageNames(r.ageGroups());
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into tutor_services (id, tutor_id, delivery_mode, media_format, description, status, age_groups, min_notice_hours, booking_horizon_days,
				                            buffer_minutes, travel_note, unreviewed_text)
				values (:id, :t, :mode, :media, :description, 'ACTIVE', case when cast(:ages as text) = '' then null else string_to_array(cast(:ages as text), ',') end,
				        :notice, :horizon, :buffer, :travel, :unreviewed)""")
			.param("id", id)
			.param("t", p.userId())
			.param("mode", r.deliveryMode().name())
			.param("media", (r.mediaFormat() == null) ? null : r.mediaFormat().name())
			.param("description", description)
			.param("ages", String.join(",", ages))
			.param("notice", (r.minNoticeHours() != null) ? r.minNoticeHours() : 12)
			.param("horizon", (r.bookingHorizonDays() != null) ? r.bookingHorizonDays() : 30)
			.param("buffer", (r.bufferMinutes() != null) ? r.bufferMinutes() : 0)
			.param("travel", travel)
			.param("unreviewed", description != null || travel != null)
			.update();
		writeSubjects(id, subjects);
		writeLocations(id, places);
		writePrices(id, country, prices);
		Instant now = this.clock.instant();
		if (description != null || travel != null) {
			this.revisions.textChanged(p.userId(), now);
		}
		else {
			this.revisions.touched(p.userId(), now);
		}
		recompute(p.userId());
		this.audit.record(AuditEntry.of("tutor.service.create", AuditOutcome.SUCCESS)
			.target("tutor_service", id)
			.metadata("tutor", p.userId().toString())
			.metadata("deliveryMode", r.deliveryMode().name())
			.metadata("mediaFormat", (r.mediaFormat() == null) ? null : r.mediaFormat().name())
			.metadata("subjects", subjects.size())
			.metadata("prices", prices.size()));
		return view(p.userId(), id);
	}

	// --- update ------------------------------------------------------------------------------------

	public ServiceView update(CurrentUser user, UUID serviceId, ServiceUpdateRequest r) {
		Profile p = own(user);
		String country = p.countryCode();
		Row row = row(p.userId(), serviceId);
		List<String> changed = new ArrayList<>();
		String description = row.description();
		if (Boolean.TRUE.equals(r.clearDescription())) {
			if (r.description() != null) {
				throw ApiException.badRequest("tutoring.service_invalid");
			}
			description = null;
		}
		else if (r.description() != null) {
			description = text(r.description(), 1000);
		}
		String travel = row.travel();
		if (Boolean.TRUE.equals(r.clearTravelDescription())) {
			if (r.travelDescription() != null) {
				throw ApiException.badRequest("tutoring.service_invalid");
			}
			travel = null;
		}
		else if (r.travelDescription() != null) {
			if (row.delivery() != ServiceDelivery.HOME) {
				throw ApiException.badRequest("tutoring.service_invalid");
			}
			travel = text(r.travelDescription(), 200);
		}
		boolean textChanged = !Objects.equals(description, row.description()) || !Objects.equals(travel, row.travel());
		if (textChanged) {
			changed.add("text");
		}
		List<String> ages = row.ageGroups().stream().map(AgeGroup::name).sorted().toList();
		if (Boolean.TRUE.equals(r.clearAgeGroups())) {
			ages = List.of();
		}
		else if (r.ageGroups() != null) {
			ages = ageNames(r.ageGroups());
		}
		if (!new TreeSet<>(ages).equals(new TreeSet<>(row.ageGroups().stream().map(AgeGroup::name).toList()))) {
			changed.add("ageGroups");
		}
		int notice = pick(r.minNoticeHours(), row.notice(), "minNoticeHours", changed);
		int horizon = pick(r.bookingHorizonDays(), row.horizon(), "bookingHorizonDays", changed);
		int buffer = pick(r.bufferMinutes(), row.buffer(), "bufferMinutes", changed);
		Set<UUID> subjects = null;
		if (r.subjectIds() != null) {
			subjects = ownSubjects(p.userId(), r.subjectIds());
			changed.add("subjects");
		}
		Set<UUID> places = null;
		if (r.locationIds() != null) {
			if (row.delivery() != ServiceDelivery.HOME) {
				throw ApiException.badRequest("tutoring.service_invalid");
			}
			places = ownLocations(p.userId(), r.locationIds());
			changed.add("locations");
		}
		Map<Integer, Long> prices = null;
		if (r.prices() != null) {
			prices = prices(country, r.prices());
			if (row.status() == ServiceStatus.ACTIVE) {
				checkFloors(country, row.media(), prices);
			}
			changed.add("prices");
		}
		if (changed.isEmpty()) {
			return view(p.userId(), serviceId);
		}
		boolean active = row.status() == ServiceStatus.ACTIVE;
		this.jdbc.sql("""
				update tutor_services set description = :description, travel_note = :travel,
				       age_groups = case when cast(:ages as text) = '' then null else string_to_array(cast(:ages as text), ',') end,
				       min_notice_hours = :notice, booking_horizon_days = :horizon, buffer_minutes = :buffer,
				       unreviewed_text = unreviewed_text or :text, updated_at = :now, version = version + 1
				 where id = :id""")
			.param("description", description)
			.param("travel", travel)
			.param("ages", String.join(",", ages))
			.param("notice", notice)
			.param("horizon", horizon)
			.param("buffer", buffer)
			.param("text", textChanged)
			.param("now", java.sql.Timestamp.from(this.clock.instant()))
			.param("id", serviceId)
			.update();
		if (subjects != null) {
			this.jdbc.sql("delete from tutor_service_subjects where service_id = :s").param("s", serviceId).update();
			writeSubjects(serviceId, subjects);
		}
		if (places != null) {
			this.jdbc.sql("delete from tutor_service_locations where service_id = :s").param("s", serviceId).update();
			writeLocations(serviceId, places);
		}
		if (prices != null) {
			this.jdbc.sql("delete from tutor_service_prices where service_id = :s").param("s", serviceId).update();
			writePrices(serviceId, country, prices);
		}
		if (textChanged && active) {
			this.revisions.textChanged(p.userId(), this.clock.instant());
		}
		else {
			this.revisions.touched(p.userId(), this.clock.instant());
		}
		// a service that is shown must still have what it needs
		if (active && (subjectCount(serviceId) == 0 || (row.delivery() == ServiceDelivery.HOME && locationCount(serviceId) == 0))) {
			throw ApiException.badRequest("tutoring.service_invalid");
		}
		recompute(p.userId());
		this.audit.record(AuditEntry.of("tutor.service.update", AuditOutcome.SUCCESS)
			.target("tutor_service", serviceId)
			.metadata("tutor", p.userId().toString())
			.metadata("fields", changed));
		return view(p.userId(), serviceId);
	}

	// --- pause, resume, delete ---------------------------------------------------------------------

	public ServiceView pause(CurrentUser user, UUID serviceId) {
		Profile p = own(user);
		Row row = row(p.userId(), serviceId);
		if (row.status() == ServiceStatus.ACTIVE) {
			setStatus(serviceId, "PAUSED");
			this.revisions.touched(p.userId(), this.clock.instant());
			recompute(p.userId());
			this.audit.record(AuditEntry.of("tutor.service.pause", AuditOutcome.SUCCESS).target("tutor_service", serviceId).metadata("tutor", p.userId().toString()));
		}
		return view(p.userId(), serviceId);
	}

	public ServiceView resume(CurrentUser user, UUID serviceId) {
		Profile p = own(user);
		String country = p.countryCode();
		Row row = row(p.userId(), serviceId);
		if (row.status() == ServiceStatus.PAUSED) {
			if (row.delivery() == ServiceDelivery.HOME && !this.settings.homeEnabled(country)) {
				throw ApiException.forbidden("tutoring.home_disabled");
			}
			if (subjectCount(serviceId) == 0 || (row.delivery() == ServiceDelivery.HOME && locationCount(serviceId) == 0) || prices(serviceId).isEmpty()) {
				throw ApiException.badRequest("tutoring.service_invalid");
			}
			Map<Integer, Long> prices = new LinkedHashMap<>();
			prices(serviceId).forEach((pr) -> prices.put(pr.durationMinutes(), pr.priceMinor()));
			checkFloors(country, row.media(), prices);
			setStatus(serviceId, "ACTIVE");
			if (row.unreviewed()) {
				// words nobody approved yet (the flag is cleared by a reviewer's approval of the listing, never here)
				this.revisions.textChanged(p.userId(), this.clock.instant());
			}
			else {
				this.revisions.touched(p.userId(), this.clock.instant());
			}
			recompute(p.userId());
			this.audit.record(AuditEntry.of("tutor.service.resume", AuditOutcome.SUCCESS).target("tutor_service", serviceId).metadata("tutor", p.userId().toString()));
		}
		return view(p.userId(), serviceId);
	}

	public void delete(CurrentUser user, UUID serviceId) {
		Profile p = own(user);
		row(p.userId(), serviceId);
		// a booking keeps pointing at the service it was made from (M46): such a service is paused, never deleted
		if (this.bookings.stream().anyMatch((b) -> b.referenced(serviceId))) {
			throw ApiException.conflict("tutor.service_has_bookings");
		}
		this.jdbc.sql("delete from tutor_services where id = :id").param("id", serviceId).update();
		this.revisions.touched(p.userId(), this.clock.instant());
		recompute(p.userId(), true);
		this.audit.record(AuditEntry.of("tutor.service.delete", AuditOutcome.SUCCESS).target("tutor_service", serviceId).metadata("tutor", p.userId().toString()));
	}

	private void setStatus(UUID serviceId, String status) {
		this.jdbc.sql("update tutor_services set status = :s, updated_at = :now, version = version + 1 where id = :id")
			.param("s", status)
			.param("now", java.sql.Timestamp.from(this.clock.instant()))
			.param("id", serviceId)
			.update();
	}

	// --- keeping the profile true ------------------------------------------------------------------

	/**
	 * Recomputes the delivery flags and the starting rate of the profile from the ACTIVE services, in the caller's transaction (the
	 * profile row is locked by the caller). A tutor without any service row keeps the flags they set themselves; with services, a tutor
	 * whose services are all paused teaches nowhere for the moment. The rate is the lowest ACTIVE price per lesson (unit SESSION).
	 */
	void recompute(UUID tutorId) {
		recompute(tutorId, false);
	}

	/**
	 * {@link #recompute(UUID)}; {@code afterDelete} also recomputes a tutor whose last service was just deleted (nothing is offered
	 * then: both delivery flags false and no rate, until the tutor sets a service up or states their delivery again).
	 */
	private void recompute(UUID tutorId, boolean afterDelete) {
		String country = this.jdbc.sql("select country_code from tutor_profiles where user_id = :t").param("t", tutorId).query(String.class).optional().map(String::trim)
			.orElse(null);
		if (country != null) {
			recompute(tutorId, country, afterDelete);
		}
	}

	/** The summary of every tutor of the country that has services (the platform switched home tutorials on or off there). */
	void recomputeCountry(String country) {
		recompute(null, country, false);
	}

	/**
	 * The one definition of the summary. A HOME service counts only while {@code tutoring.home_enabled} is on in the tutor's country
	 * (the tutor can have one before the switch is on, or after it was turned off): neither the in-person flag nor the starting rate
	 * comes from it then.
	 */
	private void recompute(UUID tutorId, String country, boolean afterDelete) {
		// the profiles are locked FIRST and the switch is read AFTER the locks are held: a late delivery of an older change of the switch (it runs
		// in its own transaction) can then never write a value it read before a newer change, because it reads the current setting only once it
		// owns the rows
		this.jdbc.sql("select user_id from tutor_profiles where country_code = :country and (cast(:t as uuid) is null or user_id = :t) order by user_id for update")
			.param("country", country)
			.param("t", tutorId)
			.query(UUID.class)
			.list();
		boolean home = this.settings.homeEnabled(country);
		this.jdbc.sql("""
				update tutor_profiles p set
				       teaches_online = exists (select 1 from tutor_services s where s.tutor_id = p.user_id and s.status = 'ACTIVE' and s.delivery_mode = 'ONLINE'),
				       teaches_in_person = :home and exists (select 1 from tutor_services s where s.tutor_id = p.user_id and s.status = 'ACTIVE' and s.delivery_mode = 'HOME'),
				       rate_from_minor = (select min(pr.price_minor) from tutor_service_prices pr join tutor_services s on s.id = pr.service_id
				                           where s.tutor_id = p.user_id and s.status = 'ACTIVE' and (s.delivery_mode <> 'HOME' or :home)),
				       rate_unit = case when exists (select 1 from tutor_service_prices pr join tutor_services s on s.id = pr.service_id
				                                      where s.tutor_id = p.user_id and s.status = 'ACTIVE' and (s.delivery_mode <> 'HOME' or :home)) then 'SESSION' end,
				       currency_code = (select max(pr.currency_code) from tutor_service_prices pr join tutor_services s on s.id = pr.service_id
				                         where s.tutor_id = p.user_id and s.status = 'ACTIVE' and (s.delivery_mode <> 'HOME' or :home))
				 where p.country_code = :country and (cast(:t as uuid) is null or p.user_id = :t)
				   and (:afterDelete or exists (select 1 from tutor_services s where s.tutor_id = p.user_id))""")
			.param("t", tutorId)
			.param("country", country)
			.param("home", home)
			.param("afterDelete", afterDelete)
			.update();
	}

	/**
	 * After a tutor removed subjects or places: a service that lost all its subjects (or, at home, all its places) is paused, and the
	 * profile is recomputed. Called in the transaction of the change, the profile row already locked.
	 */
	void reconcile(UUID tutorId) {
		int paused = this.jdbc.sql("""
				update tutor_services s set status = 'PAUSED', updated_at = :now, version = version + 1
				 where s.tutor_id = :t and s.status = 'ACTIVE'
				   and (not exists (select 1 from tutor_service_subjects ss where ss.service_id = s.id)
				        or (s.delivery_mode = 'HOME' and not exists (select 1 from tutor_service_locations sl where sl.service_id = s.id)))""")
			.param("t", tutorId)
			.param("now", java.sql.Timestamp.from(this.clock.instant()))
			.update();
		if (paused > 0) {
			recompute(tutorId);
			this.audit.record(AuditEntry.of("tutor.service.pause_auto", AuditOutcome.SUCCESS).target("tutor", tutorId).metadata("count", paused));
		}
	}

	// --- time off ----------------------------------------------------------------------------------

	@Transactional(readOnly = true)
	public TimeOffList timeOff(CurrentUser user) {
		Profile p = this.access.requireOwn(user.userId());
		ZoneId zone = this.data.zoneOf(p.userId(), p.countryCode());
		LocalDate today = LocalDate.ofInstant(this.clock.instant(), zone);
		return new TimeOffList(this.jdbc.sql("""
				select id, starts_on, ends_on, start_time, end_time, time_zone from tutor_availability_exceptions
				 where tutor_id = :t and ends_on >= :today order by starts_on, id limit :n""")
			.param("t", p.userId())
			.param("today", today)
			.param("n", TIME_OFF_MAX)
			.query((rs, i) -> new TimeOffView(Rows.uuid(rs, "id"), rs.getObject("starts_on", LocalDate.class), rs.getObject("ends_on", LocalDate.class),
					rs.getObject("start_time", LocalTime.class), rs.getObject("end_time", LocalTime.class), rs.getString("time_zone")))
			.list());
	}

	public TimeOffView addTimeOff(CurrentUser user, TimeOffRequest r) {
		Profile p = own(user);
		ZoneId defaultZone = this.data.zoneOf(p.userId(), p.countryCode());
		ZoneId zone = defaultZone;
		if (r.timeZone() != null && !r.timeZone().isBlank()) {
			zone = zone(r.timeZone().trim());
		}
		LocalTime start = (r.startTime() == null) ? null : r.startTime().truncatedTo(ChronoUnit.MINUTES);
		LocalTime end = (r.endTime() == null) ? null : r.endTime().truncatedTo(ChronoUnit.MINUTES);
		LocalDate today = LocalDate.ofInstant(this.clock.instant(), zone);
		if (r.endsOn().isBefore(r.startsOn()) || r.endsOn().isBefore(today) || r.endsOn().isAfter(r.startsOn().plusDays(366))
				|| (start == null) != (end == null) || (start != null && (!r.startsOn().equals(r.endsOn()) || !end.isAfter(start)))) {
			throw ApiException.badRequest("tutoring.time_off_invalid");
		}
		long open = this.jdbc.sql("select count(*) from tutor_availability_exceptions where tutor_id = :t and ends_on >= :today")
			.param("t", p.userId())
			.param("today", today)
			.query(Long.class)
			.single();
		if (open >= TIME_OFF_MAX) {
			throw ApiException.badRequest("tutoring.time_off_invalid");
		}
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into tutor_availability_exceptions (id, tutor_id, starts_on, ends_on, start_time, end_time, time_zone)
				values (:id, :t, :s, :e, :st, :et, :z)""")
			.param("id", id)
			.param("t", p.userId())
			.param("s", r.startsOn())
			.param("e", r.endsOn())
			.param("st", start)
			.param("et", end)
			.param("z", zone.getId())
			.update();
		this.revisions.touched(p.userId(), this.clock.instant());
		this.audit.record(AuditEntry.of("tutor.time_off.add", AuditOutcome.SUCCESS).target("tutor_time_off", id).metadata("tutor", p.userId().toString()));
		return new TimeOffView(id, r.startsOn(), r.endsOn(), start, end, zone.getId());
	}

	public void deleteTimeOff(CurrentUser user, UUID id) {
		Profile p = own(user);
		int n = this.jdbc.sql("delete from tutor_availability_exceptions where id = :id and tutor_id = :t").param("id", id).param("t", p.userId()).update();
		if (n == 0) {
			throw ApiException.notFound("tutor.time_off_not_found");
		}
		this.revisions.touched(p.userId(), this.clock.instant());
		this.audit.record(AuditEntry.of("tutor.time_off.delete", AuditOutcome.SUCCESS).target("tutor_time_off", id).metadata("tutor", p.userId().toString()));
	}

	// --- validation helpers ------------------------------------------------------------------------

	private ServiceView view(UUID tutorId, UUID serviceId) {
		return views(tutorId).stream().filter((v) -> v.id().equals(serviceId)).findFirst().orElseThrow();
	}

	private Set<UUID> ownSubjects(UUID tutorId, List<UUID> ids) {
		Set<UUID> unique = new LinkedHashSet<>(ids);
		if (unique.size() != ids.size() || unique.isEmpty()) {
			throw ApiException.badRequest("tutoring.service_invalid");
		}
		long own = this.jdbc.sql("select count(*) from tutor_subjects where tutor_id = :t and id in (:ids)").param("t", tutorId).param("ids", unique).query(Long.class).single();
		if (own != unique.size()) {
			throw ApiException.badRequest("tutoring.service_invalid");
		}
		return unique;
	}

	private Set<UUID> ownLocations(UUID tutorId, List<UUID> ids) {
		Set<UUID> unique = new LinkedHashSet<>(ids);
		if (unique.size() != ids.size() || unique.isEmpty()) {
			throw ApiException.badRequest("tutoring.service_invalid");
		}
		long own = this.jdbc.sql("select count(*) from tutor_locations where tutor_id = :t and id in (:ids)").param("t", tutorId).param("ids", unique).query(Long.class).single();
		if (own != unique.size()) {
			throw ApiException.badRequest("tutoring.service_invalid");
		}
		return unique;
	}

	/** The prices by duration: unique lengths from the platform's list, a price within the column's range. */
	private Map<Integer, Long> prices(String country, List<PriceRequest> requested) {
		List<Integer> allowed = this.settings.durations(country);
		Map<Integer, Long> prices = new LinkedHashMap<>();
		for (PriceRequest pr : requested) {
			if (!allowed.contains(pr.durationMinutes())) {
				throw ApiException.badRequest("tutoring.duration_invalid");
			}
			if (prices.put(pr.durationMinutes(), pr.priceMinor()) != null) {
				throw ApiException.badRequest("tutoring.service_invalid");
			}
		}
		return prices;
	}

	/** Refuses an ONLINE price below the floor (422 with the floor); skipped when the platform takes no commission; fails closed without a rate. */
	private void checkFloors(String country, ServiceMedia media, Map<Integer, Long> prices) {
		if (media == null || !PriceFloor.applies(this.settings.commissionEnabled(country), this.settings.commissionBps(country))) {
			return;
		}
		String currency = currencyOf(country);
		if (this.settings.exchangeRate(currency).isEmpty()) {
			throw ApiException.unprocessable("tutoring.fx_rate_missing");
		}
		for (Map.Entry<Integer, Long> e : prices.entrySet()) {
			long floor = floorMinor(country, currency, media, e.getKey());
			if (e.getValue() < floor) {
				throw ApiException.unprocessable("tutoring.price_below_floor", display(floor, currency))
					.with("floorMinor", floor)
					.with("durationMinutes", e.getKey())
					.with("currencyCode", currency);
			}
		}
	}

	/**
	 * A group session's price per learner against the floor, with the class's least number of learners as the paying learners (M47, docs
	 * 6.2): the same refusals as a service's price; nothing while the platform takes no commission.
	 */
	void checkGroupFloor(String country, ServiceMedia media, int minutes, int payingLearners, long priceMinor) {
		Optional<Long> floor = groupFloor(country, media, minutes, payingLearners);
		if (floor.isPresent() && priceMinor < floor.get()) {
			String currency = currencyOf(country);
			throw ApiException.unprocessable("tutoring.price_below_floor", display(floor.get(), currency))
				.with("floorMinor", floor.get())
				.with("durationMinutes", minutes)
				.with("currencyCode", currency);
		}
	}

	/**
	 * The floor a group session's price per learner must reach (M47b), the one formula for the preview and for creation: empty while the platform
	 * takes no commission; 422 {@code tutoring.fx_rate_missing} without an exchange rate and {@code tutoring.price_floor_unreachable} for an
	 * absurd configuration (both mean "a floor applies").
	 */
	/**
	 * Whether a group class's price is checked against a floor at all: the platform takes a commission in the country. Never throws (a missing exchange
	 * rate still means "a floor applies": the preview and the creation answer 422 {@code tutoring.fx_rate_missing}); used where a refusal would mark the
	 * caller's read-only transaction rollback-only.
	 */
	boolean groupFloorApplies(String country) {
		return PriceFloor.applies(this.settings.commissionEnabled(country), this.settings.commissionBps(country));
	}

	Optional<Long> groupFloor(String country, ServiceMedia media, int minutes, int payingLearners) {
		if (media == null || !PriceFloor.applies(this.settings.commissionEnabled(country), this.settings.commissionBps(country))) {
			return Optional.empty();
		}
		String currency = currencyOf(country);
		if (this.settings.exchangeRate(currency).isEmpty()) {
			throw ApiException.unprocessable("tutoring.fx_rate_missing");
		}
		return Optional.of(floorMinor(country, currency, media, minutes, Math.max(1, payingLearners)));
	}

	/** The floor of one length; a configuration whose floor does not fit a number (an absurd rate) is 422 {@code tutoring.price_floor_unreachable}. */
	private long floorMinor(String country, String currency, ServiceMedia media, int minutes) {
		return floorMinor(country, currency, media, minutes, 1);
	}

	private long floorMinor(String country, String currency, ServiceMedia media, int minutes, int payingLearners) {
		try {
			return PriceFloor.minimumMinor(new PriceFloor.Inputs(this.settings.ratePerMinuteMicro(media), minutes, payingLearners, this.settings.safetyFactorPct(),
					this.settings.commissionBps(country), this.settings.exchangeRate(currency).orElseThrow(), minorUnits(currency)));
		}
		catch (ArithmeticException ex) {
			throw ApiException.unprocessable("tutoring.price_floor_unreachable");
		}
	}

	/** The floor as the family of the tutor reads it: major units with the currency code ("120.00 ETB"). */
	private String display(long minor, String currency) {
		return java.math.BigDecimal.valueOf(minor, minorUnits(currency)).toPlainString() + " " + currency;
	}

	private String currencyOf(String country) {
		return this.countries.forCountry(country).currencyCode();
	}

	private int minorUnits(String currency) {
		return this.jdbc.sql("select minor_units from currencies where code = :c").param("c", currency).query(Integer.class).single();
	}

	private void writeSubjects(UUID serviceId, Set<UUID> subjects) {
		for (UUID subject : subjects) {
			this.jdbc.sql("insert into tutor_service_subjects (service_id, tutor_subject_id) values (:s, :t)").param("s", serviceId).param("t", subject).update();
		}
	}

	private void writeLocations(UUID serviceId, Set<UUID> places) {
		for (UUID place : places) {
			this.jdbc.sql("insert into tutor_service_locations (service_id, tutor_location_id) values (:s, :l)").param("s", serviceId).param("l", place).update();
		}
	}

	private void writePrices(UUID serviceId, String country, Map<Integer, Long> prices) {
		String currency = currencyOf(country);
		prices.forEach((minutes, price) -> this.jdbc.sql("""
				insert into tutor_service_prices (service_id, duration_minutes, price_minor, currency_code) values (:s, :d, :p, :c)""")
			.param("s", serviceId)
			.param("d", minutes)
			.param("p", price)
			.param("c", currency)
			.update());
	}

	private long subjectCount(UUID serviceId) {
		return this.jdbc.sql("select count(*) from tutor_service_subjects where service_id = :s").param("s", serviceId).query(Long.class).single();
	}

	private long locationCount(UUID serviceId) {
		return this.jdbc.sql("select count(*) from tutor_service_locations where service_id = :s").param("s", serviceId).query(Long.class).single();
	}

	private static int pick(Integer requested, int current, String field, List<String> changed) {
		if (requested == null || requested == current) {
			return current;
		}
		changed.add(field);
		return requested;
	}

	/** The age groups by name, each once, sorted; a null entry is a mistake of the caller (400), not a server error. */
	private static List<String> ageNames(List<AgeGroup> groups) {
		if (groups == null) {
			return List.of();
		}
		if (groups.stream().anyMatch(java.util.Objects::isNull)) {
			throw ApiException.badRequest("tutoring.service_invalid");
		}
		return groups.stream().map(AgeGroup::name).distinct().sorted().toList();
	}

	/** Plain text of at most {@code max} characters, or null when empty. */
	private static String text(String raw, int max) {
		if (raw == null) {
			return null;
		}
		String text = PlainText.clean(raw);
		if (PlainText.length(text) > max) {
			throw ApiException.badRequest("tutor.text_too_long");
		}
		return text.isEmpty() ? null : text;
	}

	private static ZoneId zone(String id) {
		try {
			ZoneId.of(id);
		}
		catch (DateTimeException ex) {
			throw ApiException.badRequest("tutoring.time_off_invalid");
		}
		if (!ZoneId.getAvailableZoneIds().contains(id)) {
			throw ApiException.badRequest("tutoring.time_off_invalid");
		}
		return ZoneId.of(id);
	}

	/** Whether the tutor has any service row (active or paused): then the delivery flags and the rate follow the services. */
	boolean hasServices(UUID tutorId) {
		return this.jdbc.sql("select exists (select 1 from tutor_services where tutor_id = :t)").param("t", tutorId).query(Boolean.class).single();
	}

}
