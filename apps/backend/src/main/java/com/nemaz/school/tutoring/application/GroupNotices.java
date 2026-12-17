package com.nemaz.school.tutoring.application;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import com.nemaz.school.notifications.NotificationRequest;
import com.nemaz.school.notifications.NotificationService;
import com.nemaz.school.tutoring.application.GroupStore.Enrolment;
import com.nemaz.school.tutoring.application.GroupStore.Section;

import org.springframework.stereotype.Component;

/**
 * The notifications of group classes (docs section 9; types in {@code R__50_notification_types.sql}, texts in both bundles). The texts are
 * <b>generic</b>: never a child's name, a class title, a price, a tutor's name, a time or anything typed; the path carries an id only.
 * Each is sent once per recipient and source ({@link NotificationService#alreadyNotified}), so listeners and jobs that run again send
 * nothing new. A family's notices go to the booking adult, never to the child.
 */
@Component
class GroupNotices {

	static final String SOURCE_ENROLMENT = "tutoring_group_enrolment";

	static final String SOURCE_SECTION = "tutoring_group_section";

	static final String SOURCE_SESSION = "tutoring_group_session";

	static final String ENROLMENT_CONFIRMED = "TUTORING_GROUP_ENROLMENT_CONFIRMED";

	static final String NEW_ENROLMENT = "TUTORING_GROUP_NEW_ENROLMENT";

	static final String MIN_REACHED = "TUTORING_GROUP_MIN_REACHED";

	static final String FULL = "TUTORING_GROUP_FULL";

	static final String BELOW_MINIMUM = "TUTORING_GROUP_BELOW_MINIMUM";

	static final String SECTION_CANCELLED = "TUTORING_GROUP_SECTION_CANCELLED";

	static final String ENROLMENT_CANCELLED = "TUTORING_GROUP_ENROLMENT_CANCELLED";

	static final String SESSION_REMINDER = "TUTORING_GROUP_SESSION_REMINDER";

	static final String SESSION_REFUNDED = "TUTORING_GROUP_SESSION_REFUNDED";

	static final String SESSION_DISPUTED = "TUTORING_GROUP_SESSION_DISPUTED";

	static final String DISPUTE_DECIDED = "TUTORING_GROUP_DISPUTE_DECIDED";

	static final String EARNING_REVERSED = "TUTORING_GROUP_EARNING_REVERSED";

	static final String SOURCE_DISPUTE = "tutoring_dispute";

	static final String SOURCE_CLASS = "tutoring_group_class";

	/** A reviewer decided on a class (D67): to the tutor; generic, never the decision, the reason, the words or who decided. */
	static final String CLASS_REVIEWED = "TUTORING_GROUP_CLASS_REVIEWED";

	// --- home places (M47d): generic texts, never a name, an area, a venue or a reason ----------------------------------------

	static final String SOURCE_PLACE = "tutoring_group_place";

	static final String PLACE_REQUESTED = "TUTORING_GROUP_PLACE_REQUESTED";

	static final String PLACE_ACCEPTED = "TUTORING_GROUP_PLACE_ACCEPTED";

	static final String PLACE_DECLINED = "TUTORING_GROUP_PLACE_DECLINED";

	static final String PLACE_ENDED = "TUTORING_GROUP_PLACE_ENDED";

	static final String VENUE_CHANGED = "TUTORING_GROUP_VENUE_CHANGED";

	private final NotificationService notifications;

	GroupNotices(NotificationService notifications) {
		this.notifications = notifications;
	}

	static String familyPath(UUID enrolmentId) {
		return "/tutoring/group-enrolments/" + enrolmentId;
	}

	static String placePath(UUID placeId) {
		return "/tutoring/group-places/" + placeId;
	}

	static String tutorPath(UUID sectionId) {
		return "/tutoring/teaching/group-sections/" + sectionId;
	}

	/** Sends once per recipient, type and source; true when it was new. */
	private boolean send(String type, UUID recipient, String path, String sourceType, UUID sourceId) {
		if (recipient == null || this.notifications.alreadyNotified(recipient, type, sourceType, sourceId)) {
			return false;
		}
		this.notifications.notify(NotificationRequest.to(type, recipient).path(path).source(sourceType, sourceId).build());
		return true;
	}

	void confirmed(Enrolment e) {
		send(ENROLMENT_CONFIRMED, e.bookedBy(), familyPath(e.id()), SOURCE_ENROLMENT, e.id());
		send(NEW_ENROLMENT, e.tutorId(), tutorPath(e.sectionId()), SOURCE_ENROLMENT, e.id());
	}

	void paymentFailed(Enrolment e, UUID paymentId) {
		send(LessonNotices.PAYMENT_FAILED, e.bookedBy(), familyPath(e.id()), "payment", paymentId);
	}

	void minReached(Section s) {
		send(MIN_REACHED, s.tutorId(), tutorPath(s.id()), SOURCE_SECTION, s.id());
	}

	void full(Section s) {
		send(FULL, s.tutorId(), tutorPath(s.id()), SOURCE_SECTION, s.id());
	}

	void belowMinimum(Section s) {
		send(BELOW_MINIMUM, s.tutorId(), tutorPath(s.id()), SOURCE_SECTION, s.id());
	}

