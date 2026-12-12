package com.nemaz.school.tutoring.application;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.tutoring.application.BookingModels.AgeBand;
import com.nemaz.school.tutoring.application.BookingModels.CancellationView;
import com.nemaz.school.tutoring.application.BookingModels.LearnerRef;
import com.nemaz.school.tutoring.application.BookingModels.RefundView;
import com.nemaz.school.tutoring.application.BookingModels.TutorRef;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * The requests and views of group classes (M47, docs/Tutor_Marketplace.md 4.4, 5, 6, 11). Names are unique across the OpenAPI document.
 * A family sees its own learners by first name and never another family, child or payment; a tutor sees the learners of a section as
 * first name, age band and grade with the enrolment's status only; operations see ids, codes and money.
 */
public final class GroupModels {

	private GroupModels() {
	}

	@Schema(name = "TutoringGroupClassStatus", description = """
			DRAFT (the tutor's own, or returned by a reviewer with a reason code), PENDING_REVIEW (submitted or changed: the title, description \
			and image wait for a reviewer's decision on this class, and families do not find it; the tutor's listing is not touched), PUBLISHED \
			(approved: families can find it), ARCHIVED (no new times)""")
	public enum ClassStatus {

		DRAFT, PENDING_REVIEW, PUBLISHED, ARCHIVED

	}

	@Schema(name = "TutoringGroupSectionStatus", description = """
			DRAFT (the tutor's own, no sessions yet), OPEN (published: taking enrolments, below the minimum), MIN_REACHED, FULL, RUNNING (the \
			first session started), COMPLETED, CANCELLED (every paid session that had not started was refunded)""")
	public enum SectionStatus {

		DRAFT, OPEN, MIN_REACHED, FULL, RUNNING, COMPLETED, CANCELLED;

		/** Published and not started: the seats move with enrolments. */
		public boolean beforeStart() {
			return this == OPEN || this == MIN_REACHED || this == FULL;
		}

		/** Published and not over. */
		public boolean live() {
			return beforeStart() || this == RUNNING;
		}

	}

	@Schema(name = "TutoringGroupSessionStatus", description = """
			SCHEDULED; COMPLETED (the tutor taught it: paid); TUTOR_ABSENT (the tutor did not come: each family's share refunded); CANCELLED \
			(the weekly time was cancelled before it: refunded)""")
	public enum SessionStatus {

		SCHEDULED, COMPLETED, TUTOR_ABSENT, CANCELLED

	}

	@Schema(name = "TutoringGroupEnrolmentStatus", description = """
			HELD (a place held while the family pays), EXPIRED (the hold ran out, no money), CONFIRMED (paid), COMPLETED (every session \
			settled), CANCELLED (ended early: the sessions not kept were refunded, see keptSessions and refunds), REFUNDED (a payment that \
			arrived after the place was gone: owed back in full)""")
	public enum EnrolmentStatus {

		HELD, EXPIRED, CONFIRMED, COMPLETED, CANCELLED, REFUNDED

	}

	@Schema(name = "TutoringGroupAgeGroup", description = "Who a group class is for (the directory's age groups)")
	public enum AgeGroup {

		PRIMARY, LOWER_SECONDARY, UPPER_SECONDARY, ADULT

	}

	@Schema(name = "TutoringGroupMediaFormat", description = "VIDEO or AUDIO (online)")
	public enum MediaFormat {

		VIDEO, AUDIO

	}

	@Schema(name = "TutoringGroupDeliveryMode", description = """
			ONLINE (a classroom, paid through the platform) or HOME (taught at a place the tutor shares only with families whose place they \
			accepted; nothing is paid, held or commissioned through the platform: any amount shown is informative, paid directly to the tutor)""")
	public enum DeliveryMode {

		ONLINE, HOME

	}

	@Schema(name = "TutoringGroupPlaceStatus", description = """
			REQUESTED (a family asked for a place; the tutor has not answered), ACCEPTED (a place: it counts a seat and the family may read the \
			venue), DECLINED, CANCELLED (see the closure: the family or the tutor withdrew, the time was cancelled, the request ran out), \
			COMPLETED (the weekly time is over)""")
	public enum PlaceStatus {

		REQUESTED, ACCEPTED, DECLINED, CANCELLED, COMPLETED

	}

