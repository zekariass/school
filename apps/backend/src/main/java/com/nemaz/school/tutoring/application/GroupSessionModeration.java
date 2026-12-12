package com.nemaz.school.tutoring.application;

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
import com.nemaz.school.tutoring.application.GroupModels.EnrolmentStatus;
import com.nemaz.school.tutoring.application.GroupStore.Enrolment;
import com.nemaz.school.tutoring.application.GroupStore.Section;
import com.nemaz.school.tutoring.application.GroupStore.Session;
import com.nemaz.school.tutors.TutorContacts;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The tutoring side of the moderation SPIs for one <b>session of a group class</b> (M47b, {@code TUTORING_GROUP_SESSION},
 * Safeguarding_Rules S1.1), the twin of {@link LessonModeration}: a session of a published weekly time is reportable by the tutor and by a
 * booking adult whose enrolment <b>paid for that session</b> (a confirmed, completed or kept place: {@link Enrolment#pays}), whichever state
 * the session is in now; never by a student's or managed account, by a family without a paid place, by another tutor or by the platform's
 * people. The target has no school, so its case goes to the PLATFORM queue.
 *
 * <p>
 * <b>One open case per session</b> (the moderation module keys an open case by target and school), whoever reports: the other families'
 * and the tutor's later reports join it. The person the report is about is the tutor when a family reports first. When the tutor reports
 * first the case starts with <b>no subject</b> (a session has several families and the case never names one of them: a conduct finding
 * about a family is taken through the person's own account, not through this target), and the <b>first family report that follows sets
 * the tutor as the subject</b> ({@code ReportService.create}), so the tutor cannot shield themself by reporting first: WARN_USER works and
 * the case counts as a standing case with the tutor as subject. The tutor's own report stays in the case as evidence, but the tutor is
 * never sent "reviewed" about a case in which they are the subject ({@code CaseService.closeReports}). Until a family reports, a
 * subject-less case can be decided with NO_ACTION, ESCALATE and the like; WARN_USER and SUSPEND_USER need a subject.
 *
 * <p>
 * <b>A session has no content to take down</b>: the lesson happened in a live room and nothing of it is stored, and the enrolment is an
 * accounting record that stays. So there is no HIDE or REMOVE ({@link #takeDown} and {@link #restore} answer 400
 * {@code moderation.decision_not_applicable}); {@link #hold} has nothing to mark.
 *
 * <p>
 * <b>A session of a HOME weekly time</b> (M47d, no money) is reportable by the tutor and by the adult of an ACCEPTED (or completed) place in
 * that weekly time (and, after the place ended, for the sessions that started before it ended), with the same facts-only read (the delivery HOME and the number of accepted places instead of the format and the paid
 * places; never the venue, the area of a family, a learner or another family).
 *
 * <p>
 * The case-bound read shows facts only: the session's reference, status, number, times and zone, length and format, the weekly time's
 * status, how many places are paid, and the tutor's id, public name and role label. <b>Never</b> a family, a learner (not even a first
 * name: the reader does not know which family reported, and other families' children are never shown), an age, a grade or a contact.
 * Nothing of it is copied into an event, a log or an audit row by this class.
 */
@Component
class GroupSessionModeration implements ReportTarget, ModerationTarget {

	private static final Set<String> TYPES = Set.of(TargetTypes.TUTORING_GROUP_SESSION);

	private final GroupStore store;

	private final AdultConfirmation adults;

	private final TutorContacts tutors;

	private final GroupPlaceStore places;

	GroupSessionModeration(GroupStore store, GroupPlaceStore places, AdultConfirmation adults, TutorContacts tutors) {
		this.places = places;
		this.store = store;
		this.adults = adults;
		this.tutors = tutors;
	}

	@Override
	public Set<String> targetTypes() {
		return TYPES;
	}

	private static TargetRef ref(Session session, UUID subject) {
		return new TargetRef(TargetTypes.TUTORING_GROUP_SESSION, session.id(), null, subject);
	}

	/** A session of a weekly time that was published (its sessions exist only then). */
	private Optional<Session> session(UUID id) {
		return this.store.findSession(id, false);
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<TargetRef> resolveFor(CurrentUser reporter, String targetType, UUID targetId) {
		if (targetId == null || this.adults.isChildAccount(reporter.userId())) {
			return Optional.empty();
		}
		return session(targetId).flatMap((session) -> {
			Section section = this.store.findSection(session.sectionId(), false).orElse(null);
			if (section == null) {
				return Optional.empty();
			}
			if (reporter.userId().equals(section.tutorId())) {
				// several families share the session: the case names none of them
				return Optional.of(ref(session, null));
			}
			if (section.home()) {
				// M47d: a session at a place is reportable by the adult of an ACCEPTED (or completed) place in that weekly time; no money exists
				// an ended place (CANCELLED after it was accepted) still reports the sessions that started before it ended
				boolean placed = this.places.of(section.id(), GroupModels.PlaceStatus.ACCEPTED, GroupModels.PlaceStatus.COMPLETED, GroupModels.PlaceStatus.CANCELLED)
					.stream()
					.filter((p) -> reporter.userId().equals(p.requestedBy()))
					.anyMatch((p) -> p.status() != GroupModels.PlaceStatus.CANCELLED
							|| (p.acceptedAt() != null && p.closedAt() != null && session.startsAt().isBefore(p.closedAt())));
				return placed ? Optional.of(ref(session, section.tutorId())) : Optional.empty();
			}
			boolean paid = this.store.enrolmentsOf(section.id(), EnrolmentStatus.CONFIRMED, EnrolmentStatus.COMPLETED, EnrolmentStatus.CANCELLED)
				.stream()
				.anyMatch((e) -> reporter.userId().equals(e.bookedBy()) && e.pays(session.seq()));
			return paid ? Optional.of(ref(session, section.tutorId())) : Optional.empty();
		});
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<TargetRef> describe(String targetType, UUID targetId) {
		return session(targetId).flatMap((session) -> this.store.findSection(session.sectionId(), false).map((section) -> ref(session, section.tutorId())));
	}

	@Override
	public void hold(String targetType, UUID targetId, UUID caseId) {
		// nothing to mark: an enrolment is never deleted by a person and a session stores no content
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
		List<ReviewContent.Item> items = session(targetId).flatMap((session) -> this.store.findSection(session.sectionId(), false).map((section) -> {
			long paid = section.home()
					? this.places.of(section.id(), GroupModels.PlaceStatus.ACCEPTED, GroupModels.PlaceStatus.COMPLETED).size()
					: this.store.enrolmentsOf(section.id(), EnrolmentStatus.CONFIRMED, EnrolmentStatus.COMPLETED, EnrolmentStatus.CANCELLED)
						.stream()
						.filter((e) -> e.pays(session.seq()))
						.count();
			StringBuilder text = new StringBuilder();
			text.append("reference=").append(GroupReferences.session(session.id())).append('\n');
			text.append("status=").append(session.status()).append('\n');
			text.append("session=").append(session.seq()).append(" of ").append(section.sessionCount()).append('\n');
			text.append("startsAt=").append(session.startsAt()).append('\n');
			text.append("endsAt=").append(session.endsAt()).append('\n');
			text.append("timeZone=").append(section.timeZone()).append('\n');
			text.append("minutes=").append(section.sessionMinutes()).append('\n');
			text.append(section.home() ? "delivery=HOME" : "format=" + section.mediaFormat()).append('\n');
			text.append("weeklyTime=").append(section.status()).append('\n');
			text.append(section.home() ? "acceptedPlaces=" : "paidPlaces=").append(paid).append('\n');
			text.append("TUTOR=").append(section.tutorId()).append(" (").append(this.tutors.displayName(section.tutorId())).append(')');
			return new ReviewContent.Item(TargetTypes.TUTORING_GROUP_SESSION, session.id(), section.tutorId(), "TUTOR", text.toString(),
					session.status().name(), List.of(), session.startsAt(), true);
		})).stream().toList();
		return ReviewContent.text(items);
	}

}
