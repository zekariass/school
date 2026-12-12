package com.nemaz.school.tutoring.application;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.classroom.Classroom;
import com.nemaz.school.classroom.SeatAttendance;
import com.nemaz.school.classroom.SeatRole;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.media.MediaContext;
import com.nemaz.school.media.MediaPurpose;
import com.nemaz.school.media.MediaService;
import com.nemaz.school.tutoring.application.BookingModels.CancelReason;
import com.nemaz.school.tutoring.application.GroupModels.AgeGroup;
import com.nemaz.school.tutoring.application.GroupModels.ClassCreateRequest;
import com.nemaz.school.tutoring.application.GroupModels.ClassStatus;
import com.nemaz.school.tutoring.application.GroupModels.ClassUpdateRequest;
import com.nemaz.school.tutoring.application.GroupModels.PriceFloorView;
import com.nemaz.school.tutoring.application.GroupModels.TeachingCapabilities;
import com.nemaz.school.tutoring.application.GroupModels.EnrolmentStatus;
import com.nemaz.school.tutoring.application.GroupModels.RosterEntry;
import com.nemaz.school.tutoring.application.GroupModels.SectionCreateRequest;
import com.nemaz.school.tutoring.application.GroupModels.SectionStatus;
import com.nemaz.school.tutoring.application.GroupModels.SectionUpdateRequest;
import com.nemaz.school.tutoring.application.GroupModels.SessionStatus;
import com.nemaz.school.tutoring.application.GroupModels.TutorClassView;
import com.nemaz.school.tutoring.application.GroupModels.TutorSectionSummary;
import com.nemaz.school.tutoring.application.GroupModels.TutorSectionView;
import com.nemaz.school.tutoring.application.GroupModels.TutorSessionView;
import com.nemaz.school.tutoring.application.GroupStore.Enrolment;
import com.nemaz.school.tutoring.application.GroupStore.GroupClass;
import com.nemaz.school.tutoring.application.GroupStore.Section;
import com.nemaz.school.tutoring.application.GroupStore.Session;
import com.nemaz.school.tutors.GroupClassOffering;
import com.nemaz.school.tutors.GroupClassOffering.TutorBasics;
import com.nemaz.school.tutors.TutorContacts;
import com.nemaz.school.tutors.TutorSafeguardingChecks;