	@Schema(name = "TutoringGroupPlaceReason", description = """
			Why a place ended: a family's (CHANGED_MIND, SCHEDULE_CONFLICT, FOUND_ANOTHER, OTHER), a tutor's (NOT_AVAILABLE, NOT_A_FIT, CLASS_FULL, \
			OTHER) or the platform's own (the cancellation reasons, EXPIRED, COMPLETED)""")
	public enum PlaceReason {

		CHANGED_MIND, SCHEDULE_CONFLICT, FOUND_ANOTHER, NOT_AVAILABLE, NOT_A_FIT, CLASS_FULL, OTHER;

		boolean family() {
			return this == CHANGED_MIND || this == SCHEDULE_CONFLICT || this == FOUND_ANOTHER || this == OTHER;
		}

		boolean tutor() {
			return this == NOT_AVAILABLE || this == NOT_A_FIT || this == CLASS_FULL || this == OTHER;
		}

	}

	@Schema(name = "TutoringGroupArea", description = "An administrative area (a place, never an address): its id and its names by language code")
	public record AreaView(UUID id, Map<String, String> name) {
	}

	// --- requests: the tutor ---------------------------------------------------------------------------

	@Schema(name = "TutoringGroupClassCreateRequest", description = """
			A new group class (DRAFT): title (3 to 80 characters) and description (at most 2,000) are reviewed with the listing; subjectId is one \
			of the tutor's subjects; sessionMinutes one of tutoring.durations; minLearners at least 1, maxLearners at most \
			tutoring.group_max_learners; ageGroups is required and either [ADULT] or children's groups only (400 tutoring.group_age_groups_invalid); \
			imageMediaId an upload of purpose GROUP_CLASS (it must show nobody but the tutor: no identifiable child). deliveryMode defaults to \
			ONLINE: then mediaFormat and the price of one session per learner in minor units of the tutor's currency (at least the price floor) \
			are required. HOME (M47d, needs tutoring.home_enabled too): areaId (an administrative area one of the tutor's ACTIVE home services \
			covers) is required, mediaFormat must be absent and the price is optional and only informative (paid directly to the tutor; no \
			floor, no commission)""")
	public record ClassCreateRequest(@NotNull(message = "validation.required") @Size(max = 200, message = "validation.tooLong") String title,
			@NotNull(message = "validation.required") @Size(max = 4000, message = "validation.tooLong") String description,
			@NotNull(message = "validation.required") UUID subjectId, @Size(max = 4) List<AgeGroup> ageGroups, MediaFormat mediaFormat,
			@Min(1) @Max(1_000_000_000_000L) Long pricePerSessionMinor, @NotNull(message = "validation.required") @Min(5) @Max(480) Integer sessionMinutes,
			@NotNull(message = "validation.required") @Min(1) @Max(100) Integer minLearners,
			@NotNull(message = "validation.required") @Min(1) @Max(100) Integer maxLearners, UUID imageMediaId, DeliveryMode deliveryMode, UUID areaId) {

		@Override
		public String toString() {
			return "ClassCreateRequest[title=redacted, description=redacted, subjectId=" + this.subjectId + "]";
		}

	}

	@Schema(name = "TutoringGroupClassUpdateRequest", description = """
			Changes to a group class (absent fields stay). A change of the title, description or image sends the class (and a listed listing) \
			back to the review; removeImage=true removes the image. Numbers apply to weekly times published afterwards. For a HOME class (M47d) \
				areaId changes the area (the tutor's home service must cover it) and removePrice=true removes the informative price; \
				mediaFormat is refused""")
	public record ClassUpdateRequest(@Size(max = 200, message = "validation.tooLong") String title, @Size(max = 4000, message = "validation.tooLong") String description,
			UUID subjectId, @Size(max = 4) List<AgeGroup> ageGroups, MediaFormat mediaFormat, @Min(1) @Max(1_000_000_000_000L) Long pricePerSessionMinor,
			@Min(5) @Max(480) Integer sessionMinutes, @Min(1) @Max(100) Integer minLearners, @Min(1) @Max(100) Integer maxLearners, UUID imageMediaId,
			Boolean removeImage, UUID areaId, Boolean removePrice) {

		@Override
		public String toString() {
			return "ClassUpdateRequest[title=redacted, description=redacted, subjectId=" + this.subjectId + "]";
		}

	}

