package com.nemaz.school.tutoring.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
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
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.identity.AdultConfirmation;
import com.nemaz.school.identity.UserDirectory;
import com.nemaz.school.notifications.NotificationRequest;
import com.nemaz.school.notifications.NotificationService;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.tenancy.CountryResolver;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;
import com.nemaz.school.tutoring.application.HomeRequestModels.AddressRequest;
import com.nemaz.school.tutoring.application.HomeRequestModels.AddressView;
import com.nemaz.school.tutoring.application.HomeRequestModels.AgeBand;
import com.nemaz.school.tutoring.application.HomeRequestModels.AnswerRequest;
import com.nemaz.school.tutoring.application.HomeRequestModels.ClosedBy;
import com.nemaz.school.tutoring.application.HomeRequestModels.FamilyCapabilities;
import com.nemaz.school.tutoring.application.HomeRequestModels.FamilyHomeRequest;
import com.nemaz.school.tutoring.application.HomeRequestModels.FamilyLearner;
import com.nemaz.school.tutoring.application.HomeRequestModels.HomeRequestCreate;
import com.nemaz.school.tutoring.application.HomeRequestModels.HomeRequestCreated;
import com.nemaz.school.tutoring.application.HomeRequestModels.HomeStatus;
import com.nemaz.school.tutoring.application.HomeRequestModels.ProposeRequest;
import com.nemaz.school.tutoring.application.HomeRequestModels.ReasonCode;
import com.nemaz.school.tutoring.application.HomeRequestModels.ReasonRequest;
import com.nemaz.school.tutoring.application.HomeRequestModels.TimeOption;
import com.nemaz.school.tutoring.application.HomeRequestModels.TimeView;
import com.nemaz.school.tutoring.application.HomeRequestModels.TutorCapabilities;
import com.nemaz.school.tutoring.application.HomeRequestModels.TutorHomeRequest;
import com.nemaz.school.tutoring.application.HomeRequestModels.TutorLearner;
import com.nemaz.school.tutoring.application.LearnerModels.LearnerKind;
import com.nemaz.school.tutoring.application.LearnerModels.LearnerView;
import com.nemaz.school.tutors.HomeServiceOffers;
import com.nemaz.school.tutors.HomeServiceOffers.HomeOffer;
import com.nemaz.school.tutors.TutorContacts;
import com.nemaz.school.tutors.TutorSafeguardingChecks;

