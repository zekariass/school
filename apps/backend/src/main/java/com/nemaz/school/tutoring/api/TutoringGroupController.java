package com.nemaz.school.tutoring.api;

import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.tutoring.application.BookingModels.DisputeRequest;
import com.nemaz.school.tutoring.application.BookingModels.FamilyCancelRequest;
import com.nemaz.school.tutoring.application.GroupDisputes;
import com.nemaz.school.tutoring.application.BookingModels.TutorCancelRequest;
import com.nemaz.school.tutoring.application.BookingModels.JoinRequest;
import com.nemaz.school.tutoring.application.BookingModels.JoinTicketView;
import com.nemaz.school.tutoring.application.GroupClassService;
import com.nemaz.school.tutoring.application.GroupDirectoryService;
import com.nemaz.school.tutoring.application.GroupEnrolmentService;
import com.nemaz.school.tutoring.application.GroupModels.AgeGroup;
import com.nemaz.school.tutoring.application.GroupModels.ClassCreateRequest;
import com.nemaz.school.tutoring.application.GroupModels.ClassDetail;
import com.nemaz.school.tutoring.application.GroupModels.ClassPage;
import com.nemaz.school.tutoring.application.GroupModels.ClassUpdateRequest;
import com.nemaz.school.tutoring.application.GroupModels.EnrolmentCreateRequest;
import com.nemaz.school.tutoring.application.GroupModels.EnrolmentHeldView;
import com.nemaz.school.tutoring.application.GroupModels.FamilyEnrolmentView;
import com.nemaz.school.tutoring.application.GroupModels.GroupReceiptView;
import com.nemaz.school.tutoring.application.GroupModels.PriceFloorView;
import com.nemaz.school.tutoring.application.GroupModels.TeachingCapabilities;
import com.nemaz.school.tutoring.application.GroupModels.MediaFormat;
import com.nemaz.school.tutoring.application.GroupModels.SectionCreateRequest;
import com.nemaz.school.tutoring.application.GroupModels.SectionUpdateRequest;
import com.nemaz.school.tutoring.application.GroupModels.TutorClassView;
import com.nemaz.school.tutoring.application.GroupModels.TutorSectionView;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Group classes (M47): the tutor's classes and weekly times ({@code /tutoring/teaching/...}), the classes families find
 * ({@code /tutoring/group-classes}), the family's enrolments ({@code /tutoring/group-enrolments}) and joining a session
 * ({@code /tutoring/group-sessions/{id}/join}). A student's or managed account is 404 {@code tutoring.not_found} everywhere; anything the
 * caller is not part of is 404.
 */
@RestController
@RequestMapping("/api/v1/tutoring")
@Tag(name = "tutoring")
public class TutoringGroupController {

	private final GroupClassService classes;

	private final GroupDirectoryService directory;

	private final GroupEnrolmentService enrolments;

	private final GroupDisputes disputes;

	TutoringGroupController(GroupClassService classes, GroupDirectoryService directory, GroupEnrolmentService enrolments, GroupDisputes disputes) {
		this.classes = classes;
		this.directory = directory;
		this.enrolments = enrolments;
		this.disputes = disputes;
	}

	// --- the tutor -----------------------------------------------------------------------------------

	@GetMapping("/teaching/group-capabilities")
	@Operation(operationId = "getMyTutoringGroupTeachingCapabilities", summary = """
			What the caller may set for a group class now: whether group classes are on in their country, the session lengths, the fewest and most \
			learners, the most sessions of a weekly time, whether a price floor is asked and whether they pass the checks for minors (a yes or no). \
			Answers even while group classes are off (enabled=false). 404 tutor.profile_not_found without a tutor profile""")
	public TeachingCapabilities teachingCapabilities() {
		return this.classes.capabilities(CurrentUser.require());
	}

	@GetMapping("/teaching/price-floor")
	@Operation(operationId = "getMyTutoringGroupPriceFloor", summary = """
			The least price per learner and session for a group class of the given length, media format and fewest learners (the floor a class's \
			creation is checked against; floorMinor is null while the platform takes no commission). 400 tutoring.duration_invalid, \
			tutoring.group_seats_invalid; 422 tutoring.fx_rate_missing; 404 tutor.profile_not_found without a tutor profile""")
	public PriceFloorView priceFloor(@RequestParam int minutes, @RequestParam(defaultValue = "1") int minLearners,
			@RequestParam(defaultValue = "VIDEO") MediaFormat mediaFormat) {
		return this.classes.priceFloor(CurrentUser.require(), minutes, minLearners, mediaFormat);
	}