	@Schema(name = "TutoringGroupSectionCreateRequest", description = """
			A weekly time of a class (DRAFT until published): the ISO day (1 = Monday) and start time in timeZone (default: the tutor's zone), \
			the date of the first session (on that day), the number of sessions (1 to tutoring.group_max_sessions) and, optionally, the \
			enrolment deadline (default: a day before the first session; never after it)""")
	public record SectionCreateRequest(@NotNull(message = "validation.required") @Min(1) @Max(7) Integer dayOfWeek,
			@NotNull(message = "validation.required") LocalTime startTime, @Size(max = 64) String timeZone,
			@NotNull(message = "validation.required") LocalDate firstSessionOn, @NotNull(message = "validation.required") @Min(1) @Max(52) Integer sessionCount,
			Instant enrolmentDeadline) {
	}

	@Schema(name = "TutoringGroupSectionUpdateRequest", description = """
			Changes to a weekly time. A DRAFT takes every field; a published time takes only a later enrolmentDeadline, once, before the \
			deadline passed and never after the first session""")
	public record SectionUpdateRequest(@Min(1) @Max(7) Integer dayOfWeek, LocalTime startTime, @Size(max = 64) String timeZone, LocalDate firstSessionOn,
			@Min(1) @Max(52) Integer sessionCount, Instant enrolmentDeadline) {
	}

	// --- requests: the family --------------------------------------------------------------------------

	@Schema(name = "TutoringGroupEnrolmentCreateRequest", description = """
			Hold a place in a weekly time of a group class for one of the caller's learners while they pay (the whole time is paid at once)""")
	public record EnrolmentCreateRequest(@NotNull(message = "validation.required") UUID learnerId, @NotNull(message = "validation.required") UUID sectionId) {
	}

	// --- views: the tutor ------------------------------------------------------------------------------

	@Schema(name = "TutoringGroupClassMine", description = """
			A group class as its tutor sees it, with its weekly times (summaries). The words are the tutor's own (approved or waiting for review). \
			mayTeachMinors is whether the tutor now passes the checks for minors (a class or time for children needs it): a yes or no, nothing about documents""")
	public record TutorClassView(UUID id, ClassStatus status, String title, String description, UUID subjectId, String subjectName, List<AgeGroup> ageGroups,
			String deliveryMode, MediaFormat mediaFormat, Long pricePerSessionMinor, String currencyCode, int sessionMinutes, int minLearners, int maxLearners,
			UUID imageMediaId, List<TutorSectionSummary> sections, Instant submittedAt, Instant publishedAt, Instant createdAt, boolean mayTeachMinors,
			AreaView area, ClassReviewReason reasonCode, Instant reviewedAt, boolean everApproved) {

		@Override
		public String toString() {
			return "TutorClassView[id=" + this.id + ", status=" + this.status + ", title=redacted, description=redacted]";
		}

	}

	@Schema(name = "TutoringGroupClassReviewReason", description = "Why a reviewer returned a class to its draft: a code, never free text")
	public enum ClassReviewReason {

		INCOMPLETE, UNREADABLE, NOT_ACCEPTED, IMAGE_NOT_ACCEPTED, OTHER

	}

	@Schema(name = "TutoringGroupClassReviewDecision")
	public enum ClassReviewDecision {

		APPROVE, REJECT

	}

	@Schema(name = "TutoringGroupClassReviewRequest", description = """
			A reviewer's decision on one group class at the revision they read (409 tutoring.group_class_changed when the tutor changed the \
			words or the image meanwhile, 409 tutoring.group_class_not_pending); a rejection needs a reason code and returns the class to its \
			draft; an approval publishes it""")
	public record ClassReviewRequest(@NotNull(message = "validation.required") ClassReviewDecision decision, ClassReviewReason reasonCode,
			@NotNull(message = "validation.required") Integer contentRev) {
	}

	@Schema(name = "TutoringGroupClassReviewItem", description = """
			A group class waiting for review: its title, description and image as the tutor wants them shown, the image families read now (the \
			last approved one, null when none), the revision a decision must name, and whether an earlier version was ever approved (a change of \
			a published class). Plain text""")
	public record ClassReviewItem(UUID classId, UUID tutorId, String tutorName, String countryCode, DeliveryMode deliveryMode, String title,
			String description, String subjectName, List<AgeGroup> ageGroups, UUID imageMediaId, UUID approvedImageMediaId, Instant submittedAt,
			int contentRev, boolean everApproved) {

		@Override
		public String toString() {
			return "ClassReviewItem[classId=" + this.classId + ", title=redacted, description=redacted]";
		}

	}

