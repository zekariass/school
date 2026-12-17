package com.nemaz.school.tutoring.application;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.identity.AdultConfirmation;
import com.nemaz.school.moderation.ModerationTarget;
import com.nemaz.school.moderation.ReportTarget;
import com.nemaz.school.moderation.ReviewContent;
import com.nemaz.school.moderation.TargetRef;
import com.nemaz.school.moderation.TargetTypes;
import com.nemaz.school.tutoring.application.BookingStore.Booking;
import com.nemaz.school.tutoring.application.LearnerModels.LearnerView;
import com.nemaz.school.tutors.TutorContacts;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The tutoring side of the moderation SPIs for one <b>lesson</b> (M46b, {@code TUTORING_LESSON}, Safeguarding_Rules S1.1): a paid booking
 * is reportable by the two people who took part, the booking adult and the tutor (a student's or managed account never; a hold nobody paid
 * is not a lesson), whichever state it is in now. The target has no school, so its case goes to the PLATFORM moderation queue; the person
 * the report is about is the other party (the tutor when the booking adult reports, the booking adult when the tutor does), who is kept
 * out of the case.
 *
 * <p>
 * <b>A lesson has no content to take down</b>: the lesson happened in a live room and nothing of it is stored (no recording, no chat),
 * and the booking is an accounting record that stays. So there is no HIDE or REMOVE ({@link #takeDown} and {@link #restore} answer 400
 * {@code moderation.decision_not_applicable}); a case about a lesson is decided with NO_ACTION, WARN_USER, SUSPEND_USER or ESCALATE, and the
 * tutor's listing is suspended through the person (the {@code TUTOR_PROFILE} path), not through this target. {@link #hold} has nothing to
 * mark: the booking and its ledger rows are never deleted by a person (erasure refuses while a case names the person).
 *
 * <p>
 * The case-bound read shows facts only: the reference, state, times and zone, length and format, the two parties' role labels and ids, the
 * tutor's public name and the learner's <b>first name</b> (never an age, grade, school, contact or the booking adult's name). Nothing of
 * it is copied into an event, a log or an audit row by this class.
 */
@Component
class LessonModeration implements ReportTarget, ModerationTarget {

	private static final Set<String> TYPES = Set.of(TargetTypes.TUTORING_LESSON);

	private final BookingStore store;

	private final AdultConfirmation adults;

	private final LearnerService learners;

	private final TutorContacts tutors;

	LessonModeration(BookingStore store, AdultConfirmation adults, LearnerService learners, TutorContacts tutors) {
		this.store = store;
		this.adults = adults;
		this.learners = learners;
		this.tutors = tutors;
	}

	@Override
	public Set<String> targetTypes() {
		return TYPES;
	}

	private static TargetRef ref(Booking b, UUID subject) {
		return new TargetRef(TargetTypes.TUTORING_LESSON, b.id(), null, subject);
	}

	/** A lesson somebody paid for (the tutor's lessons are the paid ones, and so are the booking adult's for this purpose). */
	private Optional<Booking> lesson(UUID id) {
		return this.store.find(id, false).filter((b) -> b.confirmedAt() != null);
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<TargetRef> resolveFor(CurrentUser reporter, String targetType, UUID targetId) {
		if (targetId == null || this.adults.isChildAccount(reporter.userId())) {
			return Optional.empty();
		}
		return lesson(targetId).flatMap((b) -> {
			if (reporter.userId().equals(b.bookedBy())) {
				return Optional.of(ref(b, b.tutorId()));
			}
			if (reporter.userId().equals(b.tutorId())) {
				return Optional.of(ref(b, b.bookedBy()));
			}
			return Optional.empty();
		});
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<TargetRef> describe(String targetType, UUID targetId) {
		return lesson(targetId).map((b) -> ref(b, b.tutorId()));
	}

	@Override
	public void hold(String targetType, UUID targetId, UUID caseId) {
		// nothing to mark: a booking is never deleted by a person and a lesson stores no content
	}

	@Override
	public void takeDown(String targetType, UUID targetId, UUID caseId, UUID actorId, boolean removal) {
		throw ApiException.badRequest("moderation.decision_not_applicable");
	}

	@Override
	public void restore(String targetType, UUID targetId, UUID caseId, UUID actorId) {
		throw ApiException.badRequest("moderation.decision_not_applicable");
	}

	@Override
	@Transactional(readOnly = true)
	public ReviewContent read(String targetType, UUID targetId) {
		List<ReviewContent.Item> items = lesson(targetId).map((b) -> {
			String learner = (b.bookedBy() == null) ? null
					: this.learners.usable(b.bookedBy(), b.learnerId()).map(LearnerView::firstName).orElse(null);
			StringBuilder text = new StringBuilder();
			text.append("reference=").append(LessonReferences.booking(b.id())).append('\n');
			text.append("status=").append(b.status()).append('\n');
			text.append("startsAt=").append(b.startsAt()).append('\n');
			text.append("endsAt=").append(b.endsAt()).append('\n');
			text.append("timeZone=").append(b.timeZone()).append('\n');
			text.append("minutes=").append(b.durationMinutes()).append('\n');
			text.append("format=").append(b.mediaFormat()).append('\n');
			text.append("TUTOR=").append(b.tutorId()).append(" (").append(this.tutors.displayName(b.tutorId())).append(")\n");
			text.append("BOOKING_ADULT=").append(b.bookedBy()).append('\n');
			text.append("learnerFirstName=").append((learner == null) ? "" : learner);
			Instant created = b.createdAt();
			return new ReviewContent.Item(TargetTypes.TUTORING_LESSON, b.id(), b.tutorId(), "TUTOR", text.toString(), b.status().name(), List.of(), created, true);
		}).stream().toList();
		return ReviewContent.text(items);
	}

}
