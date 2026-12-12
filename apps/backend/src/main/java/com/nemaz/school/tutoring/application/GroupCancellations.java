package com.nemaz.school.tutoring.application;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.tutoring.application.BookingModels.CancelReason;
import com.nemaz.school.tutoring.application.GroupModels.EnrolmentStatus;
import com.nemaz.school.tutoring.application.GroupStore.Enrolment;
import com.nemaz.school.tutoring.application.GroupStore.Section;
import com.nemaz.school.tutoring.application.GroupStore.Session;

import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * Group classes the platform cancels because their basis went, like the individual lessons ({@link LessonCancellations}, which calls
 * this): the tutor is suspended or erased (every published weekly time not over is cancelled: every family refunded for the sessions not
 * started), a learner's link ends or narrows or the learner is erased, or the booking adult is erased (the enrolment is cancelled and
 * refunded for the sessions not started; a hold simply ends). Idempotent, in the caller's transaction, sections locked before enrolments.
 * During an erasure nothing is notified; the hook publishes {@link GroupEnrolmentsErased} and this module's listener tells the remaining
 * person.
 */
@Component
public class GroupCancellations {

	private final GroupStore store;

	private final GroupLifecycle lifecycle;

	private final GroupNotices notices;

	private final GroupPlaces places;

	private final Clock clock;

	GroupCancellations(GroupStore store, GroupLifecycle lifecycle, GroupNotices notices, GroupPlaces places, Clock clock) {
		this.places = places;
		this.store = store;
		this.lifecycle = lifecycle;
		this.notices = notices;
		this.clock = clock;
	}

	/** Enrolments an erasure cancelled (ids only); {@code erasedUserId} is the person erased: the other side of each is told, once. */
	public record GroupEnrolmentsErased(List<UUID> enrolmentIds, UUID erasedUserId) {

		public GroupEnrolmentsErased {
			enrolmentIds = List.copyOf(enrolmentIds);
		}

	}

	@ApplicationModuleListener
	void on(GroupEnrolmentsErased event) {
		for (UUID id : event.enrolmentIds()) {
			this.store.findEnrolment(id, false).ifPresent((e) -> this.notices.enrolmentCancelled(e, event.erasedUserId()));
		}
	}

	/** Every published weekly time of the tutor that is not over: cancelled. Answers the enrolments cancelled. */
	List<UUID> forTutor(UUID tutorId, CancelReason reason, boolean notify) {
		List<UUID> cancelled = new ArrayList<>();
		for (Section listed : this.store.sections("where s.tutor_id = :t and s.status in ('OPEN', 'MIN_REACHED', 'FULL', 'RUNNING') order by s.id",
				Map.of("t", tutorId))) {
			Section s = this.store.findSection(listed.id(), true).orElse(null);
			if (s != null && s.status().live()) {
				cancelled.addAll(this.lifecycle.cancelSection(s, "PLATFORM", null, reason, this.clock.instant(), notify));
			}
		}
		return cancelled;
	}

	List<UUID> forLearners(Collection<UUID> learnerIds, CancelReason reason, boolean notify) {
		if (learnerIds.isEmpty()) {
			return List.of();
		}
		// M47d: the requests and places of these learners in HOME times end too (nothing to refund)
		this.places.endForLearners(learnerIds, reason, notify);
		return cancelAll(this.store.enrolments("where e.learner_id = any(:l) and e.status in ('HELD', 'CONFIRMED') order by e.section_id, e.id",
				Map.of("l", learnerIds.toArray(UUID[]::new))), reason, notify);
	}

	List<UUID> forBookingAdult(UUID userId, CancelReason reason, boolean notify) {
		this.places.endForAdult(userId, reason, notify);
		return cancelAll(this.store.enrolments("where e.booked_by = :u and e.status in ('HELD', 'CONFIRMED') order by e.section_id, e.id", Map.of("u", userId)), reason,
				notify);
	}

	/** Holds end; paid enrolments are cancelled and refunded for every session that has not started. */
	private List<UUID> cancelAll(List<Enrolment> enrolments, CancelReason reason, boolean notify) {
		List<UUID> cancelled = new ArrayList<>();
		for (Enrolment listed : enrolments) {
			Section s = this.store.findSection(listed.sectionId(), true).orElse(null);
			Enrolment e = this.store.findEnrolment(listed.id(), true).orElse(null);
			if (s == null || e == null) {
				continue;
			}
			Instant now = this.clock.instant();
			if (e.status() == EnrolmentStatus.HELD) {
				this.store.move(e, EnrolmentStatus.EXPIRED, now, "hold_expires_at = least(hold_expires_at, :at)", "at", now);
				this.store.setLearnerBlocks(e.id(), false, 0);
			}
			else if (e.status() == EnrolmentStatus.CONFIRMED) {
				int kept = Math.min(e.sessionsPaid(), GroupMoney.started(now, this.store.sessions(s.id()).stream().map(Session::startsAt).toList()));
				this.lifecycle.cancelEnrolment(s, e, kept, "PLATFORM", null, reason, now, notify);
				cancelled.add(e.id());
			}
		}
		return cancelled;
	}

}