	@Schema(name = "TutoringGroupSectionSummary", description = """
			A weekly time of a class: status, rhythm, first session, places taken (held and paid) and paid; ageGroups are the groups copied \
			from the class when the time was published (null for a draft)""")
	public record TutorSectionSummary(UUID id, SectionStatus status, int dayOfWeek, LocalTime startTime, String timeZone, LocalDate firstSessionOn,
			int sessionCount, Instant enrolmentDeadline, int seatsTaken, int confirmed, List<AgeGroup> ageGroups) {
	}

	@Schema(name = "TutoringGroupRosterEntry", description = """
			One learner of a weekly time as the tutor sees them: first name, age band and grade only, the enrolment's status (never a family's \
			payment details), the sessions (numbers) the learner's seat attended and the enrolment's reference (GRP-XXXX-XXXX) to quote to support""")
	public record RosterEntry(UUID enrolmentId, String firstName, AgeBand ageBand, LearnerModels.LevelRef grade, String gradeLabel, EnrolmentStatus status,
			Integer keptSessions, List<Integer> attendedSessions, String reference) {

		@Override
		public String toString() {
			return "RosterEntry[enrolmentId=" + this.enrolmentId + ", firstName=redacted, status=" + this.status + "]";
		}

	}

	@Schema(name = "TutoringGroupSessionMine", description = """
			A session as the tutor sees it: times, status, how many learner seats attended, whether it may be joined now and openDisputes: how \
			many families' disputes of this session wait for platform operations (their shares are not released meanwhile; never who disputed, \
			why or their words)""")
	public record TutorSessionView(UUID id, int seq, Instant startsAt, Instant endsAt, SessionStatus status, int learnersAttended, boolean canJoin,
			Instant joinOpensAt, int openDisputes) {
	}

	@Schema(name = "TutoringGroupSectionMine", description = """
			A weekly time as its tutor sees it: the rhythm, the money per session and in total, places, the deadline (and whether it can still \
			be moved), the sessions and the roster. ageGroups are the groups copied from the class when the time was published (null for a draft). \
				A HOME time (M47d) has no money (the price is informative or null), venueGiven says whether the sealed venue was given (never the venue \
				itself: read it with GET .../venue) and places holds the requests and accepted places; "confirmed" counts the accepted places""")
	public record TutorSectionView(UUID id, UUID classId, SectionStatus status, int dayOfWeek, LocalTime startTime, String timeZone, LocalDate firstSessionOn,
			int sessionCount, Instant enrolmentDeadline, boolean deadlineMovable, Long pricePerSessionMinor, Long totalMinor, String currencyCode,
			Integer minLearners, Integer maxLearners, int seatsTaken, int confirmed, List<TutorSessionView> sessions, List<RosterEntry> roster,
			CancellationView cancellation, boolean canCancel, List<AgeGroup> ageGroups, DeliveryMode deliveryMode, boolean venueGiven,
			List<PlaceRosterEntry> places) {
	}

	// --- views: families (public reads) ----------------------------------------------------------------

	@Schema(name = "TutoringGroupTutor", description = "The tutor of a group class as the directory shows them: id, public name, photo (a media id) and the VERIFIED badge")
	public record ClassTutor(UUID id, String displayName, UUID photoMediaId, boolean verified, String headline) {
	}

	@Schema(name = "TutoringGroupWeeklyTime", description = """
			A weekly time that takes enrolments: day (ISO) and start time in timeZone, the first session, sessions, places left (max minus held \
			and paid), the price of a session and of the whole time, the deadline to enrol and the age groups the time admits (copied from the class \
			when the time was published: either [ADULT] or children's groups, D64), so a client can say who may enrol. For a HOME class (M47d) the \
			price is the informative one (null when the tutor gave none) and seatsLeft counts the accepted places""")
	public record PublicSection(UUID id, int dayOfWeek, LocalTime startTime, String timeZone, Instant firstSessionAt, int sessionCount, int seatsLeft,
			Long pricePerSessionMinor, Long totalMinor, String currencyCode, Instant enrolmentDeadline, List<AgeGroup> ageGroups) {
	}