	@GetMapping("/teaching/group-classes")
	@Operation(operationId = "listMyTutoringGroupClasses", summary = "The caller's group classes with their weekly times (newest first). 404 tutor.profile_not_found without a tutor profile")
	public List<TutorClassView> myClasses() {
		return this.classes.mine(CurrentUser.require());
	}

	@PostMapping("/teaching/group-classes")
	@Idempotent
	@ResponseStatus(HttpStatus.CREATED)
	@Operation(operationId = "createTutoringGroupClass", summary = """
			A new group class (DRAFT). 400 tutoring.group_class_invalid (title, description, subject), tutoring.duration_invalid, \
			tutoring.group_seats_invalid; 422 tutoring.price_below_floor (with floorMinor), tutoring.fx_rate_missing; 403 \
			tutoring.group_classes_disabled; 409 media.scan_pending for an image not ready. Idempotent by Idempotency-Key""")
	public TutorClassView createClass(@Valid @RequestBody ClassCreateRequest request) {
		return this.classes.create(CurrentUser.require(), request);
	}

	@GetMapping("/teaching/group-classes/{classId}")
	@Operation(operationId = "getMyTutoringGroupClass", summary = "One of the caller's group classes. 404 tutoring.group_class_not_found for anybody else's")
	public TutorClassView myClass(@PathVariable UUID classId) {
		return this.classes.get(CurrentUser.require(), classId);
	}

	@PatchMapping("/teaching/group-classes/{classId}")
	@Operation(operationId = "updateTutoringGroupClass", summary = """
			Change a group class. A new title, description or image sends a submitted or published class (and a listed listing) back to the \
			review; numbers apply to weekly times published afterwards. 409 tutoring.invalid_state for an archived class""")
	public TutorClassView updateClass(@PathVariable UUID classId, @Valid @RequestBody ClassUpdateRequest request) {
		return this.classes.update(CurrentUser.require(), classId, request);
	}

	@PostMapping("/teaching/group-classes/{classId}/submit")
	@Operation(operationId = "submitTutoringGroupClass", summary = """
			Submit a DRAFT class for review (D67): its title, description and image wait for a reviewer's decision on this class and families do \
			not find it until then; the tutor's listing is not touched. 409 tutoring.invalid_state""")
	public TutorClassView submitClass(@PathVariable UUID classId) {
		return this.classes.submit(CurrentUser.require(), classId);
	}

	@PostMapping("/teaching/group-classes/{classId}/archive")
	@Operation(operationId = "archiveTutoringGroupClass", summary = """
			Archive a class (no new weekly times, out of the search). 409 tutoring.group_class_has_sections while a weekly time is published and \
			not over""")
	public TutorClassView archiveClass(@PathVariable UUID classId) {
		return this.classes.archive(CurrentUser.require(), classId);
	}

	@PostMapping("/teaching/group-classes/{classId}/sections")
	@Idempotent
	@ResponseStatus(HttpStatus.CREATED)
	@Operation(operationId = "createTutoringGroupSection", summary = """
			A new weekly time of a class (DRAFT). 400 tutoring.group_section_invalid (the day must match the first date, the first session ahead, \
			at most tutoring.group_max_sessions sessions), tutoring.group_deadline_invalid. Idempotent by Idempotency-Key""")
	public TutorSectionView createSection(@PathVariable UUID classId, @Valid @RequestBody SectionCreateRequest request) {
		return this.classes.createSection(CurrentUser.require(), classId, request);
	}

	@GetMapping("/teaching/group-sections/{sectionId}")
	@Operation(operationId = "getMyTutoringGroupSection", summary = """
			One of the caller's weekly times: sessions (with attendance and join), places and the roster (learners by first name, age band and \
			grade with the enrolment's status only). 404 tutoring.group_section_not_found for anybody else's""")
	public TutorSectionView mySection(@PathVariable UUID sectionId) {
		return this.classes.getSection(CurrentUser.require(), sectionId);
	}