	/** The section was cancelled: to the tutor unless they did it. */
	void sectionCancelledToTutor(Section s, UUID actor) {
		if (!Objects.equals(actor, s.tutorId())) {
			send(SECTION_CANCELLED, s.tutorId(), tutorPath(s.id()), SOURCE_SECTION, s.id());
		}
	}

	/** The family of an enrolment of a cancelled section. */
	void sectionCancelledToFamily(Enrolment e) {
		send(SECTION_CANCELLED, e.bookedBy(), familyPath(e.id()), SOURCE_ENROLMENT, e.id());
	}

	/** One enrolment was cancelled: to the side that did not cancel it (both when the platform did). */
	void enrolmentCancelled(Enrolment e, UUID actor) {
		if (!Objects.equals(actor, e.bookedBy())) {
			send(ENROLMENT_CANCELLED, e.bookedBy(), familyPath(e.id()), SOURCE_ENROLMENT, e.id());
		}
		if (!Objects.equals(actor, e.tutorId())) {
			send(ENROLMENT_CANCELLED, e.tutorId(), tutorPath(e.sectionId()), SOURCE_ENROLMENT, e.id());
		}
	}

	/** A session the tutor missed was refunded: to the family (one notice per enrolment and session). */
	void sessionRefunded(Enrolment e, UUID sessionId) {
		send(SESSION_REFUNDED, e.bookedBy(), familyPath(e.id()), SOURCE_SESSION, LessonNotices.sourceOf(sessionId, "refunded-" + e.id()));
	}

	void refundRecorded(UUID payerId, UUID enrolmentId, UUID refundId) {
		send(LessonNotices.REFUND_RECORDED, payerId, familyPath(enrolmentId), "tutoring_refund", refundId);
	}

	/** A reminder of a session to one person (the tutor or a family); true when it was new. */
	boolean reminder(UUID person, String path, UUID sessionId, String kind) {
		return send(SESSION_REMINDER, person, path, SOURCE_SESSION, LessonNotices.sourceOf(sessionId, "reminder-" + kind));
	}

	/** A reviewer decided on one group class (D67): to the tutor, once per decision; the text says only that there is a result to read. */
	void classReviewed(UUID tutorId, UUID classId, Instant at) {
		send(CLASS_REVIEWED, tutorId, "/tutoring/teaching/group-classes/" + classId, SOURCE_CLASS, LessonNotices.sourceOf(classId, "review-" + at.toEpochMilli()));
	}

	/** A family disputed its share of a held session (M47c): to the tutor, once per dispute; never who, why or the note. */
	void sessionDisputed(UUID tutorId, UUID sectionId, UUID disputeId) {
		send(SESSION_DISPUTED, tutorId, tutorPath(sectionId), SOURCE_DISPUTE, disputeId);
	}

	/** Operations decided a dispute (M47c): to the booking adult and the tutor, once each; never the outcome or the note in the text. */
	void disputeDecided(Enrolment e, UUID disputeId) {
		send(DISPUTE_DECIDED, e.bookedBy(), familyPath(e.id()), SOURCE_DISPUTE, disputeId);
		send(DISPUTE_DECIDED, e.tutorId(), tutorPath(e.sectionId()), SOURCE_DISPUTE, disputeId);
	}

	/** Finance refunded held sessions of an enrolment (M47c): to the tutor, once per refund decision (its batch). */
	void earningReversed(UUID tutorId, UUID batchId) {
		send(EARNING_REVERSED, tutorId, "/tutoring/wallet", "tutoring_refund_batch", batchId);
	}

	/** A family asked for a place: to the tutor, once per request. */
	void placeRequested(GroupPlaceStore.Place p) {
		send(PLACE_REQUESTED, p.tutorId(), tutorPath(p.sectionId()), SOURCE_PLACE, p.id());
	}

	/** The tutor accepted a place: to the requesting adult. */
	void placeAccepted(GroupPlaceStore.Place p) {
		send(PLACE_ACCEPTED, p.requestedBy(), placePath(p.id()), SOURCE_PLACE, p.id());
	}

	/** The tutor declined a request: to the requesting adult. */
	void placeDeclined(GroupPlaceStore.Place p) {
		send(PLACE_DECLINED, p.requestedBy(), placePath(p.id()), SOURCE_PLACE, p.id());
	}

	/** A request or place ended: to the side that did not end it (both when the platform did); never who or why. */
	void placeEnded(GroupPlaceStore.Place p, UUID actor) {
		if (!Objects.equals(actor, p.requestedBy())) {
			send(PLACE_ENDED, p.requestedBy(), placePath(p.id()), SOURCE_PLACE, p.id());
		}
		if (!Objects.equals(actor, p.tutorId())) {
			send(PLACE_ENDED, p.tutorId(), tutorPath(p.sectionId()), SOURCE_PLACE, p.id());
		}
	}

	/** The venue of a weekly time changed after it was given: to the adult of an accepted place, once per change (never the venue). */
	void venueChanged(GroupPlaceStore.Place p, Instant changedAt) {
		send(VENUE_CHANGED, p.requestedBy(), placePath(p.id()), SOURCE_PLACE, LessonNotices.sourceOf(p.id(), "venue-" + changedAt.toEpochMilli()));
	}

	/** The earnings of a session were released: once per session. */
	void released(UUID tutorId, UUID sessionId) {
		send(LessonNotices.RELEASED, tutorId, "/tutoring/wallet", SOURCE_SESSION, LessonNotices.sourceOf(sessionId, "released"));
	}

}
