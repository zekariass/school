package com.nemaz.school.tutoring.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.tutoring.application.BookingModels.CancelReason;
import com.nemaz.school.tutoring.application.BookingModels.LearnerRef;
import com.nemaz.school.tutoring.application.BookingModels.TutorRef;
import com.nemaz.school.tutoring.application.GroupModels.AreaView;
import com.nemaz.school.tutoring.application.GroupModels.FamilyPlaceView;
import com.nemaz.school.tutoring.application.GroupModels.PlaceCapabilities;
import com.nemaz.school.tutoring.application.GroupModels.PlaceCreateRequest;
import com.nemaz.school.tutoring.application.GroupModels.PlaceReason;
import com.nemaz.school.tutoring.application.GroupModels.PlaceRequestedView;
import com.nemaz.school.tutoring.application.GroupModels.PlaceRosterEntry;
import com.nemaz.school.tutoring.application.GroupModels.PlaceSessionView;
import com.nemaz.school.tutoring.application.GroupModels.PlaceStatus;
import com.nemaz.school.tutoring.application.GroupModels.SectionStatus;
import com.nemaz.school.tutoring.application.GroupModels.VenueRequest;
import com.nemaz.school.tutoring.application.GroupModels.VenueView;
import com.nemaz.school.tutoring.application.GroupPlaceStore.Place;
import com.nemaz.school.tutoring.application.GroupStore.GroupClass;
import com.nemaz.school.tutoring.application.GroupStore.Section;
import com.nemaz.school.tutoring.application.GroupStore.Session;
import com.nemaz.school.tutoring.application.LearnerModels.LearnerView;
import com.nemaz.school.tutors.GroupClassOffering;
import com.nemaz.school.tutors.GroupClassOffering.TutorBasics;
import com.nemaz.school.tutors.TutorContacts;
import com.nemaz.school.tutors.TutorListingStatus;
import com.nemaz.school.tutors.TutorSafeguardingChecks;

import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Places in HOME group classes (M47d, docs/Tutor_Marketplace.md 1 row 13, 4.4, 6.1; decision D66): a class taught at a physical place, with
 * <b>no money at all</b>. A family asks for a place for one of its learners, the tutor accepts or declines, and only an accepted place is
 * a seat. Rules every change keeps:
 * <ul>
 * <li><b>No money.</b> No payable, no commission, no wallet entry, no refund, no classroom: the table has no amount, currency, hold or
 * payment column ({@code GroupHomePlacesTest} walks the columns). The class's price, when the tutor gave one, is informative and paid
 * directly to the tutor.</li>
 * <li><b>Who asks</b>: a verified adult (a student's or managed account is 404 {@code tutoring.not_found} first) whose marketplace, group
 * classes <b>and</b> home tutorials are on in their country, for one of their own learners (a linked child through a live link that allows
 * booking and paying), in a weekly time of a PUBLISHED HOME class of a tutor the directory shows, before the enrolment deadline and the
 * first session, under the minors rule (a child needs a class for children and a tutor who passes the checks for minors, checked again
 * when the tutor accepts).</li>
 * <li><b>Seats are counted on accepted places under the section's row lock</b> (the module's lock order: the section, then its places): a
 * request counts nothing, accepting is refused at the maximum (409 {@code tutoring.section_full}), so two acceptances can never pass it.
 * A learner is never in two things at once ({@code tutoring_learner_blocks}, source GROUP_PLACE; 409 {@code tutoring.learner_busy}).</li>
 * <li><b>The venue</b> (where the tutor teaches) is given by the tutor, <b>sealed</b> with {@link HomeAddressCipher} (bound to its weekly
 * time) and read only on demand: by the tutor and by the adult of an accepted place, while the time lives, audited (ids and role only),
 * {@code Cache-Control: no-store}, limited and failing closed. It is never in a list, a view, a log, an event, a notification or an
 * export, and it is erased in the transaction that completes or cancels the weekly time (a job backs that up).</li>
 * <li><b>Endings</b>: a family or the tutor ends a place (CANCELLED), the tutor declines a request (DECLINED), an unanswered request ends at
 * its {@code answer_by} (EXPIRED, by the system), a cancelled time ends every place ({@link GroupLifecycle}); the other side is told once,
 * generically. Nothing is refunded because nothing was paid.</li>
 * </ul>
 */