	@Schema(name = "TutoringGroupClassCard", description = """
			One group class of the search: title, image, subject, age groups, the price of a session, its length, the most learners, the tutor \
			and the weekly times that take enrolments (soonest first). relevance is 0 to 100 (0 without words); the order never depends on money. \
			A HOME class (M47d) has deliveryMode HOME, the area it is held in (never an address), no media format and an informative price or none \
			(paid directly to the tutor, not through the platform)""")
	public record ClassCard(UUID id, String title, UUID imageMediaId, String subjectName, List<AgeGroup> ageGroups, MediaFormat mediaFormat,
			Long pricePerSessionMinor, String currencyCode, int sessionMinutes, int maxLearners, ClassTutor tutor, List<PublicSection> weeklyTimes, int relevance,
			DeliveryMode deliveryMode, AreaView area) {
	}

	@Schema(name = "TutoringGroupClassPage", description = "A page of group classes (at most 20, no total); nextCursor continues it")
	public record ClassPage(List<ClassCard> items, String nextCursor) {

		public ClassPage {
			items = List.copyOf(items);
		}

	}

	@Schema(name = "TutoringGroupClass", description = """
			A group class as families read it (the approved words only): description, the rhythm (length, small group up to maxLearners), the \
			age groups, the tutor and the weekly times that take enrolments""")
	public record ClassDetail(UUID id, String title, String description, UUID imageMediaId, String subjectName, List<AgeGroup> ageGroups,
			MediaFormat mediaFormat, int sessionMinutes, int minLearners, int maxLearners, Long pricePerSessionMinor, String currencyCode, ClassTutor tutor,
			List<PublicSection> weeklyTimes, DeliveryMode deliveryMode, AreaView area) {
	}

	// --- views: the family's enrolments ----------------------------------------------------------------

	@Schema(name = "TutoringGroupSession", description = """
			A session of the family's weekly time: times, status, whether this enrolment paid for it (false for sessions refunded after a \
			cancellation), whether it may be joined now and whether the adult may sit in as an observer now (canObserve: the same window, a learner who may \
			still take part and a verified adult). M47c: refunded says that this enrolment's share of the session is owed back or was returned (a \
			tutor's absence, a dispute decided for the family, a platform refund); canDispute whether the booking adult may report a problem with \
			this held session now (a session that took place and that the enrolment paid for, not refunded, not disputed before, until \
			disputeUntil: the earnings hold after the session was settled); dispute is the family's dispute of it (reason, status, outcome; never \
			the note)""")
	public record FamilySessionView(UUID id, int seq, Instant startsAt, Instant endsAt, SessionStatus status, boolean paid, boolean canJoin,
			Instant joinOpensAt, boolean canObserve, boolean refunded, boolean canDispute, Instant disputeUntil, BookingModels.DisputeView dispute) {
	}

	@Schema(name = "TutoringGroupEnrolmentCapabilities", description = """
			What the family may do now: pay (a HELD enrolment, before holdExpiresAt), cancel (refundIfCancelledNowMinor is what would come back: \
			the sessions starting at least tutoring.cancel_free_hours from now)""")
	public record EnrolmentCapabilities(boolean canPay, boolean canCancel, long refundIfCancelledNowMinor) {
	}

	@Schema(name = "TutoringGroupEnrolment", description = """
			An enrolment as the booking adult sees it: the learner (first name), the tutor, the class's title, the weekly time and its \
			sessions, the money paid (amountMinor for sessionsPaid sessions), the refunds and what may be done now. payableType/payableId are \
			what POST /payments takes while it is HELD. reference is the short readable code of the enrolment (GRP-XXXX-XXXX) to quote to support; \
			ageGroups are the groups the weekly time admits; review (M50) is absent while reviews are off in the country, \
			otherwise whether the caller may review the completed class now and their review""")
	public record FamilyEnrolmentView(UUID id, EnrolmentStatus status, LearnerRef learner, TutorRef tutor, UUID classId, String classTitle, UUID sectionId,
			SectionStatus sectionStatus, int dayOfWeek, LocalTime startTime, String timeZone, String mediaFormat, int sessionsPaid, long amountMinor,
			String currencyCode, Instant holdExpiresAt, String payableType, UUID payableId, UUID paymentId, CancellationView cancellation, Integer keptSessions,
			List<RefundView> refunds, List<FamilySessionView> sessions, EnrolmentCapabilities capabilities, String reference, List<AgeGroup> ageGroups, ReviewModels.ReviewState review) {
	}