	@PatchMapping("/teaching/group-sections/{sectionId}")
	@Operation(operationId = "updateTutoringGroupSection", summary = """
			Change a DRAFT weekly time, or move a published one's enrolment deadline later, once, before it passed and never after the first \
			session (409 tutoring.group_deadline_not_movable)""")
	public TutorSectionView updateSection(@PathVariable UUID sectionId, @Valid @RequestBody SectionUpdateRequest request) {
		return this.classes.updateSection(CurrentUser.require(), sectionId, request);
	}

	@PostMapping("/teaching/group-sections/{sectionId}/publish")
	@Operation(operationId = "publishTutoringGroupSection", summary = """
			Publish a DRAFT weekly time: the class's price, length and seats are copied, the sessions written and the tutor's time taken for each. \
			409 tutoring.group_class_not_published, tutoring.slot_taken (a session overlaps the tutor's lessons or another weekly time)""")
	public TutorSectionView publishSection(@PathVariable UUID sectionId) {
		return this.classes.publishSection(CurrentUser.require(), sectionId);
	}

	@PostMapping("/teaching/group-sections/{sectionId}/cancel")
	@Operation(operationId = "cancelTutoringGroupSection", summary = """
			The tutor cancels a published weekly time with a tutor's reason code: every family is refunded the sessions that have not started \
			(returned by platform finance), counted on the tutor. 409 tutoring.invalid_state when nothing is left to start""")
	public TutorSectionView cancelSection(@PathVariable UUID sectionId, @Valid @RequestBody TutorCancelRequest request) {
		return this.classes.cancelSection(CurrentUser.require(), sectionId, request.reason());
	}

	// --- families: finding classes --------------------------------------------------------------------

	@GetMapping("/group-classes")
	@Operation(operationId = "searchTutoringGroupClasses", summary = """
			Group classes of the caller's country that take enrolments now (verified adults; 403 tutoring.disabled, \
			tutoring.group_classes_disabled, tutoring.not_available): words on the title and subject, subject and level of the curriculum, age \
			group, price per session (minor units), delivery (ONLINE), media format, tutor, ISO day and a start-time window in the class's zone, \
			places available. At most 20 a page, no total, ordered without money (relevance, then a daily rotation). 429 tutoring.rate_limited""")
	public ClassPage search(@RequestParam(required = false) String q, @RequestParam(required = false) UUID subjectId,
			@RequestParam(required = false) UUID levelId, @RequestParam(required = false) AgeGroup ageGroup, @RequestParam(required = false) Long minPrice,
			@RequestParam(required = false) Long maxPrice, @RequestParam(required = false) String deliveryMode,
			@RequestParam(required = false) MediaFormat mediaFormat, @RequestParam(required = false) UUID tutorId, @RequestParam(required = false) Integer day,
			@RequestParam(required = false) LocalTime timeFrom, @RequestParam(required = false) LocalTime timeTo,
			@RequestParam(required = false) Boolean seatsAvailable, @RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.directory.search(CurrentUser.require(), new GroupDirectoryService.SearchQuery(q, subjectId, levelId, ageGroup, minPrice, maxPrice, deliveryMode,
				mediaFormat, tutorId, day, timeFrom, timeTo, seatsAvailable, cursor, limit));
	}

	@GetMapping("/group-classes/{classId}")
	@Operation(operationId = "getTutoringGroupClass", summary = """
			One group class that takes enrolments now, with its weekly times (places left, price per session and in total). 404 \
			tutoring.group_class_not_found for any other""")
	public ClassDetail getClass(@PathVariable UUID classId) {
		return this.directory.get(CurrentUser.require(), classId);
	}

	// --- families: enrolments -------------------------------------------------------------------------

	@PostMapping("/group-enrolments")
	@Idempotent
	@ResponseStatus(HttpStatus.CREATED)
	@Operation(operationId = "createTutoringGroupEnrolment", summary = """
			Hold a place in a weekly time for one of the caller's learners while they pay the whole time (tutoring.hold_minutes). 409 \
			tutoring.family_notice_required, tutoring.section_full, tutoring.enrolment_closed, tutoring.learner_busy, tutoring.already_enrolled, \
			tutoring.too_many_holds, tutoring.payments_disabled; 422 tutoring.learner_not_eligible; 404 tutoring.group_section_not_found, \
			tutoring.learner_not_found. Then pay with POST /payments {payableType: GROUP_ENROLMENT, payableId}. Idempotent by Idempotency-Key""")
	public EnrolmentHeldView enrol(@Valid @RequestBody EnrolmentCreateRequest request) {
		return this.enrolments.hold(CurrentUser.require(), request);
	}