@Service
@Transactional
public class GroupPlaces {

	static final int VENUE_MIN = 5;

	static final int VENUE_MAX = 300;

	private static final int PLACE_REQUESTS_PER_DAY = 10;

	private static final int VENUE_READS_PER_HOUR = 60;

	private static final int VENUE_WRITES_PER_HOUR = 20;

	/** How long after the last session the venue can still be read (a session that runs over, a late look at the way home). */
	static final Duration GRACE = Duration.ofHours(2);

	static final String SOURCE = "tutoring_group_place";

	private final JdbcClient jdbc;

	private final GroupStore store;

	private final GroupPlaceStore places;

	private final GroupLifecycle lifecycle;

	private final GroupAudience audience;

	private final GroupNotices notices;

	private final LessonSettings settings;

	private final LearnerService learners;

	private final TutorListingStatus listings;

	private final TutorSafeguardingChecks safeguarding;

	private final TutorContacts tutors;

	private final GroupClassOffering offering;

	private final HomeAddressCipher cipher;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final Clock clock;

	GroupPlaces(JdbcClient jdbc, GroupStore store, GroupPlaceStore places, GroupLifecycle lifecycle, GroupAudience audience, GroupNotices notices,
			LessonSettings settings, LearnerService learners, TutorListingStatus listings, TutorSafeguardingChecks safeguarding, TutorContacts tutors,
			GroupClassOffering offering, HomeAddressCipher cipher, RateLimiter limiter, AuditLog audit, Clock clock) {
		this.jdbc = jdbc;
		this.store = store;
		this.places = places;
		this.lifecycle = lifecycle;
		this.audience = audience;
		this.notices = notices;
		this.settings = settings;
		this.learners = learners;
		this.listings = listings;
		this.safeguarding = safeguarding;
		this.tutors = tutors;
		this.offering = offering;
		this.cipher = cipher;
		this.limiter = limiter;
		this.audit = audit;
		this.clock = clock;
	}

	/** Home tutorials must be on in the country too (403 {@code tutoring.home_disabled}); winding down (cancel, decline, remove, erase) needs no switch. */
	private void requireHome(String country) {
		if (!this.settings.homeEnabled(country)) {
			throw ApiException.forbidden("tutoring.home_disabled");
		}
	}

	private void consume(String bucket, UUID user, int limit, Duration window) {
		this.limiter.consume(bucket, user.toString(), limit, window, GroupAudience.RATE_CODE, RateLimiter.FailureMode.CLOSED);
	}

	// --- the family: asking ----------------------------------------------------------------------------