	@Schema(name = "TutoringGroupEnrolmentHeld", description = """
			The answer of a new hold (ids, the money and the hold's end only: it is kept by the idempotency store). Pay it with POST /payments \
			{payableType: GROUP_ENROLMENT, payableId: id} before holdExpiresAt""")
	public record EnrolmentHeldView(UUID id, EnrolmentStatus status, UUID learnerId, UUID sectionId, UUID classId, long pricePerSessionMinor, int sessionsPaid,
			long amountMinor, String currencyCode, Instant holdExpiresAt, String payableType, UUID payableId, String reference) {
	}

	@Schema(name = "TutoringGroupReceipt", description = """
			The receipt of a paid group enrolment for the booking adult who paid it: the enrolment (reference), the class's title and the tutor's \
			public name, the weekly time (day, start and zone), the sessions paid for and the first session, the amount and currency, when it was \
			paid and the payment provider's code and reference. number is a readable receipt number derived from the payment (GRC-XXXX-XXXX); \
			enrolmentStatus, keptSessions and refunds say whether it was cancelled or refunded since (a receipt is never withdrawn). No child's name, \
			no other family, no tutor contact, no card or account detail""")
	public record GroupReceiptView(UUID enrolmentId, String enrolmentReference, String number, TutorRef tutor, UUID classId, String classTitle, UUID sectionId,
			int dayOfWeek, LocalTime startTime, String timeZone, Instant firstSessionAt, String mediaFormat, int sessionsPaid, long amountMinor,
			String currencyCode, Instant paidAt, String providerCode, String providerReference, EnrolmentStatus enrolmentStatus, Integer keptSessions,
			List<RefundView> refunds) {
	}

	// --- views: the tutor's teaching limits ----------------------------------------------------------

	@Schema(name = "TutoringGroupTeachingCapabilities", description = """
			What a tutor may set for a group class now: whether group classes are on in the tutor's country, the country and currency, the session \
			lengths (tutoring.durations), the fewest and most learners (1 to tutoring.group_max_learners), the most sessions of a weekly time \
			(tutoring.group_max_sessions), whether the platform asks a price floor at all (it asks none while it takes no commission; a missing \
			exchange rate or a floor that cannot be computed counts as \"a floor applies\": floorApplies is true and the price-floor read or \
			the creation answers 422 tutoring.fx_rate_missing or tutoring.price_floor_unreachable) and \
			mayTeachMinors (whether the tutor now passes the checks for minors; a yes or no, nothing about documents) and homeEnabled (M47d: \
				whether home tutorials are also on in the tutor's country, so a HOME class may be created)""")
	public record TeachingCapabilities(boolean enabled, String countryCode, String currencyCode, List<Integer> durations, int minLearners, int maxLearners,
			int maxSessions, boolean floorApplies, boolean mayTeachMinors, boolean homeEnabled) {
	}

	@Schema(name = "TutoringGroupPriceFloor", description = """
			The least price per learner and session for a group class of the given length, format and fewest learners, in minor units of the \
			tutor's currency (the same floor a class's creation is checked against). floorMinor is null while the platform takes no commission in \
			the country (applies=false: nothing is asked)""")
	public record PriceFloorView(boolean applies, Long floorMinor, String currencyCode, int minutes, int minLearners, MediaFormat mediaFormat) {
	}

	// --- views: the platform ---------------------------------------------------------------------------

	@Schema(name = "TutoringPlatformGroupEnrolment", description = """
			An enrolment for platform operations and finance: ids, money and states (no names); reference is the short readable code of the \
			enrolment (GRP-XXXX-XXXX) a family quotes. sessions (only in the single read of an enrolment, M47c) says per session what this \
			enrolment paid for it and what became of that share""")
	public record PlatformEnrolmentView(UUID id, EnrolmentStatus status, UUID bookedBy, UUID learnerId, long amountMinor, String currencyCode, int sessionsPaid,
			Integer commissionBps, UUID paymentId, Integer keptSessions, CancellationView cancellation, List<RefundView> refunds, Instant createdAt,
			UUID sectionId, String reference, List<PlatformEnrolmentSession> sessions) {
	}