	@GetMapping("/group-enrolments")
	@Operation(operationId = "listTutoringGroupEnrolments", summary = "The caller's enrolments: scope UPCOMING (held or paid) or PAST; newest first, keyset paging")
	public CursorPage<FamilyEnrolmentView> listEnrolments(@RequestParam(defaultValue = "UPCOMING") TutoringBookingController.Scope scope,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.enrolments.list(CurrentUser.require(), scope == TutoringBookingController.Scope.UPCOMING, cursor, limit);
	}

	@GetMapping("/group-enrolments/{enrolmentId}")
	@Operation(operationId = "getTutoringGroupEnrolment", summary = "One of the caller's enrolments with its sessions. 404 tutoring.group_enrolment_not_found for anybody else's")
	public FamilyEnrolmentView getEnrolment(@PathVariable UUID enrolmentId) {
		return this.enrolments.get(CurrentUser.require(), enrolmentId);
	}

	@GetMapping("/group-enrolments/{enrolmentId}/receipt")
	@Operation(operationId = "getTutoringGroupEnrolmentReceipt", summary = """
			The receipt of an enrolment the caller paid: the class, the weekly time, the amount, when it was paid and the provider's code and \
			reference. Only the booking adult reads it; 404 tutoring.group_enrolment_not_found for anybody else's enrolment and \
			tutoring.receipt_not_found while nothing was paid (a hold, a hold that ran out)""")
	public GroupReceiptView enrolmentReceipt(@PathVariable UUID enrolmentId) {
		return this.enrolments.receipt(CurrentUser.require(), enrolmentId);
	}

	@PostMapping("/group-enrolments/{enrolmentId}/cancel")
	@Operation(operationId = "cancelTutoringGroupEnrolment", summary = """
			The booking adult cancels a paid enrolment with a family's reason code: the sessions starting at least tutoring.cancel_free_hours \
			later are refunded, the earlier ones stay paid. 409 tutoring.cancel_window_passed when nothing would come back""")
	public FamilyEnrolmentView cancelEnrolment(@PathVariable UUID enrolmentId, @Valid @RequestBody FamilyCancelRequest request) {
		return this.enrolments.cancel(CurrentUser.require(), enrolmentId, request.reason());
	}

	@PostMapping("/group-enrolments/{enrolmentId}/sessions/{sessionId}/dispute")
	@Operation(operationId = "disputeTutoringGroupSession", summary = """
			The booking adult reports a problem with one held session of their enrolment (M47c): a reason code and, optionally, a note of at most \
			1,000 characters read by platform operations only. Only a session that took place (COMPLETED) and that the enrolment paid for, not \
			refunded, once per enrolment and session, until the session's disputeUntil (the earnings hold after it was settled) and while its \
			earning was not released; the share is not released while the dispute is open. 409 tutoring.group_session_not_disputable, \
			tutoring.group_session_already_disputed, tutoring.group_dispute_window_passed; 404 tutoring.group_enrolment_not_found, \
			tutoring.group_session_not_found. Not idempotent (a repeat is 409)""")
	public FamilyEnrolmentView disputeSession(@PathVariable UUID enrolmentId, @PathVariable UUID sessionId, @Valid @RequestBody DisputeRequest request) {
		return this.disputes.dispute(CurrentUser.require(), enrolmentId, sessionId, request);
	}

	// --- joining a session --------------------------------------------------------------------------------

	@PostMapping("/group-sessions/{sessionId}/join")
	@Operation(operationId = "joinTutoringGroupSession", summary = """
			A seat in a group session's classroom: the tutor as host, the booking adult of an enrolment that paid for the session as the learner \
			seat (named with the learners' first names) or, with observe=true, as an observer. From classroom.join_opens_minutes before the \
			start to the end; 409 tutoring.not_joinable, tutoring.learner_unavailable; 404 tutoring.group_session_not_found. The token is a \
			credential: Cache-Control no-store, never stored. Not idempotent""")
	public ResponseEntity<JoinTicketView> join(@PathVariable UUID sessionId, @RequestBody(required = false) JoinRequest request) {
		boolean observe = request != null && Boolean.TRUE.equals(request.observe());
		JoinTicketView ticket = this.enrolments.join(CurrentUser.require(), sessionId, observe);
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ticket);
	}

}