	public PlaceRequestedView request(CurrentUser user, PlaceCreateRequest r) {
		String country = this.audience.requireFamily(user);
		requireHome(country);
		this.audience.limitWrites(user);
		UUID owner = user.userId();
		LearnerView learner = this.learners.usable(owner, r.learnerId()).orElseThrow(() -> ApiException.notFound("tutoring.learner_not_found"));
		Section listed = this.store.findSection(r.sectionId(), false)
			.filter((x) -> x.home() && x.status() != SectionStatus.DRAFT)
			.orElseThrow(() -> ApiException.notFound("tutoring.group_section_not_found"));
		GroupClass c = this.store.findClass(listed.classId(), false)
			.filter((x) -> x.home() && x.status() == GroupModels.ClassStatus.PUBLISHED && x.countryCode().equals(country)
					&& this.listings.isContactable(x.tutorId()))
			.orElseThrow(() -> ApiException.notFound("tutoring.group_section_not_found"));
		if (owner.equals(c.tutorId())) {
			throw ApiException.unprocessable("tutoring.learner_not_eligible");
		}
		// the minors rule, the time's own age groups (D64); a "no" is the same answer for every reason
		if (learner.minor() ? !(listed.openToChildren() && this.safeguarding.mayTeachMinors(c.tutorId())) : !listed.openToAdults()) {
			throw ApiException.unprocessable("tutoring.learner_not_eligible");
		}
		consume("tutoring-group-place-day", owner, PLACE_REQUESTS_PER_DAY, Duration.ofDays(1));
		Instant now = this.clock.instant();
		Section s = this.store.findSection(listed.id(), true).orElseThrow();
		List<Session> sessions = this.store.sessions(s.id());
		if (!s.status().beforeStart() || !now.isBefore(s.enrolmentDeadline()) || sessions.isEmpty() || !sessions.get(0).startsAt().isAfter(now)) {
			throw ApiException.conflict("tutoring.enrolment_closed");
		}
		if (this.store.seatsTaken(s.id(), now) >= s.maxLearners()) {
			throw ApiException.conflict("tutoring.section_full");
		}
		if (this.places.learnerBusy(learner.id(), sessions)) {
			throw ApiException.conflict("tutoring.learner_busy");
		}
		Instant answerBy = now.plus(Duration.ofHours(this.settings.homeRequestExpiryHours()));
		if (answerBy.isAfter(s.enrolmentDeadline())) {
			answerBy = s.enrolmentDeadline();
		}
		UUID id = Ids.newId();
		try {
			this.jdbc.sql("""
					insert into tutoring_group_places (id, section_id, learner_id, requested_by, tutor_id, country_code, status, answer_by, created_at, updated_at)
					values (:id, :s, :l, :by, :t, :country, 'REQUESTED', :answerBy, :now, :now)""")
				.param("id", id)
				.param("s", s.id())
				.param("l", learner.id())
				.param("by", owner)
				.param("t", s.tutorId())
				.param("country", country)
				.param("answerBy", BookingStore.ts(answerBy))
				.param("now", BookingStore.ts(now))
				.update();
		}
		catch (DuplicateKeyException ex) {
			throw ApiException.conflict("tutoring.already_enrolled");
		}
		this.audit.record(AuditEntry.of("tutoring.group_place.request", AuditOutcome.SUCCESS).target(SOURCE, id)
			.metadata("section", s.id().toString())
			.metadata("tutor", s.tutorId().toString())
			.metadata("learnerKind", learner.kind().name()));
		this.notices.placeRequested(this.places.find(id, false).orElseThrow());
		return new PlaceRequestedView(id, PlaceStatus.REQUESTED, learner.id(), s.id(), s.classId(), answerBy);
	}

	// --- the family: reading and ending ---------------------------------------------------------------------