	@Schema(name = "TutoringPlatformGroupEnrolmentSession", description = """
			One session as one enrolment paid for it (M47c): shareMinor is the enrolment's share of the session (amount ÷ sessions, the remainder \
			on the last); paid whether the enrolment still pays for it; refunded whether that share is owed back or was returned; released whether \
			the tutor's earning of it is in the available balance; disputeStatus OPEN or DECIDED when the family disputed it; refundable whether \
			finance may refund it now (it took place, the enrolment paid for it, it is not refunded and no dispute of it is open)""")
	public record PlatformEnrolmentSession(UUID sessionId, int seq, Instant startsAt, SessionStatus status, long shareMinor, boolean paid, boolean refunded,
			boolean released, String disputeStatus, boolean refundable) {
	}

	// --- disputes and refunds of held sessions (M47c) ---------------------------------------------------

	@Schema(name = "TutoringGroupDisputeOutcome", description = "COMPLETED (the tutor keeps the share: released after the hold) or REFUNDED (the family's share comes back)")
	public enum DisputeOutcome {

		COMPLETED, REFUNDED

	}

	@Schema(name = "TutoringGroupDisputeDecisionRequest", description = "How platform operations decide a family's dispute of a group session, with a reason code")
	public record GroupDisputeDecisionRequest(@NotNull(message = "validation.required") DisputeOutcome outcome,
			@NotNull(message = "validation.required") BookingModels.DisputeDecisionReason reasonCode) {
	}

	@Schema(name = "TutoringGroupSessionRefundRequest", description = """
			Platform finance refunds one or more held sessions of an enrolment after they were settled (goodwill, a service failure): the ids of \
			the sessions (each once) and a reason code. Each session's share comes back once; never more than was paid for them""")
	public record SessionRefundRequest(@NotNull(message = "validation.required") @Size(min = 1, max = 52, message = "validation.invalid") List<UUID> sessionIds,
			@NotNull(message = "validation.required") BookingModels.PlatformRefundReason reasonCode) {
	}

	@Schema(name = "TutoringPlatformGroupDispute", description = """
			A family's dispute of one enrolment's share of one held group session, for platform operations: ids, the session's number and start, \
			the share and currency, reason, status, outcome and decision reason; released says whether the tutor's earning of it was released \
			before (a refund then reverses it from the available balance). note (the family's words) only in the single read, gone after its \
			retention; reference is the enrolment's GRP-XXXX-XXXX""")
	public record PlatformGroupDisputeView(UUID id, UUID enrolmentId, UUID sessionId, UUID sectionId, UUID tutorId, UUID bookedBy, int sessionSeq,
			Instant sessionStartsAt, long shareMinor, String currencyCode, BookingModels.DisputeReason reasonCode, String note, String status, String outcome,
			String decisionReason, Instant openedAt, Instant decidedAt, boolean released, String reference) {

		@Override
		public String toString() {
			return "PlatformGroupDisputeView[id=" + this.id + ", reasonCode=" + this.reasonCode + ", note=redacted, status=" + this.status + "]";
		}

	}

	@Schema(name = "TutoringPlatformGroupSection", description = """
			A weekly time of a group class for platform operations: ids, the rhythm, money per session, seats, states and (in the single read) \
			the sessions and enrolments; tutorCancellations counts the weekly times the tutor cancelled; firstSessionAt is the first session's start \
			(null for a draft) and ageGroups the groups copied from the class when the time was published""")
	public record PlatformSectionView(UUID id, UUID classId, UUID tutorId, SectionStatus status, int dayOfWeek, LocalTime startTime, String timeZone,
			LocalDate firstSessionOn, int sessionCount, Instant enrolmentDeadline, Long pricePerSessionMinor, String currencyCode, String countryCode,
			Integer minLearners, Integer maxLearners, int seatsTaken, int confirmed, CancellationView cancellation, List<TutorSessionView> sessions,
			List<PlatformEnrolmentView> enrolments, Long tutorCancellations, Instant createdAt, Instant firstSessionAt, List<AgeGroup> ageGroups, DeliveryMode deliveryMode) {
	}

	// --- home places (M47d): requests, answers and the venue --------------------------------------------

	@Schema(name = "TutoringGroupPlaceCreateRequest", description = """
			Ask for a place in a HOME weekly time for one of the caller's learners. Nothing is paid or held: the tutor accepts or declines. A \
			child needs a class for children and a tutor who passes the checks for minors""")
	public record PlaceCreateRequest(@NotNull(message = "validation.required") UUID learnerId, @NotNull(message = "validation.required") UUID sectionId) {
	}