import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A tutor's group classes and their weekly times (M47, docs/Tutor_Marketplace.md 4.4, 5, 6.2; D61). Rules every change keeps:
 * <ul>
 * <li><b>Everything is the caller's own</b>: another tutor's class or time is 404 {@code tutoring.group_class_not_found} /
 * {@code tutoring.group_section_not_found}; an account without a tutor profile 404 {@code tutor.profile_not_found}. Writing needs group
 * classes on in the tutor's country.</li>
 * <li><b>Reviewed words (D67).</b> The title, the description and the image are read by families: submitting a class, or changing them
 * while it waits or is published, makes it PENDING_REVIEW (out of the search and the profile) and raises its {@code content_rev}; only a
 * reviewer's approval of <b>that class</b> publishes it ({@link GroupClassReview}). The tutor's listing is never touched: it stays LISTED.
 * Text is plain text; audit rows carry ids and field names, never the words.</li>
 * <li><b>Numbers</b>: the subject is one of the tutor's, the session length one of {@code tutoring.durations}, at least one learner and at
 * most {@code tutoring.group_max_learners}, the price per learner and session at least the floor computed with the least number of
 * learners as the paying learners.</li>
 * <li><b>A weekly time</b> is a DRAFT until published; publishing it (the class must be PUBLISHED) copies the class's price, length and
 * seats, writes its sessions (daylight saving applied in its zone) and takes the tutor's time for each through the
 * {@code tutor_time_blocks} exclusion constraint (409 {@code tutoring.slot_taken} when it overlaps a lesson or another time). Afterwards
 * only the enrolment deadline may move, once, later, before it passed and never after the first session.</li>
 * <li><b>Cancelling</b> a published time refunds every family for the sessions that have not started, counted on the tutor
 * ({@link GroupLifecycle#cancelSection}).</li>
 * <li><b>The roster</b> shows each learner as first name, age band and grade with the enrolment's status and the sessions the seat
 * attended: never the booking adult, another family's money or any contact.</li>
 * </ul>
 */
@Service
@Transactional
public class GroupClassService {

	private static final int TITLE_MIN = 3;

	private static final int TITLE_MAX = 80;

	private static final int DESCRIPTION_MAX = 2000;

	private final JdbcClient jdbc;

	private final GroupStore store;

	private final GroupLifecycle lifecycle;

	private final GroupAudience audience;

	private final GroupClassOffering offering;

	private final TutorContacts tutors;

	private final LessonSettings settings;

	private final LearnerService learners;

	private final MediaService media;

	private final Classroom classroom;

	private final TutorSafeguardingChecks safeguarding;

	private final GroupPlaces places;

	private final AuditLog audit;

	private final Clock clock;

	GroupClassService(JdbcClient jdbc, GroupStore store, GroupLifecycle lifecycle, GroupAudience audience, GroupClassOffering offering, TutorContacts tutors,
			LessonSettings settings, LearnerService learners, MediaService media, Classroom classroom, TutorSafeguardingChecks safeguarding, GroupPlaces places,
			AuditLog audit, Clock clock) {
		this.places = places;
		this.jdbc = jdbc;
		this.store = store;
		this.lifecycle = lifecycle;
		this.audience = audience;
		this.offering = offering;
		this.tutors = tutors;
		this.settings = settings;
		this.learners = learners;
		this.media = media;
		this.classroom = classroom;
		this.safeguarding = safeguarding;
		this.audit = audit;
		this.clock = clock;
	}

	// --- validation --------------------------------------------------------------------------------

	private static String title(String raw) {
		String t = PlainText.clean(raw);
		int n = PlainText.length(t);
		if (n < TITLE_MIN || n > TITLE_MAX) {
			throw ApiException.badRequest("tutoring.group_class_invalid");
		}
		return t;
	}

	private static String description(String raw) {
		String d = PlainText.clean(raw);
		int n = PlainText.length(d);
		if (d.isBlank() || n > DESCRIPTION_MAX) {
			throw ApiException.badRequest("tutoring.group_class_invalid");
		}
		return d;
	}

	/** The age groups as a text-array literal (closed enum names only), or null when none were given. */
	private static String ageArray(List<AgeGroup> groups) {
		if (groups == null || groups.isEmpty()) {
			return null;
		}
		return "{" + String.join(",", new LinkedHashSet<>(groups).stream().map(Enum::name).toList()) + "}";
	}

	/**
	 * D64: a class is either for adults (exactly ADULT) or for children (children's groups only): required, never mixed (400
	 * {@code tutoring.group_age_groups_invalid}). The database's CHECK is the same rule.
	 */
	static List<AgeGroup> checkAges(List<AgeGroup> groups) {
		if (groups == null || groups.isEmpty() || groups.contains(null)) {
			throw ApiException.badRequest("tutoring.group_age_groups_invalid");
		}
		List<AgeGroup> distinct = List.copyOf(new LinkedHashSet<>(groups));
		if (distinct.contains(AgeGroup.ADULT) && distinct.size() > 1) {
			throw ApiException.badRequest("tutoring.group_age_groups_invalid");
		}
		return distinct;
	}

	/** A HOME class (M47d) needs home tutorials on in the tutor's country, besides group classes (403 {@code tutoring.home_disabled}). */
	private void requireHome(TutorBasics tutor) {
		if (!this.settings.homeEnabled(tutor.countryCode())) {
			throw ApiException.forbidden("tutoring.home_disabled");
		}
	}

	/** The area of a HOME class: one an ACTIVE home service of the tutor covers (400 {@code tutoring.group_area_invalid}). */
	private void checkArea(TutorBasics tutor, UUID areaId) {
		if (areaId == null || !this.offering.servesHomeArea(tutor.tutorId(), areaId)) {
			throw ApiException.badRequest("tutoring.group_area_invalid");
		}
	}

	/** The numbers of a HOME class: the subject, the length and the seats; the informative price needs no floor (nothing is paid through the platform). */
	private void checkHomeNumbers(TutorBasics tutor, UUID subjectId, int minutes, int min, int max, Long price) {
		if (!this.offering.ownSubject(tutor.tutorId(), subjectId)) {
			throw ApiException.badRequest("tutoring.group_class_invalid");
		}
		if (!this.offering.durations(tutor.countryCode()).contains(minutes)) {
			throw ApiException.badRequest("tutoring.duration_invalid");
		}
		if (min < 1 || max < min || max > this.settings.groupMaxLearners()) {
			throw ApiException.badRequest("tutoring.group_seats_invalid");
		}
		if (price != null && price <= 0) {
			throw ApiException.badRequest("tutoring.group_class_invalid");
		}
	}

	/** The numbers of a class: the subject, the length, the seats and the price floor. */
	private void checkNumbers(TutorBasics tutor, UUID subjectId, String media, int minutes, int min, int max, long price) {
		if (!this.offering.ownSubject(tutor.tutorId(), subjectId)) {
			throw ApiException.badRequest("tutoring.group_class_invalid");
		}
		if (!this.offering.durations(tutor.countryCode()).contains(minutes)) {
			throw ApiException.badRequest("tutoring.duration_invalid");
		}
		if (min < 1 || max < min || max > this.settings.groupMaxLearners()) {
			throw ApiException.badRequest("tutoring.group_seats_invalid");
		}
		if (price <= 0) {
			throw ApiException.badRequest("tutoring.group_class_invalid");
		}
		this.offering.checkFloor(tutor.countryCode(), media, minutes, min, price);
	}

	private UUID image(CurrentUser user, UUID mediaId) {
		if (mediaId == null) {
			return null;
		}
		return this.media.requireAttachable(mediaId, MediaPurpose.GROUP_CLASS, MediaContext.user(user.userId()), user).id();
	}

	private GroupClass ownClass(CurrentUser user, UUID classId, boolean lock) {
		return this.store.findClass(classId, lock)
			.filter((c) -> user.userId().equals(c.tutorId()) && c.erasedAt() == null)
			.orElseThrow(() -> ApiException.notFound("tutoring.group_class_not_found"));
	}

	private Section ownSection(CurrentUser user, UUID sectionId, boolean lock) {
		return this.store.findSection(sectionId, lock)
			.filter((s) -> user.userId().equals(s.tutorId()))
			.orElseThrow(() -> ApiException.notFound("tutoring.group_section_not_found"));
	}

	// --- classes -----------------------------------------------------------------------------------

	public TutorClassView create(CurrentUser user, ClassCreateRequest r) {
		TutorBasics tutor = this.audience.requireTutor(user, true);
		this.audience.limitWrites(user);
		boolean home = r.deliveryMode() == GroupModels.DeliveryMode.HOME;
		String title = title(r.title());
		String description = description(r.description());
		if (home) {
			// M47d: a class at a place, with no money through the platform: an area and no media format; the price is optional and informative
			requireHome(tutor);
			if (r.mediaFormat() != null || r.areaId() == null) {
				throw ApiException.badRequest("tutoring.group_class_invalid");
			}
			checkArea(tutor, r.areaId());
			checkHomeNumbers(tutor, r.subjectId(), r.sessionMinutes(), r.minLearners(), r.maxLearners(), r.pricePerSessionMinor());
		}
		else {
			if (r.mediaFormat() == null || r.pricePerSessionMinor() == null || r.areaId() != null) {
				throw ApiException.badRequest("tutoring.group_class_invalid");
			}
			checkNumbers(tutor, r.subjectId(), r.mediaFormat().name(), r.sessionMinutes(), r.minLearners(), r.maxLearners(), r.pricePerSessionMinor());
		}
		UUID image = image(user, r.imageMediaId());
		UUID id = Ids.newId();
		Instant now = this.clock.instant();
		this.jdbc.sql("""
				insert into tutoring_group_classes (id, tutor_id, title, description, tutor_subject_id, age_groups, media_format, price_per_session_minor,
				                                    currency_code, country_code, session_minutes, min_learners, max_learners, image_media_id, delivery_mode,
				                                    area_id, created_at, updated_at)
				values (:id, :t, :title, :d, :s, cast(:ages as text[]), :m, :p, :c, :country, :min, :lo, :hi, :img, :mode, :area, :now, :now)""")
			.param("id", id)
			.param("t", tutor.tutorId())
			.param("title", title)
			.param("d", description)
			.param("s", r.subjectId())
			.param("ages", ageArray(checkAges(r.ageGroups())))
			.param("m", home ? null : r.mediaFormat().name())
			.param("p", r.pricePerSessionMinor())
			.param("mode", home ? "HOME" : "ONLINE")
			.param("area", home ? r.areaId() : null)
			.param("c", tutor.currencyCode())
			.param("country", tutor.countryCode())
			.param("min", r.sessionMinutes())
			.param("lo", r.minLearners())
			.param("hi", r.maxLearners())
			.param("img", image)
			.param("now", BookingStore.ts(now))
			.update();
		this.audit.record(AuditEntry.of("tutoring.group_class.create", AuditOutcome.SUCCESS).target("tutoring_group_class", id)
			.metadata("withImage", image != null)
			.metadata("delivery", home ? "HOME" : "ONLINE"));
		return view(this.store.findClass(id, false).orElseThrow());
	}

	public TutorClassView update(CurrentUser user, UUID classId, ClassUpdateRequest r) {
		TutorBasics tutor = this.audience.requireTutor(user, true);
		this.audience.limitWrites(user);
		GroupClass c = ownClass(user, classId, true);
		if (c.status() == ClassStatus.ARCHIVED) {
			throw ApiException.conflict("tutoring.invalid_state");
		}
		List<String> fields = new ArrayList<>();
		String title = (r.title() == null) ? c.title() : title(r.title());
		String description = (r.description() == null) ? c.description() : description(r.description());
		UUID image = Boolean.TRUE.equals(r.removeImage()) ? null : (r.imageMediaId() == null) ? c.imageMediaId() : image(user, r.imageMediaId());
		boolean reviewed = !Objects.equals(title, c.title()) || !Objects.equals(description, c.description()) || !Objects.equals(image, c.imageMediaId());
		if (!Objects.equals(title, c.title())) {
			fields.add("title");
		}
		if (!Objects.equals(description, c.description())) {
			fields.add("description");
		}
		if (!Objects.equals(image, c.imageMediaId())) {
			fields.add("image");
		}
		UUID subject = (r.subjectId() == null) ? c.subjectId() : r.subjectId();
		String mediaFormat = (r.mediaFormat() == null) ? c.mediaFormat() : r.mediaFormat().name();
		int minutes = (r.sessionMinutes() == null) ? c.sessionMinutes() : r.sessionMinutes();
		int min = (r.minLearners() == null) ? c.minLearners() : r.minLearners();
		int max = (r.maxLearners() == null) ? c.maxLearners() : r.maxLearners();
		UUID area = c.areaId();
		Long price = (r.pricePerSessionMinor() == null) ? c.priceMinor() : r.pricePerSessionMinor();
		if (c.home()) {
			// M47d: a HOME class has no media format; its price is informative and may be removed; its area is one the tutor's home service covers
			if (r.mediaFormat() != null) {
				throw ApiException.badRequest("tutoring.group_class_invalid");
			}
			if (Boolean.TRUE.equals(r.removePrice())) {
				price = null;
			}
			if (r.areaId() != null) {
				area = r.areaId();
			}
		}
		else if (r.areaId() != null || Boolean.TRUE.equals(r.removePrice())) {
			throw ApiException.badRequest("tutoring.group_class_invalid");
		}
		boolean numbers = !Objects.equals(subject, c.subjectId()) || !Objects.equals(mediaFormat, c.mediaFormat()) || minutes != c.sessionMinutes()
				|| min != c.minLearners() || max != c.maxLearners() || !Objects.equals(price, c.priceMinor()) || r.ageGroups() != null
				|| !Objects.equals(area, c.areaId());
		if (numbers) {
			if (c.home()) {
				requireHome(tutor);
				if (!Objects.equals(area, c.areaId())) {
					checkArea(tutor, area);
				}
				checkHomeNumbers(tutor, subject, minutes, min, max, price);
			}
			else {
				checkNumbers(tutor, subject, mediaFormat, minutes, min, max, price);
			}
			fields.add("numbers");
		}
		if (fields.isEmpty()) {
			return view(c);
		}
		Instant now = this.clock.instant();
		boolean backToReview = reviewed && (c.status() == ClassStatus.PENDING_REVIEW || c.status() == ClassStatus.PUBLISHED);
		this.jdbc.sql("""
				update tutoring_group_classes set title = :title, description = :d, image_media_id = :img, tutor_subject_id = :s,
				       age_groups = case when :agesGiven then cast(:ages as text[]) else age_groups end, media_format = :m, session_minutes = :min,
				       min_learners = :lo, max_learners = :hi, price_per_session_minor = :p, area_id = :area,
				       status = case when :review then 'PENDING_REVIEW' else status end,
				       submitted_at = case when :review then :now else submitted_at end,
				       reason_code = case when :review then null else reason_code end,
				       content_rev = case when :reviewed then content_rev + 1 else content_rev end,
				       updated_at = :now, version = version + 1
				 where id = :id""")
			.param("title", title)
			.param("d", description)
			.param("img", image)
			.param("s", subject)
			.param("agesGiven", r.ageGroups() != null)
			.param("ages", (r.ageGroups() == null) ? null : ageArray(checkAges(r.ageGroups())))
			.param("m", mediaFormat)
			.param("min", minutes)
			.param("lo", min)
			.param("hi", max)
			.param("p", price)
			.param("area", area)
			.param("review", backToReview)
			.param("reviewed", reviewed)
			.param("now", BookingStore.ts(now))
			.param("id", c.id())
			.update();
		this.audit.record(AuditEntry.of("tutoring.group_class.update", AuditOutcome.SUCCESS).target("tutoring_group_class", c.id())
			.metadata("fields", String.join(",", fields))
			.metadata("backToReview", backToReview));
		return view(this.store.findClass(c.id(), false).orElseThrow());
	}

	/** DRAFT to PENDING_REVIEW: the class's words and image wait for a reviewer's decision on this class (the tutor's listing is not touched). */
	public TutorClassView submit(CurrentUser user, UUID classId) {
		TutorBasics tutor = this.audience.requireTutor(user, true);
		this.audience.limitWrites(user);
		GroupClass c = ownClass(user, classId, true);
		if (c.status() != ClassStatus.DRAFT) {
			throw ApiException.conflict("tutoring.invalid_state");
		}
		Instant now = this.clock.instant();
		this.jdbc.sql("""
				update tutoring_group_classes set status = 'PENDING_REVIEW', submitted_at = :now, reason_code = null, updated_at = :now, version = version + 1
				 where id = :id and status = 'DRAFT'""")
			.param("now", BookingStore.ts(now))
			.param("id", c.id())
			.update();
		this.audit.record(AuditEntry.of("tutoring.group_class.submit", AuditOutcome.SUCCESS).target("tutoring_group_class", c.id()));
		return view(this.store.findClass(c.id(), false).orElseThrow());
	}

	/** No new weekly times and out of the search; refused while a weekly time is published and not over. */
	public TutorClassView archive(CurrentUser user, UUID classId) {
		this.audience.requireTutor(user, false);
		this.audience.limitWrites(user);
		GroupClass c = ownClass(user, classId, true);
		if (c.status() == ClassStatus.ARCHIVED) {
			throw ApiException.conflict("tutoring.invalid_state");
		}
		boolean live = this.store.sections("where s.class_id = :c and s.status in ('OPEN', 'MIN_REACHED', 'FULL', 'RUNNING')", Map.of("c", c.id())).size() > 0;
		if (live) {
			throw ApiException.conflict("tutoring.group_class_has_sections");
		}
		Instant now = this.clock.instant();
		this.jdbc.sql("update tutoring_group_classes set status = 'ARCHIVED', archived_at = :now, updated_at = :now, version = version + 1 where id = :id")
			.param("now", BookingStore.ts(now))
			.param("id", c.id())
			.update();
		this.audit.record(AuditEntry.of("tutoring.group_class.archive", AuditOutcome.SUCCESS).target("tutoring_group_class", c.id()));
		return view(this.store.findClass(c.id(), false).orElseThrow());
	}

	@Transactional(readOnly = true)
	public List<TutorClassView> mine(CurrentUser user) {
		TutorBasics tutor = this.audience.requireTutor(user, false);
		this.audience.limitReads(user);
		boolean mayTeachMinors = this.safeguarding.mayTeachMinors(tutor.tutorId());
		return this.store.classes("where c.tutor_id = :t and c.erased_at is null order by c.created_at desc, c.id desc limit 200", Map.of("t", tutor.tutorId()))
			.stream()
			.map((c) -> view(c, mayTeachMinors))
			.toList();
	}

	@Transactional(readOnly = true)
	public TutorClassView get(CurrentUser user, UUID classId) {
		this.audience.requireTutor(user, false);
		this.audience.limitReads(user);
		return view(ownClass(user, classId, false));
	}

	/**
	 * What the tutor may set for a group class now (M47b): the platform's limits and whether the tutor passes the checks for minors. Answers
	 * even while group classes are off in the tutor's country ({@code enabled=false}), so a client learns "off" without an error.
	 */
	@Transactional(readOnly = true)
	public TeachingCapabilities capabilities(CurrentUser user) {
		TutorBasics tutor = this.audience.requireTutor(user, false);
		this.audience.limitReads(user);
		// asked without computing a floor: a missing exchange rate must not throw inside this read-only transaction (it would be marked rollback-only)
		boolean floorApplies = this.offering.floorApplies(tutor.countryCode());
		return new TeachingCapabilities(this.settings.groupClassesEnabled(tutor.countryCode()), tutor.countryCode(), tutor.currencyCode(),
				this.offering.durations(tutor.countryCode()), 1, this.settings.groupMaxLearners(), this.settings.groupMaxSessions(), floorApplies,
				this.safeguarding.mayTeachMinors(tutor.tutorId()), this.settings.homeEnabled(tutor.countryCode()));
	}

	/**
	 * The price floor for the given length, format and fewest learners (M47b), the same {@link GroupClassOffering#floor} that a class's price
	 * is checked against (400 {@code tutoring.duration_invalid} for a length that is not offered, {@code tutoring.group_seats_invalid} for a
	 * number of learners outside 1 to the platform's most; 422 {@code tutoring.fx_rate_missing} as the creation would answer).
	 */
	@Transactional(readOnly = true)
	public PriceFloorView priceFloor(CurrentUser user, int minutes, int minLearners, GroupModels.MediaFormat media) {
		TutorBasics tutor = this.audience.requireTutor(user, false);
		this.audience.limitReads(user);
		if (!this.offering.durations(tutor.countryCode()).contains(minutes)) {
			throw ApiException.badRequest("tutoring.duration_invalid");
		}
		if (minLearners < 1 || minLearners > this.settings.groupMaxLearners()) {
			throw ApiException.badRequest("tutoring.group_seats_invalid");
		}
		Long floor = floor(tutor, media.name(), minutes, minLearners);
		return new PriceFloorView(floor != null, floor, tutor.currencyCode(), minutes, minLearners, media);
	}

	/** The floor, or null while the platform takes no commission (422 {@code tutoring.fx_rate_missing} without an exchange rate). */
	private Long floor(TutorBasics tutor, String media, int minutes, int learners) {
		return this.offering.floor(tutor.countryCode(), media, minutes, learners).orElse(null);
	}

	TutorClassView view(GroupClass c) {
		return view(c, this.safeguarding.mayTeachMinors(c.tutorId()));
	}

	private TutorClassView view(GroupClass c, boolean mayTeachMinors) {
		Instant now = this.clock.instant();
		List<TutorSectionSummary> sections = this.store.sections("where s.class_id = :c order by s.first_session_on, s.id", Map.of("c", c.id()))
			.stream()
			.map((s) -> new TutorSectionSummary(s.id(), s.status(), s.dayOfWeek(), s.startTime(), s.timeZone(), s.firstSessionOn(), s.sessionCount(),
					s.enrolmentDeadline(), this.store.seatsTaken(s.id(), now), this.store.confirmed(s.id()), s.ageGroups()))
			.toList();
		return new TutorClassView(c.id(), c.status(), c.title(), c.description(), c.subjectId(), this.offering.subjectName(c.subjectId()), c.ageGroups(),
				c.deliveryMode(), (c.mediaFormat() == null) ? null : GroupModels.MediaFormat.valueOf(c.mediaFormat()), c.priceMinor(), c.currencyCode(),
				c.sessionMinutes(), c.minLearners(), c.maxLearners(), c.imageMediaId(), sections, c.submittedAt(), c.publishedAt(), c.createdAt(), mayTeachMinors,
				this.places.area(c), (c.reasonCode() == null || c.status() != ClassStatus.DRAFT) ? null : GroupModels.ClassReviewReason.valueOf(c.reasonCode()),
				c.reviewedAt(), c.approvedRev() != null);
	}

	// --- weekly times ------------------------------------------------------------------------------

	private ZoneId zone(String requested, TutorBasics tutor) {
		try {
			return ZoneId.of((requested == null || requested.isBlank()) ? tutor.timeZone() : requested.strip());
		}
		catch (DateTimeException ex) {
			throw ApiException.badRequest("tutoring.group_section_invalid");
		}
	}

	/** The schedule's checks: the day matches the first date, the count is allowed, the first session is ahead, the deadline before it. */
	private Instant checkSchedule(int day, LocalTime time, ZoneId zone, LocalDate first, int count, Instant deadline, Instant now) {
		if (first.getDayOfWeek().getValue() != day || count < 1 || count > this.settings.groupMaxSessions()) {
			throw ApiException.badRequest("tutoring.group_section_invalid");
		}
		Instant firstStart = GroupMoney.schedule(first, time, zone, 1).get(0);
		if (!firstStart.isAfter(now)) {
			throw ApiException.badRequest("tutoring.group_section_invalid");
		}
		Instant d = (deadline == null) ? GroupMoney.defaultDeadline(firstStart, now) : deadline;
		if (!d.isAfter(now) || d.isAfter(firstStart)) {
			throw ApiException.badRequest("tutoring.group_deadline_invalid");
		}
		return d;
	}

	public TutorSectionView createSection(CurrentUser user, UUID classId, SectionCreateRequest r) {
		TutorBasics tutor = this.audience.requireTutor(user, true);
		this.audience.limitWrites(user);
		GroupClass c = ownClass(user, classId, true);
		if (c.status() == ClassStatus.ARCHIVED) {
			throw ApiException.conflict("tutoring.invalid_state");
		}
		if (c.home()) {
			requireHome(tutor);
		}
		Instant now = this.clock.instant();
		ZoneId zone = zone(r.timeZone(), tutor);
		Instant deadline = checkSchedule(r.dayOfWeek(), r.startTime(), zone, r.firstSessionOn(), r.sessionCount(), r.enrolmentDeadline(), now);
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into tutoring_group_sections (id, class_id, tutor_id, day_of_week, start_time, time_zone, first_session_on, session_count,
				                                     enrolment_deadline, delivery_mode, created_at, updated_at)
				values (:id, :c, :t, :day, :time, :zone, :first, :count, :deadline, :mode, :now, :now)""")
			.param("id", id)
			.param("c", c.id())
			.param("t", tutor.tutorId())
			.param("day", r.dayOfWeek())
			.param("time", r.startTime())
			.param("zone", zone.getId())
			.param("first", r.firstSessionOn())
			.param("count", r.sessionCount())
			.param("deadline", BookingStore.ts(deadline))
			.param("mode", c.deliveryMode())
			.param("now", BookingStore.ts(now))
			.update();
		this.audit.record(AuditEntry.of("tutoring.group_section.create", AuditOutcome.SUCCESS).target("tutoring_group_section", id)
			.metadata("class", c.id().toString())
			.metadata("sessionCount", r.sessionCount()));
		return sectionView(this.store.findSection(id, false).orElseThrow(), now);
	}

	/** A DRAFT takes every field; a published time only a later deadline, once, before it passed, never after the first session. */
	public TutorSectionView updateSection(CurrentUser user, UUID sectionId, SectionUpdateRequest r) {
		TutorBasics tutor = this.audience.requireTutor(user, true);
		this.audience.limitWrites(user);
		Section s = ownSection(user, sectionId, true);
		Instant now = this.clock.instant();
		if (s.status() == SectionStatus.DRAFT) {
			int day = (r.dayOfWeek() == null) ? s.dayOfWeek() : r.dayOfWeek();
			LocalTime time = (r.startTime() == null) ? s.startTime() : r.startTime();
			ZoneId zone = (r.timeZone() == null) ? ZoneId.of(s.timeZone()) : zone(r.timeZone(), tutor);
			LocalDate first = (r.firstSessionOn() == null) ? s.firstSessionOn() : r.firstSessionOn();
			int count = (r.sessionCount() == null) ? s.sessionCount() : r.sessionCount();
			Instant deadline = checkSchedule(day, time, zone, first, count, r.enrolmentDeadline(), now);
			this.jdbc.sql("""
					update tutoring_group_sections set day_of_week = :day, start_time = :time, time_zone = :zone, first_session_on = :first,
					       session_count = :count, enrolment_deadline = :deadline, updated_at = :now, version = version + 1 where id = :id""")
				.param("day", day)
				.param("time", time)
				.param("zone", zone.getId())
				.param("first", first)
				.param("count", count)
				.param("deadline", BookingStore.ts(deadline))
				.param("now", BookingStore.ts(now))
				.param("id", s.id())
				.update();
			this.audit.record(AuditEntry.of("tutoring.group_section.update", AuditOutcome.SUCCESS).target("tutoring_group_section", s.id()));
			return sectionView(this.store.findSection(s.id(), false).orElseThrow(), now);
		}
		if (r.dayOfWeek() != null || r.startTime() != null || r.timeZone() != null || r.firstSessionOn() != null || r.sessionCount() != null
				|| r.enrolmentDeadline() == null) {
			throw ApiException.conflict("tutoring.invalid_state");
		}
		Instant firstStart = this.store.sessions(s.id()).get(0).startsAt();
		if (!s.status().beforeStart() || s.deadlineMovedAt() != null || !now.isBefore(s.enrolmentDeadline())
				|| !r.enrolmentDeadline().isAfter(s.enrolmentDeadline()) || r.enrolmentDeadline().isAfter(firstStart)) {
			throw ApiException.conflict("tutoring.group_deadline_not_movable");
		}
		this.jdbc.sql("""
				update tutoring_group_sections set enrolment_deadline = :deadline, deadline_moved_at = :now, below_minimum_noticed_at = null,
				       updated_at = :now, version = version + 1 where id = :id""")
			.param("deadline", BookingStore.ts(r.enrolmentDeadline()))
			.param("now", BookingStore.ts(now))
			.param("id", s.id())
			.update();
		this.audit.record(AuditEntry.of("tutoring.group_section.deadline_moved", AuditOutcome.SUCCESS).target("tutoring_group_section", s.id()));
		return sectionView(this.store.findSection(s.id(), false).orElseThrow(), now);
	}

	/**
	 * DRAFT to OPEN: the class must be PUBLISHED and the tutor in good standing; the class's price, length and seats are copied, the sessions
	 * written and the tutor's time taken for each (409 {@code tutoring.slot_taken} when any overlaps the tutor's other commitments).
	 */
	public TutorSectionView publishSection(CurrentUser user, UUID sectionId) {
		TutorBasics tutor = this.audience.requireTutor(user, true);
		this.audience.limitWrites(user);
		Section s = ownSection(user, sectionId, true);
		if (s.status() != SectionStatus.DRAFT) {
			throw ApiException.conflict("tutoring.invalid_state");
		}
		GroupClass c = ownClass(user, s.classId(), true);
		if (c.status() != ClassStatus.PUBLISHED) {
			throw ApiException.conflict("tutoring.group_class_not_published");
		}
		if (!this.tutors.inGoodStanding(tutor.tutorId())) {
			throw ApiException.conflict("tutoring.service_not_bookable");
		}
		Instant now = this.clock.instant();
		ZoneId zone = ZoneId.of(s.timeZone());
		checkSchedule(s.dayOfWeek(), s.startTime(), zone, s.firstSessionOn(), s.sessionCount(), s.enrolmentDeadline(), now);
		if (c.home()) {
			// M47d: a time at a place needs its venue (sealed) and an area the tutor still serves, and a tutor who may teach the children it admits;
			// no price floor and no commission: nothing is paid through the platform
			requireHome(tutor);
			if (!s.venueGiven()) {
				throw ApiException.unprocessable("tutoring.group_venue_required");
			}
			checkArea(tutor, c.areaId());
			if (c.ageGroups() != null && !c.ageGroups().contains(AgeGroup.ADULT) && !this.safeguarding.mayTeachMinors(tutor.tutorId())) {
				throw ApiException.conflict("tutoring.service_not_bookable");
			}
		}
		else {
			this.offering.checkFloor(c.countryCode(), c.mediaFormat(), c.sessionMinutes(), c.minLearners(), c.priceMinor());
		}
		List<Instant> starts = GroupMoney.schedule(s.firstSessionOn(), s.startTime(), zone, s.sessionCount());
		Duration length = Duration.ofMinutes(c.sessionMinutes());
		try {
			for (int i = 0; i < starts.size(); i++) {
				UUID session = Ids.newId();
				Instant start = starts.get(i);
				this.jdbc.sql("insert into tutoring_group_sessions (id, section_id, seq, starts_at, ends_at) values (:id, :s, :seq, :start, :end)")
					.param("id", session)
					.param("s", s.id())
					.param("seq", i + 1)
					.param("start", BookingStore.ts(start))
					.param("end", BookingStore.ts(start.plus(length)))
					.update();
				this.store.insertTutorBlock(session, tutor.tutorId(), start, start.plus(length));
			}
		}
		catch (DataAccessException ex) {
			if (BookingStore.TUTOR_OVERLAP.equals(GroupStore.exclusionViolated(ex)) || BookingStore.deadlock(ex)) {
				throw ApiException.conflict("tutoring.slot_taken");
			}
			throw ex;
		}
		this.store.move(s, SectionStatus.OPEN, now, """
				published_at = :at, price_per_session_minor = :p, currency_code = :c, country_code = :country, media_format = :m, session_minutes = :min,
				min_learners = :lo, max_learners = :hi, age_groups = cast(:ages as text[])""", "at", now, "p", c.priceMinor(), "c", c.currencyCode(),
				"country", c.countryCode(), "m", c.mediaFormat(), "min", c.sessionMinutes(), "lo", c.minLearners(), "hi", c.maxLearners(), "ages",
				ageArray(c.ageGroups()));
		this.audit.record(AuditEntry.of("tutoring.group_section.publish", AuditOutcome.SUCCESS).target("tutoring_group_section", s.id())
			.metadata("class", c.id().toString())
			.metadata("sessionCount", s.sessionCount()));
		return sectionView(this.store.findSection(s.id(), false).orElseThrow(), now);
	}

	/** The tutor cancels a published time that has a session still to start: every family is refunded the sessions not started. */
	public TutorSectionView cancelSection(CurrentUser user, UUID sectionId, CancelReason reason) {
		this.audience.requireTutor(user, false);
		if (!reason.allowedFor("TUTOR")) {
			throw ApiException.badRequest("tutoring.cancel_reason_invalid");
		}
		this.audience.limitWrites(user);
		Section s = ownSection(user, sectionId, true);
		Instant now = this.clock.instant();
		requireCancellable(s, now);
		this.lifecycle.cancelSection(s, "TUTOR", user.userId(), reason, now, true);
		return sectionView(this.store.findSection(s.id(), false).orElseThrow(), now);
	}

	/** A published time not over, with at least one session still to start (409 {@code tutoring.invalid_state} otherwise). */
	void requireCancellable(Section s, Instant now) {
		if (!s.status().live()) {
			throw ApiException.conflict("tutoring.invalid_state");
		}
		boolean ahead = this.store.sessions(s.id()).stream().anyMatch((x) -> x.status() == SessionStatus.SCHEDULED && x.startsAt().isAfter(now));
		if (!ahead) {
			throw ApiException.conflict("tutoring.invalid_state");
		}
	}

	@Transactional(readOnly = true)
	public TutorSectionView getSection(CurrentUser user, UUID sectionId) {
		this.audience.requireTutor(user, false);
		this.audience.limitReads(user);
		return sectionView(ownSection(user, sectionId, false), this.clock.instant());
	}

	TutorSectionView sectionView(Section s, Instant now) {
		List<Session> sessions = this.store.sessions(s.id());
		List<Enrolment> enrolments = this.store.enrolmentsOf(s.id(), EnrolmentStatus.CONFIRMED, EnrolmentStatus.COMPLETED, EnrolmentStatus.CANCELLED);
		// who attended which session: the LEARNER seats of the booking adults (one seat per adult and room)
		Map<UUID, Set<UUID>> attendedBy = new HashMap<>();
		// M47c: how many families' disputes of each session wait for operations (a count only: never who, why or the note)
		Map<UUID, Integer> openDisputes = this.store.openDisputesBySession(s.id());
		List<TutorSessionView> sessionViews = new ArrayList<>();
		for (Session x : sessions) {
			Set<UUID> adults = new java.util.HashSet<>();
			for (SeatAttendance seat : this.classroom.attendance(GroupLifecycle.OWNER_TYPE, x.id())) {
				if (seat.role() == SeatRole.LEARNER && seat.present() && seat.subjectUserId() != null) {
					adults.add(seat.subjectUserId());
				}
			}
			attendedBy.put(x.id(), adults);
			Instant joinOpens = x.startsAt().minus(Duration.ofMinutes(this.settings.joinOpensMinutes()));
			boolean joinable = x.status() == SessionStatus.SCHEDULED && (s.status() == SectionStatus.MIN_REACHED || s.status() == SectionStatus.FULL
					|| s.status() == SectionStatus.RUNNING) && !now.isBefore(joinOpens) && now.isBefore(x.endsAt());
			sessionViews.add(new TutorSessionView(x.id(), x.seq(), x.startsAt(), x.endsAt(), x.status(),
					(int) enrolments.stream().filter((e) -> e.pays(x.seq()) && adults.contains(e.bookedBy())).count(), joinable, joinOpens,
					openDisputes.getOrDefault(x.id(), 0)));
		}
		List<RosterEntry> roster = new ArrayList<>();
		for (Enrolment e : enrolments) {
			var learner = this.learners.usable(e.bookedBy(), e.learnerId()).orElse(null);
			List<Integer> attended = sessions.stream().filter((x) -> e.bookedBy() != null && attendedBy.get(x.id()).contains(e.bookedBy())).map(Session::seq).toList();
			roster.add(new RosterEntry(e.id(), (learner == null) ? null : learner.firstName(),
					(learner == null) ? null : BookingModels.AgeBand.of(learner.ageYears(), learner.minor()), (learner == null) ? null : learner.grade(),
					(learner == null) ? null : learner.gradeLabel(), e.status(), e.keptSessions(), attended, GroupReferences.enrolment(e.id())));
		}
		Long total = (s.priceMinor() == null) ? null : s.priceMinor() * s.sessionCount();
		boolean movable = s.status().beforeStart() && s.deadlineMovedAt() == null && now.isBefore(s.enrolmentDeadline());
		boolean canCancel = s.status().live() && sessions.stream().anyMatch((x) -> x.status() == SessionStatus.SCHEDULED && x.startsAt().isAfter(now));
		return new TutorSectionView(s.id(), s.classId(), s.status(), s.dayOfWeek(), s.startTime(), s.timeZone(), s.firstSessionOn(), s.sessionCount(),
				s.enrolmentDeadline(), movable, s.priceMinor(), total, s.currencyCode(), s.minLearners(), s.maxLearners(), this.store.seatsTaken(s.id(), now),
				this.store.confirmed(s.id()), sessionViews, roster, cancellation(s), canCancel, s.ageGroups(),
				s.home() ? GroupModels.DeliveryMode.HOME : GroupModels.DeliveryMode.ONLINE, s.venueGiven(), s.home() ? this.places.roster(s) : List.of());
	}

	static BookingModels.CancellationView cancellation(Section s) {
		return (s.cancelledAt() == null) ? null : new BookingModels.CancellationView(s.cancelledByRole(), s.cancelReason(), s.cancelledAt());
	}

}