	@Transactional(readOnly = true)
	public CursorPage<FamilyPlaceView> list(CurrentUser user, boolean upcoming, String cursor, Integer limit) {
		this.audience.requireNotChild(user);
		this.audience.limitReads(user);
		int n = Cursors.clampLimit(limit);
		Map<String, Object> params = new LinkedHashMap<>();
		params.put("u", user.userId());
		params.put("n", n + 1);
		String live = "p.status in ('REQUESTED', 'ACCEPTED')";
		StringBuilder where = new StringBuilder("where p.requested_by = :u and " + (upcoming ? live : "not (" + live + ")"));
		if (cursor != null && !cursor.isBlank()) {
			List<String> parts = Cursors.decode(cursor, 2);
			try {
				params.put("cAt", BookingStore.ts(Instant.parse(parts.get(0))));
				params.put("cId", UUID.fromString(parts.get(1)));
			}
			catch (RuntimeException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
			where.append(" and (p.created_at, p.id) < (:cAt, :cId)");
		}
		where.append(" order by p.created_at desc, p.id desc limit :n");
		List<Place> rows = this.places.list(where.toString(), params);
		Instant now = this.clock.instant();
		List<FamilyPlaceView> views = rows.stream().map((p) -> familyView(p, now)).toList();
		return CursorPage.fromOverfetch(views, n, (v) -> {
			Place p = rows.stream().filter((x) -> x.id().equals(v.id())).findFirst().orElseThrow();
			return Cursors.encode(p.createdAt().toString(), p.id().toString());
		});
	}

	@Transactional(readOnly = true)
	public FamilyPlaceView get(CurrentUser user, UUID placeId) {
		this.audience.requireNotChild(user);
		this.audience.limitReads(user);
		return familyView(own(user, placeId), this.clock.instant());
	}

	private Place own(CurrentUser user, UUID placeId) {
		return this.places.find(placeId, false).filter((p) -> user.userId().equals(p.requestedBy())).orElseThrow(() -> ApiException.notFound("tutoring.group_place_not_found"));
	}

	/** The adult withdraws a request or ends an accepted place (no penalty: nothing was paid); the tutor is told once. */
	public FamilyPlaceView cancel(CurrentUser user, UUID placeId, PlaceReason reason) {
		this.audience.requireNotChild(user);
		if (!reason.family()) {
			throw ApiException.badRequest("tutoring.group_place_reason_invalid");
		}
		this.audience.limitWrites(user);
		Place peek = own(user, placeId);
		Section s = this.store.findSection(peek.sectionId(), true).orElseThrow();
		Place p = this.places.find(placeId, true).orElseThrow();
		if (!p.live()) {
			throw ApiException.conflict("tutoring.invalid_state");
		}
		Instant now = this.clock.instant();
		this.lifecycle.endPlace(s, p, "FAMILY", user.userId(), reason.name(), now, true);
		return familyView(this.places.find(placeId, false).orElseThrow(), now);
	}

	// --- the tutor: answering ---------------------------------------------------------------------------------

	private Place ownedByTutor(CurrentUser user, UUID placeId) {
		return this.places.find(placeId, false).filter((p) -> user.userId().equals(p.tutorId())).orElseThrow(() -> ApiException.notFound("tutoring.group_place_not_found"));
	}

	/** The tutor accepts a request: a seat, counted under the section's lock, the learner's times taken; the family is told. */
	public PlaceRosterEntry accept(CurrentUser user, UUID placeId) {
		TutorBasics tutor = this.audience.requireTutor(user, true);
		requireHome(tutor.countryCode());
		this.audience.limitWrites(user);
		Place peek = ownedByTutor(user, placeId);
		Section s = this.store.findSection(peek.sectionId(), true).orElseThrow();
		Place p = this.places.find(placeId, true).orElseThrow();
		if (p.status() != PlaceStatus.REQUESTED) {
			throw ApiException.conflict("tutoring.invalid_state");
		}
		Instant now = this.clock.instant();
		if (!now.isBefore(p.answerBy())) {
			throw ApiException.conflict("tutoring.group_place_expired");
		}
		if (!this.tutors.inGoodStanding(tutor.tutorId())) {
			throw ApiException.conflict("tutoring.service_not_bookable");
		}
		LearnerView learner = this.learners.usable(p.requestedBy(), p.learnerId()).orElseThrow(() -> ApiException.conflict("tutoring.learner_unavailable"));
		if (learner.minor() ? !(s.openToChildren() && this.safeguarding.mayTeachMinors(tutor.tutorId())) : !s.openToAdults()) {
			throw ApiException.conflict("tutoring.learner_unavailable");
		}
		List<Session> sessions = this.store.sessions(s.id());
		if (!s.status().beforeStart() || !now.isBefore(s.enrolmentDeadline()) || sessions.isEmpty() || !sessions.get(0).startsAt().isAfter(now)) {
			throw ApiException.conflict("tutoring.enrolment_closed");
		}
		if (this.store.seatsTaken(s.id(), now) >= s.maxLearners()) {
			throw ApiException.conflict("tutoring.section_full");
		}
		try {
			this.store.insertPlaceBlocks(p.id(), p.learnerId(), sessions);
		}
		catch (DataAccessException ex) {
			if (GroupStore.exclusionViolated(ex) != null || BookingStore.deadlock(ex)) {
				throw ApiException.conflict("tutoring.learner_busy");
			}
			throw ex;
		}
		this.places.move(p, PlaceStatus.ACCEPTED, now, "accepted_at = :at", "at", now);
		this.audit.record(AuditEntry.of("tutoring.group_place.accept", AuditOutcome.SUCCESS).target(SOURCE, p.id()).metadata("section", s.id().toString()));
		Place accepted = this.places.find(p.id(), false).orElseThrow();
		this.notices.placeAccepted(accepted);
		this.lifecycle.recount(this.store.findSection(s.id(), false).orElseThrow(), now);
		return rosterEntry(accepted);
	}

	/** The tutor declines a request with a tutor's reason code (a seat taken is ended with {@link #remove}). */
	public PlaceRosterEntry decline(CurrentUser user, UUID placeId, PlaceReason reason) {
		this.audience.requireTutor(user, false);
		if (!reason.tutor()) {
			throw ApiException.badRequest("tutoring.group_place_reason_invalid");
		}
		this.audience.limitWrites(user);
		Place peek = ownedByTutor(user, placeId);
		Section s = this.store.findSection(peek.sectionId(), true).orElseThrow();
		Place p = this.places.find(placeId, true).orElseThrow();
		if (p.status() != PlaceStatus.REQUESTED) {
			throw ApiException.conflict("tutoring.invalid_state");
		}
		Instant now = this.clock.instant();
		this.places.close(p, PlaceStatus.DECLINED, "TUTOR", reason.name(), now);
		this.audit.record(AuditEntry.of("tutoring.group_place.decline", AuditOutcome.SUCCESS).target(SOURCE, p.id())
			.metadata("section", s.id().toString())
			.metadata("reason", reason.name()));
		Place declined = this.places.find(p.id(), false).orElseThrow();
		this.notices.placeDeclined(declined);
		return rosterEntry(declined);
	}

	/** The tutor ends an accepted place (a tutor's reason code); the family is told once. */
	public PlaceRosterEntry remove(CurrentUser user, UUID placeId, PlaceReason reason) {
		this.audience.requireTutor(user, false);
		if (!reason.tutor()) {
			throw ApiException.badRequest("tutoring.group_place_reason_invalid");
		}
		this.audience.limitWrites(user);
		Place peek = ownedByTutor(user, placeId);
		Section s = this.store.findSection(peek.sectionId(), true).orElseThrow();
		Place p = this.places.find(placeId, true).orElseThrow();
		if (p.status() != PlaceStatus.ACCEPTED) {
			throw ApiException.conflict("tutoring.invalid_state");
		}
		this.lifecycle.endPlace(s, p, "TUTOR", user.userId(), reason.name(), this.clock.instant(), true);
		return rosterEntry(this.places.find(placeId, false).orElseThrow());
	}

	// --- the venue --------------------------------------------------------------------------------------------

	/** The tutor gives (or corrects) the venue of one of their HOME weekly times. Sealed before it is stored; the plain text lives in memory only. */
	public void putVenue(CurrentUser user, UUID sectionId, VenueRequest request) {
		TutorBasics tutor = this.audience.requireTutor(user, true);
		requireHome(tutor.countryCode());
		consume("tutoring-group-venue-write", user.userId(), VENUE_WRITES_PER_HOUR, Duration.ofHours(1));
		Section s = this.store.findSection(sectionId, true)
			.filter((x) -> user.userId().equals(x.tutorId()) && x.home())
			.orElseThrow(() -> ApiException.notFound("tutoring.group_section_not_found"));
		if (s.status() == SectionStatus.COMPLETED || s.status() == SectionStatus.CANCELLED) {
			throw ApiException.conflict("tutoring.invalid_state");
		}
		String venue = PlainText.clean(request.venue());
		int length = PlainText.length(venue);
		if (length < VENUE_MIN || length > VENUE_MAX) {
			throw ApiException.badRequest("tutoring.group_venue_invalid");
		}
		String envelope = this.cipher.encrypt(venue, HomeAddressCipher.venueContextOf(s.id()));
		Instant now = this.clock.instant();
		this.jdbc.sql("update tutoring_group_sections set venue_envelope = :e, venue_set_at = :now, updated_at = :now, version = version + 1 where id = :id")
			.param("e", envelope)
			.param("now", BookingStore.ts(now))
			.param("id", s.id())
			.update();
		this.audit.record(AuditEntry.of("tutoring.group_venue.set", AuditOutcome.SUCCESS).target("tutoring_group_section", s.id())
			.metadata("keyId", HomeAddressCipher.keyIdOf(envelope))
			.metadata("changed", s.venueGiven()));
		if (s.venueGiven() && s.status().live()) {
			for (Place p : this.places.of(s.id(), PlaceStatus.ACCEPTED)) {
				this.notices.venueChanged(p, now);
			}
		}
	}

	/** The venue to its tutor, on demand: their own HOME time, the tutor in good standing (and, for a time for children, passing the checks for minors). */
	public VenueView venueForTutor(CurrentUser user, UUID sectionId) {
		TutorBasics tutor = this.audience.requireTutor(user, false);
		consume("tutoring-group-venue-read", user.userId(), VENUE_READS_PER_HOUR, Duration.ofHours(1));
		Section s = this.store.findSection(sectionId, false)
			.filter((x) -> user.userId().equals(x.tutorId()) && x.home() && x.venueGiven())
			.orElseThrow(() -> ApiException.notFound("tutoring.group_venue_not_found"));
		Instant until = readableUntil(s);
		if (!this.tutors.inGoodStanding(tutor.tutorId()) || (s.openToChildren() && !this.safeguarding.mayTeachMinors(tutor.tutorId()))
				|| (until != null && this.clock.instant().isAfter(until))) {
			throw ApiException.notFound("tutoring.group_venue_not_found");
		}
		return openVenue(s, "TUTOR", until);
	}

	/** The venue to the adult of an accepted place, on demand: while the weekly time lives and the learner may still be acted for. */
	public VenueView venueForFamily(CurrentUser user, UUID placeId) {
		this.audience.requireNotChild(user);
		consume("tutoring-group-venue-read", user.userId(), VENUE_READS_PER_HOUR, Duration.ofHours(1));
		Place p = this.places.find(placeId, false)
			.filter((x) -> user.userId().equals(x.requestedBy()) && x.status() == PlaceStatus.ACCEPTED)
			.orElseThrow(() -> ApiException.notFound("tutoring.group_venue_not_found"));
		Section s = this.store.findSection(p.sectionId(), false).filter((x) -> x.home() && x.venueGiven() && x.status().live())
			.orElseThrow(() -> ApiException.notFound("tutoring.group_venue_not_found"));
		LearnerView learner = this.learners.usable(user.userId(), p.learnerId()).orElseThrow(() -> ApiException.notFound("tutoring.group_venue_not_found"));
		// the tutor must still be one who may teach this time (standing, and for a child or a time for children the checks for minors): else nobody is shown where to go
		if (!this.tutors.inGoodStanding(s.tutorId()) || ((learner.minor() || s.openToChildren()) && !this.safeguarding.mayTeachMinors(s.tutorId()))) {
			throw ApiException.notFound("tutoring.group_venue_not_found");
		}
		Instant until = readableUntil(s);
		if (until != null && this.clock.instant().isAfter(until)) {
			throw ApiException.notFound("tutoring.group_venue_not_found");
		}
		return openVenue(s, "FAMILY", until);
	}

	/** The one place a venue is opened: the envelope, then the audit row (ids and the role only) in the same transaction. */
	private VenueView openVenue(Section s, String role, Instant until) {
		String envelope = this.jdbc.sql("select venue_envelope from tutoring_group_sections where id = :id").param("id", s.id()).query(String.class).optional().orElse(null);
		if (envelope == null) {
			throw ApiException.notFound("tutoring.group_venue_not_found");
		}
		String venue = this.cipher.decrypt(envelope, HomeAddressCipher.venueContextOf(s.id()));
		this.audit.record(AuditEntry.of("tutoring.group_venue.read", AuditOutcome.SUCCESS).target("tutoring_group_section", s.id()).metadata("role", role));
		return new VenueView(s.id(), venue, until);
	}

	/** The last session's end plus the grace: after it nobody reads the venue (the weekly time ends and erases it at about the same time). */
	private Instant readableUntil(Section s) {
		return this.store.sessions(s.id()).stream().map(Session::endsAt).max(Instant::compareTo).map((end) -> end.plus(GRACE)).orElse(null);
	}

	// --- views -------------------------------------------------------------------------------------------------

	/** The requests and places of a HOME weekly time as its tutor sees them: first name, age band and grade only; ended ones are not shown. */
	List<PlaceRosterEntry> roster(Section s) {
		List<PlaceRosterEntry> roster = new ArrayList<>();
		for (Place p : this.places.of(s.id(), PlaceStatus.REQUESTED, PlaceStatus.ACCEPTED, PlaceStatus.COMPLETED)) {
			roster.add(rosterEntry(p));
		}
		return roster;
	}

	private PlaceRosterEntry rosterEntry(Place p) {
		LearnerView learner = (p.requestedBy() == null) ? null : this.learners.usable(p.requestedBy(), p.learnerId()).orElse(null);
		return new PlaceRosterEntry(p.id(), (learner == null) ? null : learner.firstName(),
				(learner == null) ? null : BookingModels.AgeBand.of(learner.ageYears(), learner.minor()), (learner == null) ? null : learner.grade(),
				(learner == null) ? null : learner.gradeLabel(), p.status(), (p.status() == PlaceStatus.REQUESTED) ? p.answerBy() : null, p.createdAt());
	}

	FamilyPlaceView familyView(Place p, Instant now) {
		Section s = this.store.findSection(p.sectionId(), false).orElseThrow();
		GroupClass c = this.store.findClass(s.classId(), false).orElseThrow();
		List<PlaceSessionView> sessions = this.store.sessions(s.id()).stream().map((x) -> new PlaceSessionView(x.id(), x.seq(), x.startsAt(), x.endsAt(), x.status())).toList();
		LearnerView learner = (p.requestedBy() == null) ? null : this.learners.usable(p.requestedBy(), p.learnerId()).orElse(null);
		AreaView area = area(c);
		boolean sectionLive = s.status().live();
		boolean canCancel = p.live() && sectionLive;
		boolean canRead = p.status() == PlaceStatus.ACCEPTED && sectionLive && s.venueGiven() && learner != null;
		return new FamilyPlaceView(p.id(), p.status(), new LearnerRef(p.learnerId(), (learner == null) ? null : learner.firstName()),
				new TutorRef(p.tutorId(), this.tutors.displayName(p.tutorId())), c.id(), (c.erasedAt() == null) ? c.title() : null, s.id(), s.status(),
				s.dayOfWeek(), s.startTime(), s.timeZone(), s.sessionCount(), area, s.priceMinor(), s.currencyCode(), sessions,
				(p.status() == PlaceStatus.REQUESTED) ? p.answerBy() : null,
				(p.closedAt() == null) ? null : new GroupModels.PlaceClosure(p.closedByRole(), p.reasonCode(), p.closedAt()),
				new PlaceCapabilities(canCancel, canRead), s.ageGroups(), p.createdAt());
	}

	/** The area of a HOME class with its names (never anything finer). */
	AreaView area(GroupClass c) {
		if (c.areaId() == null) {
			return null;
		}
		GroupClassOffering.AreaName name = this.offering.areas(List.of(c.areaId())).get(c.areaId());
		return new AreaView(c.areaId(), (name == null) ? Map.of() : name.name());
	}

	// --- the platform's own endings (jobs, listeners, erasure) ---------------------------------------------------------

	/**
	 * Requests that were not answered by their {@code answer_by} end (CANCELLED, reason EXPIRED, by the system) and both sides are told once.
	 * Each in its own check under the section's lock, so a job that runs twice (or races an answer) changes nothing twice. Answers how many.
	 */
	public int expireDue(Instant now, int limit) {
		List<Place> due = this.places.list("where p.status = 'REQUESTED' and p.answer_by <= :now order by p.answer_by, p.id limit :n",
				Map.of("now", BookingStore.ts(now), "n", limit));
		int ended = 0;
		for (Place listed : due) {
			Section s = this.store.findSection(listed.sectionId(), true).orElse(null);
			Place p = this.places.find(listed.id(), true).orElse(null);
			if (s != null && p != null && p.status() == PlaceStatus.REQUESTED && !now.isBefore(p.answerBy())) {
				this.lifecycle.endPlace(s, p, "SYSTEM", null, "EXPIRED", now, true);
				ended++;
			}
		}
		return ended;
	}

	/**
	 * The places of some learners (their link ended or narrowed, or they are erased) end: sections locked before places. Answers the ids of the
	 * places ended (no money exists, so there is nothing to refund).
	 */
	List<UUID> endForLearners(java.util.Collection<UUID> learnerIds, CancelReason reason, boolean notify) {
		if (learnerIds.isEmpty()) {
			return List.of();
		}
		return endAll(this.places.list("where p.learner_id = any(:l) and p.status in ('REQUESTED', 'ACCEPTED') order by p.section_id, p.id",
				Map.of("l", learnerIds.toArray(UUID[]::new))), reason, notify);
	}

	/** The places an adult asked for (the adult is erased): ended without a notice. */
	List<UUID> endForAdult(UUID userId, CancelReason reason, boolean notify) {
		return endAll(this.places.list("where p.requested_by = :u and p.status in ('REQUESTED', 'ACCEPTED') order by p.section_id, p.id", Map.of("u", userId)), reason,
				notify);
	}

	private List<UUID> endAll(List<Place> listed, CancelReason reason, boolean notify) {
		List<UUID> ended = new ArrayList<>();
		for (Place l : listed) {
			Section s = this.store.findSection(l.sectionId(), true).orElse(null);
			Place p = this.places.find(l.id(), true).orElse(null);
			if (s != null && p != null && p.live()) {
				this.lifecycle.endPlace(s, p, "PLATFORM", null, reason.name(), this.clock.instant(), notify);
				ended.add(p.id());
			}
		}
		return ended;
	}

	/**
	 * The retention backstop of the venue (hourly job): a venue still sealed on a HOME time whose last session ended more than its reading window
	 * (two hours) and a day ago (a time nobody ended), or on a draft whose first session is long past and can never be published. Answers how many.
	 */
	public int eraseStaleVenues(Instant now) {
		// the venue's own reading window ends at the last session plus GRACE; the backstop waits one more day
		Instant before = now.minus(GRACE).minus(Duration.ofDays(1));
		return this.jdbc.sql("""
				update tutoring_group_sections s set venue_envelope = null, venue_set_at = null, updated_at = :now, version = version + 1
				 where s.venue_envelope is not null and s.delivery_mode = 'HOME'
				   and ((s.status = 'DRAFT' and s.first_session_on < cast(:day as date))
				     or (s.status <> 'DRAFT' and not exists (select 1 from tutoring_group_sessions x where x.section_id = s.id and x.ends_at > :before)))""")
			.param("now", BookingStore.ts(now))
			.param("day", java.sql.Date.valueOf(java.time.LocalDate.ofInstant(now.minus(Duration.ofDays(1)), java.time.ZoneOffset.UTC)))
			.param("before", BookingStore.ts(before))
			.update();
	}

}