	@Schema(name = "TutoringGroupPlaceReasonRequest", description = """
			A reason code for declining, withdrawing or removing a place: the family's CHANGED_MIND, SCHEDULE_CONFLICT, FOUND_ANOTHER, OTHER; the \
			tutor's NOT_AVAILABLE, NOT_A_FIT, CLASS_FULL, OTHER (400 tutoring.group_place_reason_invalid otherwise)""")
	public record PlaceReasonRequest(@NotNull(message = "validation.required") PlaceReason reasonCode) {
	}

	@Schema(name = "TutoringGroupVenueRequest", description = """
			The venue of a HOME weekly time: where the tutor teaches (an address or a meeting place), 5 to 300 characters of plain text. It is sealed \
			before it is stored and read only on demand by the tutor and the families whose place was accepted""")
	public record VenueRequest(@NotNull(message = "validation.required") @Size(max = 1000, message = "validation.tooLong") String venue) {

		@Override
		public String toString() {
			return "VenueRequest[venue=redacted]";
		}

	}

	@Schema(name = "TutoringGroupPlaceRequested", description = "The answer of a new request for a place (ids and state only: it is kept by the idempotency store)")
	public record PlaceRequestedView(UUID id, PlaceStatus status, UUID learnerId, UUID sectionId, UUID classId, Instant answerBy) {
	}

	@Schema(name = "TutoringGroupPlaceSession", description = "A session of a HOME weekly time as the family sees it: number, start, end and state")
	public record PlaceSessionView(UUID id, int seq, Instant startsAt, Instant endsAt, SessionStatus status) {
	}

	@Schema(name = "TutoringGroupPlaceCapabilities", description = """
			What the family may do now: cancel (a request or an accepted place while the weekly time is not over) and read the venue (an accepted \
			place while the weekly time lives; the read is audited and never cached)""")
	public record PlaceCapabilities(boolean canCancel, boolean canReadVenue) {
	}

	@Schema(name = "TutoringGroupPlaceClosure", description = """
			Who ended a place (FAMILY, TUTOR, PLATFORM or SYSTEM), why (the reason code: a family's or a tutor's from the lists, EXPIRED for a request nobody \
			answered, or the cancellation reason of a time that was cancelled) and when""")
	public record PlaceClosure(String byRole, String reasonCode, Instant at) {
	}

	@Schema(name = "TutoringGroupPlace", description = """
			A place in a HOME weekly time as the requesting adult sees it: the learner (first name), the tutor, the class's title, the weekly time \
			with its sessions, the area (never the venue: it is read on demand), the informative price per session (null when the tutor gave none; paid \
			directly to the tutor, not through the platform), the state, the time the tutor must answer by and, once ended, why and by whom""")
	public record FamilyPlaceView(UUID id, PlaceStatus status, LearnerRef learner, TutorRef tutor, UUID classId, String classTitle, UUID sectionId,
			SectionStatus sectionStatus, int dayOfWeek, LocalTime startTime, String timeZone, int sessionCount, AreaView area, Long pricePerSessionMinor,
			String currencyCode, List<PlaceSessionView> sessions, Instant answerBy, PlaceClosure closure, PlaceCapabilities capabilities,
			List<AgeGroup> ageGroups, Instant createdAt) {
	}

	@Schema(name = "TutoringGroupPlaceRosterEntry", description = """
			One request or place of a HOME weekly time as the tutor sees it: first name, age band and grade only (never the adult, a contact or an \
			address), the state and, while waiting, the time to answer by""")
	public record PlaceRosterEntry(UUID placeId, String firstName, AgeBand ageBand, LearnerModels.LevelRef grade, String gradeLabel, PlaceStatus status,
			Instant answerBy, Instant requestedAt) {

		@Override
		public String toString() {
			return "PlaceRosterEntry[placeId=" + this.placeId + ", firstName=redacted, status=" + this.status + "]";
		}

	}

	@Schema(name = "TutoringGroupVenue", description = """
			The venue of a HOME weekly time, opened for one read: Cache-Control no-store, audited (ids and role only), never in a list, a log, an \
			event or a notification. readableUntil is when the read stops (shortly after the last session); the sealed text is erased when the \
			weekly time ends""")
	public record VenueView(UUID sectionId, String venue, Instant readableUntil) {

		@Override
		public String toString() {
			return "VenueView[sectionId=" + this.sectionId + ", venue=redacted]";
		}

	}

}