import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.dao.DataAccessException;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Home tutorials (M48, docs/Tutor_Marketplace.md 4.3 and 5): a family asks a tutor to come to the learner's home, the tutor accepts,
 * declines or proposes other times, and only after an acceptance does the family give the address. No money, no commission, no payment.
 * <ul>
 * <li><b>Who asks:</b> a verified adult ({@link AdultConfirmation}) in a country where {@code tutoring.enabled} and
 * {@code tutoring.home_enabled} are on, for <em>their own</em> learner (a linked child needs a link that allows booking and paying,
 * read live), of a tutor who is contactable now, with an ACTIVE HOME service that covers the family's area. A learner under 18 needs
 * {@link TutorSafeguardingChecks#mayTeachMinors} and a service open to children; a "no" there is the same 404 as an unknown tutor.</li>
 * <li><b>States</b> (the database refuses any other move): REQUESTED to ACCEPTED, DECLINED, PROPOSED or CANCELLED; PROPOSED to ACCEPTED,
 * DECLINED or CANCELLED; ACCEPTED to COMPLETED or CANCELLED. An unanswered request ends CANCELLED (EXPIRED, by the system).</li>
 * <li><b>Limits:</b> a few new requests per adult a day, one live request per adult and tutor, one to five times, notice and horizon of
 * the service.</li>
 * <li><b>The address</b> is given only after the acceptance (ACCEPTED), sealed with {@link HomeAddressCipher}, read only by the accepted
 * tutor and the requesting adult until the last agreed lesson plus {@code tutoring.home_address_retention_days}, erased when the
 * arrangement ends, never in a list, a log, an audit row, an event, a notification or an error; every read is audited (ids only) and
 * rate limited (fails closed).</li>
 * <li><b>What the tutor sees of a child:</b> a first name, an age band and a grade, and the requirements text while the request is on.</li>
 * </ul>
 */
@Service
@Transactional
public class HomeRequestService {

	static final int MAX_TIMES = 5;

	static final int REQUIREMENTS_MAX = 1000;

	static final int ADDRESS_MIN = 5;

	static final int ADDRESS_MAX = 300;

	private static final int READS_PER_HOUR = 600;

	private static final int WRITES_PER_HOUR = 60;

	private static final int NEW_REQUESTS_PER_DAY = 5;

	private static final int ADDRESS_READS_PER_HOUR = 60;

	private static final int ADDRESS_WRITES_PER_HOUR = 20;

	/** How long after the last agreed lesson the tutor can still read the address (a lesson that runs over, a late look at the way home). */
	static final Duration TUTOR_GRACE = Duration.ofHours(2);

	private static final int DEFAULT_RETENTION_DAYS = 30;

	private static final int DEFAULT_EXPIRY_HOURS = 72;

	static final String SOURCE = "tutoring_home_request";

	static final String ENABLED = "tutoring.enabled";

	static final String HOME_ENABLED = "tutoring.home_enabled";

	static final String RETENTION_DAYS = "tutoring.home_address_retention_days";

	static final String EXPIRY_HOURS = "tutoring.home_request_expiry_hours";

	private static final String COLUMNS = """
			id, learner_id, requested_by, tutor_id, service_id, area_id, time_zone, buffer_minutes, requirements, status, expires_at, closed_by, reason_code,
			closed_at, accepted_at, last_lesson_end_at, address_envelope is not null as address_given, address_set_at, created_at, version""";

	private final JdbcClient jdbc;

	private final AdultConfirmation adults;

	private final UserDirectory users;

	private final CountryResolver countries;

	private final SettingsService settings;

	private final LearnerService learners;

	private final TutorContacts contacts;

	private final HomeServiceOffers offers;

	private final TutorSafeguardingChecks safeguarding;

	private final BookingStore store;

	private final HomeLessonBlocks blocks;

	private final HomeRequestMaintenance maintenance;

	private final HomeAddressCipher cipher;

	private final NotificationService notifications;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final Clock clock;

	HomeRequestService(JdbcClient jdbc, AdultConfirmation adults, UserDirectory users, CountryResolver countries, SettingsService settings, LearnerService learners,
			TutorContacts contacts, HomeServiceOffers offers, TutorSafeguardingChecks safeguarding, BookingStore store, HomeLessonBlocks blocks,
			HomeRequestMaintenance maintenance, HomeAddressCipher cipher,
			NotificationService notifications, RateLimiter limiter, AuditLog audit, Clock clock) {
		this.jdbc = jdbc;
		this.adults = adults;
		this.users = users;
		this.countries = countries;
		this.settings = settings;
		this.learners = learners;
		this.contacts = contacts;
		this.offers = offers;
		this.safeguarding = safeguarding;
		this.store = store;
		this.blocks = blocks;
		this.maintenance = maintenance;
		this.cipher = cipher;
		this.notifications = notifications;
		this.limiter = limiter;
		this.audit = audit;
		this.clock = clock;
	}

	// --- who ---------------------------------------------------------------------------------------

	/**
	 * The caller as a family: a student's or managed account is 404 first (a child learns nothing about the marketplace), then the
	 * marketplace (and, when {@code home}, home tutorials) must be on in the caller's country, then a verified adult. Answers the country.
	 */
	private String requireFamily(CurrentUser user, boolean write, boolean home) {
		UUID id = user.userId();
		if (this.adults.isChildAccount(id)) {
			throw ApiException.notFound("tutoring.not_found");
		}
		String preferred = Optional.ofNullable(this.users.preferences(List.of(id)).get(id)).map(UserDirectory.UserPreferences::homeCountryCode).orElse(null);
		String country = this.countries.forUser(preferred).code();
		requireOn(country, home);
		if (!this.adults.isVerifiedAdult(id)) {
			throw ApiException.forbidden("tutoring.not_available");
		}
		consume(write ? "tutoring-home-write" : "tutoring-home-read", id, write ? WRITES_PER_HOUR : READS_PER_HOUR, Duration.ofHours(1));
		return country;
	}

	/** The caller as a tutor: an account without a tutor profile (a student's included) is 404; the tutor's own country decides the switches. */
	private String requireTutor(CurrentUser user, boolean write, boolean home) {
		UUID id = user.userId();
		if (this.adults.isChildAccount(id) || !this.contacts.isTutor(id)) {
			throw ApiException.notFound("tutoring.not_found");
		}
		String country = this.offers.tutorCountry(id).orElseThrow(() -> ApiException.notFound("tutoring.not_found"));
		requireOn(country, home);
		consume(write ? "tutoring-home-write" : "tutoring-home-read", id, write ? WRITES_PER_HOUR : READS_PER_HOUR, Duration.ofHours(1));
		return country;
	}

	private void requireOn(String country, boolean home) {
		if (!this.settings.getBoolean(ENABLED, SettingScope.country(country))) {
			throw ApiException.forbidden("tutoring.disabled");
		}
		if (home && !this.settings.getBoolean(HOME_ENABLED, SettingScope.country(country))) {
			throw ApiException.forbidden("tutoring.home_disabled");
		}
	}

	private void consume(String bucket, UUID user, int limit, Duration window) {
		this.limiter.consume(bucket, user.toString(), limit, window, "tutoring.rate_limited", RateLimiter.FailureMode.CLOSED);
	}

	// --- rows --------------------------------------------------------------------------------------

	private record Row(UUID id, UUID learnerId, UUID requestedBy, UUID tutorId, UUID serviceId, UUID areaId, String timeZone, int buffer, String requirements,
			HomeStatus status, Instant expiresAt, ClosedBy closedBy, ReasonCode reason, Instant closedAt, Instant acceptedAt, Instant lastLessonEnd, boolean addressGiven,
			Instant createdAt, int version) {
	}

	private static Row row(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		String by = rs.getString("closed_by");
		String reason = rs.getString("reason_code");
		return new Row(Rows.uuid(rs, "id"), Rows.uuid(rs, "learner_id"), Rows.uuid(rs, "requested_by"), Rows.uuid(rs, "tutor_id"), Rows.uuid(rs, "service_id"),
				Rows.uuid(rs, "area_id"), rs.getString("time_zone"), rs.getInt("buffer_minutes"), rs.getString("requirements"), HomeStatus.valueOf(rs.getString("status")),
				Rows.instant(rs, "expires_at"), (by == null) ? null : ClosedBy.valueOf(by), (reason == null) ? null : ReasonCode.valueOf(reason), Rows.instant(rs, "closed_at"),
				Rows.instant(rs, "accepted_at"), Rows.instant(rs, "last_lesson_end_at"), rs.getBoolean("address_given"), Rows.instant(rs, "created_at"), rs.getInt("version"));
	}

	private Row familyRow(UUID user, UUID id, boolean lock) {
		return this.jdbc.sql("select " + COLUMNS + " from tutoring_home_requests where id = :id and requested_by = :u" + (lock ? " for update" : ""))
			.param("id", id)
			.param("u", user)
			.query(HomeRequestService::row)
			.optional()
			.orElseThrow(() -> ApiException.notFound("tutoring.home_request_not_found"));
	}

	private Row tutorRow(UUID tutor, UUID id, boolean lock) {
		return this.jdbc.sql("select " + COLUMNS + " from tutoring_home_requests where id = :id and tutor_id = :u" + (lock ? " for update" : ""))
			.param("id", id)
			.param("u", tutor)
			.query(HomeRequestService::row)
			.optional()
			.orElseThrow(() -> ApiException.notFound("tutoring.home_request_not_found"));
	}

	private Instant now() {
		return this.clock.instant();
	}

	private int retentionDays() {
		return this.settings.getInt(RETENTION_DAYS, SettingScope.platform()).orElse(DEFAULT_RETENTION_DAYS);
	}

	private int expiryHours() {
		return this.settings.getInt(EXPIRY_HOURS, SettingScope.platform()).orElse(DEFAULT_EXPIRY_HOURS);
	}

	/** The family's window: the end of the last agreed lesson plus the retention period. */
	private Instant readableUntil(Row row) {
		return (row.lastLessonEnd() == null) ? null : row.lastLessonEnd().plus(Duration.ofDays(retentionDays()));
	}

	/** The tutor needs the address only to get to the lessons: their window ends shortly after the last agreed lesson. */
	private Instant tutorReadableUntil(Row row) {
		return (row.lastLessonEnd() == null) ? null : row.lastLessonEnd().plus(TUTOR_GRACE);
	}

	private boolean expired(Row row) {
		return row.expiresAt() != null && !row.expiresAt().isAfter(now());
	}

	// --- creating ----------------------------------------------------------------------------------

	public HomeRequestCreated create(CurrentUser user, HomeRequestCreate r) {
		String country = requireFamily(user, true, true);
		UUID owner = user.userId();
		String requirements = requirements(r.requirements());
		// one adult's requests change one at a time, so the limit of one live request per tutor cannot be passed by two calls together
		this.jdbc.sql("select id from users where id = :id for update").param("id", owner).query(UUID.class).optional();
		LearnerView learner = this.learners.usable(owner, r.learnerId()).orElseThrow(() -> ApiException.notFound("tutoring.learner_not_found"));
		if (r.tutorId().equals(owner)) {
			throw ApiException.notFound("tutoring.home_tutor_not_found");
		}
		// the tutor as this adult may meet them now: listed, subscribed, accepting learners, same country (anything else: the same 404)
		this.contacts.contactable(r.tutorId(), country).orElseThrow(() -> ApiException.notFound("tutoring.home_tutor_not_found"));
		HomeOffer offer = this.offers.activeOffer(r.tutorId(), r.serviceId()).orElseThrow(() -> ApiException.notFound("tutoring.home_tutor_not_found"));
		// the safeguarding gate of D58, the service's age groups and its places: a "no" never explains itself to a family (one answer, no oracle)
		boolean ages = learner.minor() ? (offer.acceptsMinors() && this.safeguarding.mayTeachMinors(r.tutorId())) : offer.acceptsAdults();
		if (!ages || !this.offers.servesArea(r.serviceId(), r.areaId())) {
			throw ApiException.notFound("tutoring.home_tutor_not_found");
		}
		List<TimeOption> times = validTimes(r.preferredTimes(), offer, country);
		// a request that ran out of time but was not yet processed by the job is not live
		this.maintenance.expireDue(owner, r.tutorId());
		boolean live = this.jdbc.sql("""
				select exists (select 1 from tutoring_home_requests where requested_by = :u and tutor_id = :t and learner_id = :l and status in ('REQUESTED', 'ACCEPTED', 'PROPOSED'))""")
			.param("u", owner)
			.param("t", r.tutorId())
			.param("l", r.learnerId())
			.query(Boolean.class)
			.single();
		if (live) {
			throw ApiException.conflict("tutoring.home_request_exists");
		}
		// only a request that would be made counts against the day's allowance (a refused attempt has the hourly limit of every write)
		consume("tutoring-home-request-day", owner, NEW_REQUESTS_PER_DAY, Duration.ofDays(1));
		UUID id = Ids.newId();
		Instant now = now();
		Instant expires = now.plus(Duration.ofHours(expiryHours()));
		try {
			this.jdbc.sql("""
					insert into tutoring_home_requests (id, learner_id, requested_by, tutor_id, service_id, area_id, time_zone, buffer_minutes, requirements, status, expires_at,
					                                    created_at, updated_at)
					values (:id, :l, :u, :t, :s, :a, :z, :b, :req, 'REQUESTED', :exp, :now, :now)""")
				.param("id", id)
				.param("l", r.learnerId())
				.param("u", owner)
				.param("t", r.tutorId())
				.param("s", r.serviceId())
				.param("a", r.areaId())
				.param("z", offer.timeZone())
				.param("b", offer.bufferMinutes())
				.param("req", requirements)
				.param("exp", Timestamp.from(expires))
				.param("now", Timestamp.from(now))
				.update();
		}
		catch (DuplicateKeyException ex) {
			throw ApiException.conflict("tutoring.home_request_exists");
		}
		insertTimes(id, "PREFERRED", times);
		this.audit.record(AuditEntry.of("tutoring.home_request.create", AuditOutcome.SUCCESS)
			.target(SOURCE, id)
			.metadata("tutorId", r.tutorId().toString())
			.metadata("learnerKind", learner.kind().name())
			.metadata("times", times.size()));
		notify("TUTORING_HOME_REQUEST_RECEIVED", r.tutorId(), "/tutors/me/home-requests/" + id, id);
		return new HomeRequestCreated(id, HomeStatus.REQUESTED, expires);
	}

	private String requirements(String raw) {
		String text = PlainText.clean(raw);
		if (text.isEmpty()) {
			return null;
		}
		if (PlainText.length(text) > REQUIREMENTS_MAX) {
			throw ApiException.badRequest("tutoring.home_request_invalid");
		}
		return text;
	}

	/**
	 * One to five distinct lesson times (whole minutes) of an allowed length, between the service's minimum notice and its booking horizon.
	 * Instants with seconds are refused so that what is stored equals what was sent and an exact match is always possible.
	 */
	private List<TimeOption> validTimes(List<TimeOption> times, HomeOffer offer, String country) {
		if (times == null || times.isEmpty() || times.size() > MAX_TIMES) {
			throw ApiException.badRequest("tutoring.home_times_invalid");
		}
		Set<Integer> allowed = new HashSet<>();
		for (int d : this.settings.getObject("tutoring.durations", SettingScope.country(country), int[].class).orElse(new int[0])) {
			allowed.add(d);
		}
		Instant now = now();
		Instant earliest = now.plus(Duration.ofHours(offer.minNoticeHours()));
		Instant latest = now.plus(Duration.ofDays(offer.bookingHorizonDays()));
		Set<Instant> seen = new HashSet<>();
		for (TimeOption t : times) {
			if (t == null || t.startsAt() == null || t.durationMinutes() == null) {
				throw ApiException.badRequest("tutoring.home_times_invalid");
			}
			if (!allowed.contains(t.durationMinutes())) {
				throw ApiException.badRequest("tutoring.duration_invalid");
			}
			if (t.startsAt().getNano() != 0 || t.startsAt().getEpochSecond() % 60 != 0 || t.startsAt().isBefore(earliest) || t.startsAt().isAfter(latest)
					|| !seen.add(t.startsAt())) {
				throw ApiException.badRequest("tutoring.home_times_invalid");
			}
		}
		return List.copyOf(times);
	}

	/** Writes the times of one kind and answers the id of each row (an AGREED row is the source of the lesson's block). */
	private List<UUID> insertTimes(UUID requestId, String kind, List<TimeOption> times) {
		List<UUID> ids = new ArrayList<>();
		int position = 1;
		for (TimeOption t : times) {
			UUID id = Ids.newId();
			this.jdbc.sql("""
					insert into tutoring_home_request_times (id, request_id, kind, position, starts_at, duration_minutes) values (:id, :r, :k, :p, :s, :d)""")
				.param("id", id)
				.param("r", requestId)
				.param("k", kind)
				.param("p", position++)
				.param("s", Timestamp.from(t.startsAt()))
				.param("d", t.durationMinutes())
				.update();
			ids.add(id);
		}
		return ids;
	}

	private List<TimeOption> times(UUID requestId, String kind) {
		return this.jdbc.sql("select starts_at, duration_minutes from tutoring_home_request_times where request_id = :r and kind = :k order by position")
			.param("r", requestId)
			.param("k", kind)
			.query((rs, i) -> new TimeOption(Rows.instant(rs, "starts_at"), rs.getInt("duration_minutes")))
			.list();
	}

	private static List<TimeView> views(List<TimeOption> times) {
		return times.stream().map((t) -> new TimeView(t.startsAt(), t.startsAt().plus(Duration.ofMinutes(t.durationMinutes())), t.durationMinutes())).toList();
	}

	// --- family: reading ---------------------------------------------------------------------------

	@Transactional(readOnly = true)
	public CursorPage<FamilyHomeRequest> listForFamily(CurrentUser user, HomeStatus status, String cursor, Integer limit) {
		requireFamily(user, false, true);
		return page("requested_by", user.userId(), status, cursor, limit, (row, area) -> familyView(row, area));
	}

	@Transactional(readOnly = true)
	public FamilyHomeRequest getForFamily(CurrentUser user, UUID id) {
		requireFamily(user, false, true);
		return familyView(familyRow(user.userId(), id, false));
	}

	@Transactional(readOnly = true)
	public CursorPage<TutorHomeRequest> listForTutor(CurrentUser user, HomeStatus status, String cursor, Integer limit) {
		requireTutor(user, false, true);
		requireStanding(user.userId());
		return page("tutor_id", user.userId(), status, cursor, limit, (row, area) -> tutorView(row, true, area));
	}

	@Transactional(readOnly = true)
	public TutorHomeRequest getForTutor(CurrentUser user, UUID id) {
		requireTutor(user, false, true);
		requireStanding(user.userId());
		TutorHomeRequest view = tutorView(tutorRow(user.userId(), id, false), true);
		if (view == null) {
			throw ApiException.notFound("tutoring.home_request_not_found");
		}
		return view;
	}

	/** A tutor who is not in good standing (suspended, not verified, closed account) has no home tutorial requests to read: 404 like no tutor profile. */
	private void requireStanding(UUID tutorId) {
		if (!this.contacts.inGoodStanding(tutorId)) {
			throw ApiException.notFound("tutoring.not_found");
		}
	}

	private <T> CursorPage<T> page(String column, UUID owner, HomeStatus status, String cursor, Integer limit, java.util.function.BiFunction<Row, java.util.function.Function<UUID, String>, T> view) {
		int size = Cursors.clampLimit(limit);
		List<String> position = (cursor != null) ? Cursors.decode(cursor, 2) : null;
		var sql = this.jdbc.sql("select " + COLUMNS + " from tutoring_home_requests where " + column + " = :u" + ((status != null) ? " and status = :st" : "")
				+ ((position != null) ? " and (created_at, id) < (cast(:at as timestamptz), cast(:cid as uuid))" : "") + " order by created_at desc, id desc limit :n")
			.param("u", owner)
			.param("n", size + 1);
		if (status != null) {
			sql = sql.param("st", status.name());
		}
		if (position != null) {
			try {
				sql = sql.param("at", Timestamp.from(Instant.parse(position.get(0)))).param("cid", UUID.fromString(position.get(1)));
			}
			catch (RuntimeException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
		}
		List<Row> rows = sql.query(HomeRequestService::row).list();
		boolean more = rows.size() > size;
		List<Row> pageRows = more ? rows.subList(0, size) : rows;
		// a view may be withheld (null): the page then has fewer items, never a placeholder
		// the names of the page's areas in one read
		java.util.function.Function<UUID, String> area = areaLookup(pageRows.stream().map(Row::areaId).toList());
		List<T> items = pageRows.stream().map((row) -> view.apply(row, area)).filter(java.util.Objects::nonNull).toList();
		String next = more ? Cursors.encode(pageRows.getLast().createdAt().toString(), pageRows.getLast().id().toString()) : null;
		return new CursorPage<>(items, next);
	}

	private FamilyHomeRequest familyView(Row row) {
		return familyView(row, areaLookup(List.of(row.areaId())));
	}

	private FamilyHomeRequest familyView(Row row, java.util.function.Function<UUID, String> area) {
		Optional<LearnerView> learner = this.learners.usable(row.requestedBy(), row.learnerId());
		FamilyLearner shown = learner.map((l) -> new FamilyLearner(l.id(), l.kind(), l.firstName(), l.ageYears(), true))
			.orElseGet(() -> new FamilyLearner(row.learnerId(), null, null, null, false));
		Instant until = (row.status() == HomeStatus.ACCEPTED && row.addressGiven()) ? readableUntil(row) : null;
		boolean open = !expired(row);
		boolean inWindow = row.status() == HomeStatus.ACCEPTED && !now().isAfter(readableUntil(row));
		FamilyCapabilities caps = new FamilyCapabilities(row.status() == HomeStatus.PROPOSED && open, row.status() == HomeStatus.PROPOSED && open,
				row.status() == HomeStatus.REQUESTED || row.status() == HomeStatus.PROPOSED || row.status() == HomeStatus.ACCEPTED, inWindow,
				inWindow && row.addressGiven());
		return new FamilyHomeRequest(row.id(), row.status(), row.tutorId(), this.contacts.displayName(row.tutorId()), row.serviceId(), shown, row.areaId(), area.apply(row.areaId()), row.timeZone(),
				row.requirements(), views(times(row.id(), "PREFERRED")), views(times(row.id(), "PROPOSED")), views(times(row.id(), "AGREED")), row.expiresAt(), row.reason(),
				row.closedBy(), row.addressGiven(), until, row.createdAt(), row.version(), caps);
	}

	/**
	 * What the tutor reads: a first name, an age band and a grade of the learner and the requirements text, read live, and nothing about
	 * who the family is. A request that has ended (declined, cancelled or completed) shows neither the learner nor the text. A request for a
	 * learner under 18 needs {@link TutorSafeguardingChecks#mayTeachMinors} now: without it the view is withheld ({@code strict}: {@code null}, which is a
	 * 404 or a missing item) or, for the answer to the tutor's own action, redacted.
	 */
	private TutorHomeRequest tutorView(Row row, boolean strict) {
		return tutorView(row, strict, areaLookup(List.of(row.areaId())));
	}

	private TutorHomeRequest tutorView(Row row, boolean strict, java.util.function.Function<UUID, String> area) {
		boolean ended = row.status() == HomeStatus.DECLINED || row.status() == HomeStatus.CANCELLED || row.status() == HomeStatus.COMPLETED;
		TutorLearner learner = null;
		boolean redact = false;
		if (!ended) {
			Optional<LearnerView> read = this.learners.usable(row.requestedBy(), row.learnerId());
			if (read.isPresent() && read.get().minor() && !this.safeguarding.mayTeachMinors(row.tutorId())) {
				if (strict) {
					return null;
				}
				redact = true;
			}
			else {
				learner = read.map(HomeRequestService::tutorLearner).orElse(null);
			}
		}
		List<TimeOption> agreed = times(row.id(), "AGREED");
		boolean open = !expired(row);
		boolean finished = row.lastLessonEnd() != null && !agreed.isEmpty() && !row.lastLessonEnd().isAfter(now());
		boolean inWindow = row.status() == HomeStatus.ACCEPTED && !now().isAfter(tutorReadableUntil(row)) && !redact;
		TutorCapabilities caps = new TutorCapabilities(row.status() == HomeStatus.REQUESTED && open, row.status() == HomeStatus.REQUESTED && open,
				row.status() == HomeStatus.REQUESTED && open, row.status() == HomeStatus.ACCEPTED && finished,
				row.status() == HomeStatus.PROPOSED || row.status() == HomeStatus.ACCEPTED, inWindow && row.addressGiven());
		Instant until = (row.status() == HomeStatus.ACCEPTED && row.addressGiven() && !redact) ? tutorReadableUntil(row) : null;
		return new TutorHomeRequest(row.id(), row.status(), learner, row.areaId(), area.apply(row.areaId()), row.timeZone(), (ended || redact) ? null : row.requirements(),
				views(times(row.id(), "PREFERRED")), views(times(row.id(), "PROPOSED")), views(agreed), row.expiresAt(), row.reason(), row.closedBy(), row.addressGiven(), until,
				row.createdAt(), row.version(), caps);
	}

	/** The family's area in the language of the request (Accept-Language), else English, else any name the area has; null when it has none. */
	private java.util.function.Function<UUID, String> areaLookup(java.util.Collection<UUID> areaIds) {
		Map<UUID, Map<String, String>> names = this.offers.areaNames(areaIds);
		java.util.Locale locale = LocaleContextHolder.getLocale();
		return (id) -> AreaNames.pick(names.get(id), locale);
	}

	private static TutorLearner tutorLearner(LearnerView l) {
		AgeBand band = (l.kind() == LearnerKind.SELF) ? AgeBand.ADULT : band(l.ageYears());
		Map<String, String> grade = (l.grade() == null) ? null : l.grade().name();
		return new TutorLearner(l.firstName(), band, l.gradeLabel(), grade);
	}

	private static AgeBand band(Integer age) {
		if (age == null) {
			return AgeBand.UNKNOWN;
		}
		if (age < 6) {
			return AgeBand.UNDER_6;
		}
		if (age < 10) {
			return AgeBand.FROM_6_TO_9;
		}
		if (age < 14) {
			return AgeBand.FROM_10_TO_13;
		}
		return (age < 18) ? AgeBand.FROM_14_TO_17 : AgeBand.ADULT;
	}

	// --- tutor: answering --------------------------------------------------------------------------

	public TutorHomeRequest accept(CurrentUser user, UUID id, AnswerRequest answer) {
		requireTutor(user, true, true);
		Row row = tutorRow(user.userId(), id, true);
		requireState(row, HomeStatus.REQUESTED);
		if (expired(row)) {
			throw ApiException.conflict("tutoring.home_request_expired");
		}
		agree(row, answer, "PREFERRED");
		this.audit.record(AuditEntry.of("tutoring.home_request.accept", AuditOutcome.SUCCESS).target(SOURCE, id).metadata("by", "TUTOR"));
		notify("TUTORING_HOME_REQUEST_ACCEPTED", row.requestedBy(), "/tutoring/home-requests/" + id, id);
		return tutorView(tutorRow(user.userId(), id, false), false);
	}

	public TutorHomeRequest decline(CurrentUser user, UUID id, ReasonRequest reason) {
		requireTutor(user, true, false);
		if (reason == null || reason.reasonCode() == null) {
			throw ApiException.badRequest("tutoring.home_reason_required");
		}
		Row row = tutorRow(user.userId(), id, true);
		requireState(row, HomeStatus.REQUESTED);
		close(row, HomeStatus.DECLINED, ClosedBy.TUTOR, reason(reason));
		this.audit.record(AuditEntry.of("tutoring.home_request.decline", AuditOutcome.SUCCESS).target(SOURCE, id).metadata("reason", reason.reasonCode().name()));
		notify("TUTORING_HOME_REQUEST_DECLINED", row.requestedBy(), "/tutoring/home-requests/" + id, id);
		return tutorView(tutorRow(user.userId(), id, false), false);
	}

	public TutorHomeRequest propose(CurrentUser user, UUID id, ProposeRequest proposal) {
		String country = requireTutor(user, true, true);
		requireStanding(user.userId());
		Row row = tutorRow(user.userId(), id, true);
		requireState(row, HomeStatus.REQUESTED);
		if (expired(row)) {
			throw ApiException.conflict("tutoring.home_request_expired");
		}
		HomeOffer offer = activeOffer(row);
		List<TimeOption> times = validTimes(proposal.proposedTimes(), offer, country);
		Instant now = now();
		this.jdbc.sql("delete from tutoring_home_request_times where request_id = :r and kind = 'PROPOSED'").param("r", id).update();
		insertTimes(id, "PROPOSED", times);
		this.jdbc.sql("""
				update tutoring_home_requests set status = 'PROPOSED', proposed_at = :now, expires_at = :exp, updated_at = :now, version = version + 1 where id = :id""")
			.param("now", Timestamp.from(now))
			.param("exp", Timestamp.from(now.plus(Duration.ofHours(expiryHours()))))
			.param("id", id)
			.update();
		this.audit.record(AuditEntry.of("tutoring.home_request.propose", AuditOutcome.SUCCESS).target(SOURCE, id).metadata("times", times.size()));
		notify("TUTORING_HOME_REQUEST_PROPOSED", row.requestedBy(), "/tutoring/home-requests/" + id, id);
		return tutorView(tutorRow(user.userId(), id, false), false);
	}

	public TutorHomeRequest complete(CurrentUser user, UUID id) {
		requireTutor(user, true, false);
		Row row = tutorRow(user.userId(), id, true);
		requireState(row, HomeStatus.ACCEPTED);
		// an arrangement is completed when its lessons have taken place; ending it earlier is a cancellation
		if (row.lastLessonEnd() == null || row.lastLessonEnd().isAfter(now())) {
			throw ApiException.conflict("tutoring.home_not_finished");
		}
		close(row, HomeStatus.COMPLETED, ClosedBy.TUTOR, null);
		this.audit.record(AuditEntry.of("tutoring.home_request.complete", AuditOutcome.SUCCESS).target(SOURCE, id));
		return tutorView(tutorRow(user.userId(), id, false), false);
	}

	public TutorHomeRequest cancelByTutor(CurrentUser user, UUID id, ReasonRequest reason) {
		requireTutor(user, true, false);
		Row row = tutorRow(user.userId(), id, true);
		if (row.status() != HomeStatus.PROPOSED && row.status() != HomeStatus.ACCEPTED) {
			throw ApiException.conflict("tutoring.home_request_state");
		}
		close(row, HomeStatus.CANCELLED, ClosedBy.TUTOR, reason(reason));
		this.audit.record(AuditEntry.of("tutoring.home_request.cancel", AuditOutcome.SUCCESS).target(SOURCE, id).metadata("by", "TUTOR"));
		notify("TUTORING_HOME_REQUEST_CANCELLED", row.requestedBy(), "/tutoring/home-requests/" + id, id);
		return tutorView(tutorRow(user.userId(), id, false), false);
	}

	// --- family: answering -------------------------------------------------------------------------

	public FamilyHomeRequest acceptProposal(CurrentUser user, UUID id, AnswerRequest answer) {
		requireFamily(user, true, true);
		Row row = familyRow(user.userId(), id, true);
		requireState(row, HomeStatus.PROPOSED);
		if (expired(row)) {
			throw ApiException.conflict("tutoring.home_request_expired");
		}
		this.learners.usable(user.userId(), row.learnerId()).orElseThrow(() -> ApiException.notFound("tutoring.learner_not_found"));
		agree(row, answer, "PROPOSED");
		this.audit.record(AuditEntry.of("tutoring.home_request.accept", AuditOutcome.SUCCESS).target(SOURCE, id).metadata("by", "FAMILY"));
		notify("TUTORING_HOME_REQUEST_ACCEPTED", row.tutorId(), "/tutors/me/home-requests/" + id, id);
		return familyView(familyRow(user.userId(), id, false));
	}

	public FamilyHomeRequest declineProposal(CurrentUser user, UUID id, ReasonRequest reason) {
		requireFamily(user, true, false);
		Row row = familyRow(user.userId(), id, true);
		requireState(row, HomeStatus.PROPOSED);
		close(row, HomeStatus.DECLINED, ClosedBy.FAMILY, (reason == null || reason.reasonCode() == null) ? ReasonCode.TIMES_DONT_FIT : reason.reasonCode());
		this.audit.record(AuditEntry.of("tutoring.home_request.decline", AuditOutcome.SUCCESS).target(SOURCE, id).metadata("by", "FAMILY"));
		notify("TUTORING_HOME_REQUEST_DECLINED", row.tutorId(), "/tutors/me/home-requests/" + id, id);
		return familyView(familyRow(user.userId(), id, false));
	}

	public FamilyHomeRequest cancelByFamily(CurrentUser user, UUID id, ReasonRequest reason) {
		requireFamily(user, true, false);
		Row row = familyRow(user.userId(), id, true);
		if (row.status() != HomeStatus.REQUESTED && row.status() != HomeStatus.PROPOSED && row.status() != HomeStatus.ACCEPTED) {
			throw ApiException.conflict("tutoring.home_request_state");
		}
		close(row, HomeStatus.CANCELLED, ClosedBy.FAMILY, reason(reason));
		this.audit.record(AuditEntry.of("tutoring.home_request.cancel", AuditOutcome.SUCCESS).target(SOURCE, id).metadata("by", "FAMILY"));
		notify("TUTORING_HOME_REQUEST_CANCELLED", row.tutorId(), "/tutors/me/home-requests/" + id, id);
		return familyView(familyRow(user.userId(), id, false));
	}

	// --- the agreement -----------------------------------------------------------------------------

	private static ReasonCode reason(ReasonRequest r) {
		return (r == null || r.reasonCode() == null || r.reasonCode() == ReasonCode.EXPIRED) ? ReasonCode.OTHER : r.reasonCode();
	}

	private static void requireState(Row row, HomeStatus expected) {
		if (row.status() != expected) {
			throw ApiException.conflict("tutoring.home_request_state");
		}
	}

	private HomeOffer activeOffer(Row row) {
		if (row.serviceId() == null) {
			throw ApiException.conflict("tutoring.home_service_unavailable");
		}
		return this.offers.activeOffer(row.tutorId(), row.serviceId()).orElseThrow(() -> ApiException.conflict("tutoring.home_service_unavailable"));
	}

	/**
	 * Moves a REQUESTED or PROPOSED request to ACCEPTED with the lessons chosen from the offered times ({@code kind}). Everything is read
	 * live: the tutor is in good standing and the service is still ACTIVE and open to this learner's age and area, the learner is still valid (a
	 * linked child's link) and a child still meets the minors rule. Then each lesson becomes a block of the tutor's time widened by the service's
	 * buffer ({@link HomeLessonBlocks}): <b>the exclusion constraint of the blocks decides</b> whether it clashes with an online lesson, a group
	 * session or another home lesson (409 {@code tutoring.home_times_busy}), also when two acceptances race.
	 */
	private void agree(Row row, AnswerRequest answer, String kind) {
		if (!this.contacts.inGoodStanding(row.tutorId())) {
			throw ApiException.conflict("tutoring.home_service_unavailable");
		}
		HomeOffer offer = activeOffer(row);
		LearnerView learner = this.learners.usable(row.requestedBy(), row.learnerId()).orElseThrow(() -> ApiException.conflict("tutoring.home_learner_unavailable"));
		if (learner.minor()) {
			if (!offer.acceptsMinors()) {
				throw ApiException.conflict("tutoring.home_service_unavailable");
			}
			if (!this.safeguarding.mayTeachMinors(row.tutorId())) {
				throw ApiException.conflict("tutoring.home_minors_requirements");
			}
		}
		else if (!offer.acceptsAdults()) {
			throw ApiException.conflict("tutoring.home_service_unavailable");
		}
		if (!this.offers.servesArea(row.serviceId(), row.areaId())) {
			throw ApiException.conflict("tutoring.home_service_unavailable");
		}
		List<TimeOption> offered = times(row.id(), kind);
		List<TimeOption> chosen = offered;
		if (answer != null && answer.agreedTimes() != null) {
			chosen = new ArrayList<>();
			Set<Instant> seen = new HashSet<>();
			for (TimeOption t : answer.agreedTimes()) {
				if (t == null || t.startsAt() == null || t.durationMinutes() == null || !offered.contains(t) || !seen.add(t.startsAt())) {
					throw ApiException.badRequest("tutoring.home_times_not_offered");
				}
				chosen.add(t);
			}
		}
		Instant now = now();
		Instant lastEnd = null;
		for (TimeOption t : chosen) {
			if (!t.startsAt().isAfter(now)) {
				throw ApiException.conflict("tutoring.home_times_passed");
			}
			Instant end = t.startsAt().plus(Duration.ofMinutes(t.durationMinutes()));
			lastEnd = (lastEnd == null || end.isAfter(lastEnd)) ? end : lastEnd;
		}
		// a hold of an online booking that ran out frees its time at the instant it ends (as a new hold does)
		this.store.expireHolds(now, row.tutorId(), null, 100);
		try {
			// M47: an agreed time also writes the learner's block (a trigger): the learner blocks' constraint refuses a lesson or group
			// session of the same learner at that time
			List<UUID> lessons = insertTimes(row.id(), "AGREED", chosen);
			for (int i = 0; i < chosen.size(); i++) {
				this.blocks.insert(row.tutorId(), lessons.get(i), chosen.get(i).startsAt(), chosen.get(i).durationMinutes(), offer.bufferMinutes());
			}
		}
		catch (DataAccessException ex) {
			String constraint = BookingStore.exclusionViolated(ex);
			if (BookingStore.LEARNER_OVERLAP.equals(constraint)) {
				throw ApiException.conflict("tutoring.learner_busy");
			}
			if (constraint != null || BookingStore.deadlock(ex)) {
				// two acceptances racing for the same time may deadlock on the exclusion check: the one aborted lost the race
				throw ApiException.conflict("tutoring.home_times_busy");
			}
			throw ex;
		}
		this.jdbc.sql("""
				update tutoring_home_requests set status = 'ACCEPTED', accepted_at = :now, last_lesson_end_at = :end, expires_at = null, buffer_minutes = :buffer,
				       updated_at = :now, version = version + 1
				 where id = :id""")
			.param("now", Timestamp.from(now))
			.param("end", Timestamp.from(lastEnd))
			.param("buffer", offer.bufferMinutes())
			.param("id", row.id())
			.update();
	}

	/** Ends a request (DECLINED, CANCELLED or COMPLETED): the state, who, why and when, and the address is gone with it. */
	private void close(Row row, HomeStatus to, ClosedBy by, ReasonCode reason) {
		Instant now = now();
		this.jdbc.sql("""
				update tutoring_home_requests set status = :to, closed_by = :by, reason_code = :reason, closed_at = :now, expires_at = null,
				       address_envelope = null, address_set_at = null, updated_at = :now, version = version + 1
				 where id = :id""")
			.param("to", to.name())
			.param("by", by.name())
			.param("reason", (reason == null) ? null : reason.name())
			.param("now", Timestamp.from(now))
			.param("id", row.id())
			.update();
		// the tutor is committed to nothing any more
		this.blocks.releaseAll(row.id());
	}

	// --- the address -------------------------------------------------------------------------------

	/** The family gives (or corrects) the address of an ACCEPTED request. Sealed before it is stored; the plain text lives in memory only. */
	public void putAddress(CurrentUser user, UUID id, AddressRequest request) {
		requireFamily(user, true, true);
		consume("tutoring-home-address-write", user.userId(), ADDRESS_WRITES_PER_HOUR, Duration.ofHours(1));
		Row row = familyRow(user.userId(), id, true);
		requireState(row, HomeStatus.ACCEPTED);
		if (now().isAfter(readableUntil(row))) {
			throw ApiException.conflict("tutoring.home_request_state");
		}
		this.learners.usable(user.userId(), row.learnerId()).orElseThrow(() -> ApiException.notFound("tutoring.learner_not_found"));
		String address = PlainText.clean(request.address());
		int length = PlainText.length(address);
		if (length < ADDRESS_MIN || length > ADDRESS_MAX) {
			throw ApiException.badRequest("tutoring.home_address_invalid");
		}
		String envelope = this.cipher.encrypt(address, HomeAddressCipher.contextOf(id));
		this.jdbc.sql("update tutoring_home_requests set address_envelope = :e, address_set_at = :now, updated_at = :now, version = version + 1 where id = :id")
			.param("e", envelope)
			.param("now", Timestamp.from(now()))
			.param("id", id)
			.update();
		this.audit.record(AuditEntry.of("tutoring.home_address.set", AuditOutcome.SUCCESS).target(SOURCE, id).metadata("keyId", HomeAddressCipher.keyIdOf(envelope)));
		if (!this.notifications.alreadyNotified(row.tutorId(), "TUTORING_HOME_ADDRESS_SHARED", SOURCE, id)) {
			notify("TUTORING_HOME_ADDRESS_SHARED", row.tutorId(), "/tutors/me/home-requests/" + id, id);
		}
	}

	/** The address, to the requesting adult. */
	public AddressView addressForFamily(CurrentUser user, UUID id) {
		requireFamily(user, false, true);
		consume("tutoring-home-address-read", user.userId(), ADDRESS_READS_PER_HOUR, Duration.ofHours(1));
		Row row = familyRow(user.userId(), id, false);
		this.learners.usable(user.userId(), row.learnerId()).orElseThrow(() -> ApiException.notFound("tutoring.home_address_not_found"));
		return readAddress(row, "FAMILY", readableUntil(row), null);
	}

	/**
	 * The address, to the accepted tutor: the request is ACCEPTED, the tutor is in good standing, a linked child's link still holds, a learner under 18
	 * still meets {@link TutorSafeguardingChecks#mayTeachMinors} and the tutor's own window is open (the end of the last agreed lesson plus a short
	 * grace). With it the tutor reads the given name of the adult who asked: nowhere else.
	 */
	public AddressView addressForTutor(CurrentUser user, UUID id) {
		requireTutor(user, false, true);
		consume("tutoring-home-address-read", user.userId(), ADDRESS_READS_PER_HOUR, Duration.ofHours(1));
		Row row = tutorRow(user.userId(), id, false);
		if (!this.contacts.inGoodStanding(user.userId())) {
			throw ApiException.notFound("tutoring.home_address_not_found");
		}
		// a linked child's link that no longer holds ends the tutor's access too: the family may no longer act for the child
		LearnerView learner = this.learners.usable(row.requestedBy(), row.learnerId()).orElseThrow(() -> ApiException.notFound("tutoring.home_address_not_found"));
		if (learner.minor() && !this.safeguarding.mayTeachMinors(user.userId())) {
			throw ApiException.notFound("tutoring.home_address_not_found");
		}
		if (row.lastLessonEnd() == null || now().isAfter(tutorReadableUntil(row))) {
			throw ApiException.notFound("tutoring.home_address_not_found");
		}
		String name = Optional.ofNullable(this.users.profiles(List.of(row.requestedBy())).get(row.requestedBy())).map(UserDirectory.UserProfileView::givenName).orElse(null);
		return readAddress(row, "TUTOR", tutorReadableUntil(row), name);
	}

	/** The one place an address is opened: the window, the state and the envelope, then the audit row (ids only) in the same transaction. */
	private AddressView readAddress(Row row, String role, Instant until, String requesterName) {
		if (row.status() != HomeStatus.ACCEPTED || !row.addressGiven() || now().isAfter(until)) {
			throw ApiException.notFound("tutoring.home_address_not_found");
		}
		String envelope = this.jdbc.sql("select address_envelope from tutoring_home_requests where id = :id").param("id", row.id()).query(String.class).optional().orElse(null);
		if (envelope == null) {
			throw ApiException.notFound("tutoring.home_address_not_found");
		}
		String address = this.cipher.decrypt(envelope, HomeAddressCipher.contextOf(row.id()));
		this.audit.record(AuditEntry.of("tutoring.home_address.read", AuditOutcome.SUCCESS).target(SOURCE, row.id()).metadata("role", role));
		return new AddressView(row.id(), address, until, requesterName);
	}

	// --- the tutor loses standing ------------------------------------------------------------------

	/**
	 * Called when the tutor's standing may have changed (suspended, erased, verification changed): every live request (REQUESTED, PROPOSED or
	 * ACCEPTED) of a tutor who is no longer in good standing ends CANCELLED by the system, and so does one for a learner under 18 when the tutor no
	 * longer meets the minors requirements. The address is erased and the time released with it, and the family gets one generic notice. Idempotent:
	 * an ended request is not touched again. Answers how many requests ended.
	 */
	public int endRequestsOfTutor(UUID tutorId) {
		boolean standing = this.contacts.inGoodStanding(tutorId);
		boolean minorsOk = this.safeguarding.mayTeachMinors(tutorId);
		if (standing && minorsOk) {
			return 0;
		}
		List<Row> live = this.jdbc.sql("select " + COLUMNS + " from tutoring_home_requests where tutor_id = :t and status in ('REQUESTED', 'PROPOSED', 'ACCEPTED') order by id for update")
			.param("t", tutorId)
			.query(HomeRequestService::row)
			.list();
		int ended = 0;
		for (Row row : live) {
			boolean end = !standing || this.learners.usable(row.requestedBy(), row.learnerId()).map(LearnerView::minor).orElse(false);
			if (end) {
				close(row, HomeStatus.CANCELLED, ClosedBy.SYSTEM, ReasonCode.UNAVAILABLE);
				this.audit.record(AuditEntry.of("tutoring.home_request.cancel", AuditOutcome.SUCCESS).target(SOURCE, row.id()).metadata("by", "SYSTEM").metadata("cause", "TUTOR_STANDING"));
				notify("TUTORING_HOME_REQUEST_CANCELLED", row.requestedBy(), "/tutoring/home-requests/" + row.id(), row.id());
				ended++;
			}
		}
		return ended;
	}

	// --- notices -----------------------------------------------------------------------------------

	/** A generic notice: the type's fixed sentence and the path of the request (an id), never an address, a name, a time or the requirements. */
	private void notify(String type, UUID recipient, String path, UUID requestId) {
		this.notifications.notify(NotificationRequest.to(type, recipient).path(path).source(SOURCE, requestId).build());
	}


}
