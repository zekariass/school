package com.nemaz.school.tutoring.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.classroom.Classroom;
import com.nemaz.school.tutoring.application.BookingModels.CancelReason;
import com.nemaz.school.tutoring.application.GroupModels.EnrolmentStatus;
import com.nemaz.school.tutoring.application.GroupModels.PlaceStatus;
import com.nemaz.school.tutoring.application.GroupModels.SectionStatus;
import com.nemaz.school.tutoring.application.GroupModels.SessionStatus;
import com.nemaz.school.tutoring.application.GroupStore.Enrolment;
import com.nemaz.school.tutoring.application.GroupStore.Section;
import com.nemaz.school.tutoring.application.GroupStore.Session;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * The moves of group classes that change money, seats or the classroom, in one place (docs 4.4, 5, 6.1, 6.3; D61). Every caller has locked
 * the <b>section row first</b> (then the enrolment rows: the one lock order of this module) and decided that the actor may act. Each move
 * writes its refund records and ledger rows in the same transaction; classrooms are closed afterwards through {@link GroupRoomsClosing}
 * (outside any transaction, as for individual lessons).
 * <ul>
 * <li><b>Seats</b> follow the confirmed enrolments until the first session: OPEN below the minimum, MIN_REACHED, FULL at the maximum;
 * after the enrolment deadline a section never goes back to OPEN (the deadline decided).</li>
 * <li><b>A family cancels</b> an enrolment: the sessions starting at least {@code tutoring.cancel_free_hours} later are refunded (one refund
 * record for what is left); the earlier ones stay paid to the tutor (D60's rule of a late cancellation, session by session).</li>
 * <li><b>The tutor or the platform cancels</b> a section: every session that has not started is cancelled and refunded to every family;
 * sessions that started are settled from the tutor's presence as usual.</li>
 * <li><b>A session is settled</b> once: the tutor present, each paying enrolment's share is earned (pending, net of the commission copied
 * when it was paid); the tutor absent, each share is refunded and the section continues. A learner's absence refunds nothing.</li>
 * </ul>
 */
@Component
public class GroupLifecycle {

	/** The classroom owner type of a group session. */
	public static final String OWNER_TYPE = "GROUP_SESSION";

	private final GroupStore store;

	private final GroupPlaceStore placeStore;

	private final TutorWallet wallet;

	private final GroupNotices notices;

	private final LessonSettings settings;

	private final AuditLog audit;

	private final ApplicationEventPublisher events;

	private final Classroom classroom;

	GroupLifecycle(GroupStore store, GroupPlaceStore placeStore, TutorWallet wallet, GroupNotices notices, LessonSettings settings, AuditLog audit,
			ApplicationEventPublisher events, Classroom classroom) {
		this.store = store;
		this.placeStore = placeStore;
		this.wallet = wallet;
		this.notices = notices;
		this.settings = settings;
		this.audit = audit;
		this.events = events;
		this.classroom = classroom;
	}

	/** The classrooms of these sessions must close (ids only): {@code revoke} for a cancellation, else the session is over. */
	public record GroupRoomsClosing(List<UUID> sessionIds, boolean revoke) {

		public GroupRoomsClosing {
			sessionIds = List.copyOf(sessionIds);
		}

	}

	private static AuditEntry entry(String action, String type, UUID id) {
		return AuditEntry.of(action, AuditOutcome.SUCCESS).target(type, id);
	}

	// --- seats -----------------------------------------------------------------------------------------

	/** The section's status from its confirmed seats (before the first session); the tutor is told when the minimum or the maximum is reached. */
	void recount(Section s, Instant now) {
		if (!s.status().beforeStart()) {
			return;
		}
		SectionStatus target = GroupMoney.seatStatus(this.store.confirmed(s.id()), s.minLearners(), s.maxLearners());
		if (target == SectionStatus.OPEN && !now.isBefore(s.enrolmentDeadline())) {
			target = (s.status() == SectionStatus.OPEN) ? SectionStatus.OPEN : SectionStatus.MIN_REACHED;
		}
		if (target == s.status()) {
			return;
		}
		this.store.move(s, target, now, null);
		if (target == SectionStatus.MIN_REACHED && s.status() == SectionStatus.OPEN) {
			this.notices.minReached(s);
		}
		else if (target == SectionStatus.FULL) {
			if (s.status() == SectionStatus.OPEN) {
				this.notices.minReached(s);
			}
			this.notices.full(s);
		}
	}

	// --- money in ----------------------------------------------------------------------------------------

	/** HELD (or EXPIRED, when a place and the learner's time are still free) to CONFIRMED with the payment and the commission in force now. */
	void confirm(Section s, Enrolment e, UUID paymentId, Instant now) {
		int bps = this.settings.commissionBps(e.countryCode());
		this.store.move(e, EnrolmentStatus.CONFIRMED, now, "payment_id = :p, commission_bps = :bps, confirmed_at = :at", "p", paymentId, "bps", bps, "at", now);
		this.audit.record(entry("tutoring.group_enrolment.confirm", "tutoring_group_enrolment", e.id()).metadata("section", s.id().toString())
			.metadata("payment", paymentId.toString())
			.metadata("commissionBps", bps));
		this.notices.confirmed(e);
		recount(this.store.findSection(s.id(), false).orElseThrow(), now);
	}

	// --- cancelling ---------------------------------------------------------------------------------------

	/**
	 * A CONFIRMED enrolment ends early: the first {@code kept} sessions stay paid to the tutor, the rest is owed back (one refund record), the
	 * learner's later times are freed and the seats are counted again.
	 */
	void cancelEnrolment(Section s, Enrolment e, int kept, String role, UUID actor, CancelReason reason, Instant now, boolean notify) {
		this.store.move(e, EnrolmentStatus.CANCELLED, now,
				"cancelled_at = :at, cancelled_by = :by, cancelled_by_role = :role, cancel_reason = :reason, kept_sessions = :kept", "at", now, "by", actor,
				"role", role, "reason", reason.name(), "kept", kept);
		this.store.setLearnerBlocks(e.id(), false, kept);
		long refund = GroupMoney.sharesAfter(e.amountMinor(), e.sessionsPaid(), kept);
		this.store.insertRefund(e.id(), null, e.paymentId(), refund, e.currencyCode(), "CANCELLED_BY_" + role, actor, now);
		this.audit.record(entry("tutoring.group_enrolment.cancel", "tutoring_group_enrolment", e.id()).metadata("section", s.id().toString())
			.metadata("role", role)
			.metadata("reason", reason.name())
			.metadata("keptSessions", kept)
			.metadata("refundMinor", refund));
		if (notify) {
			this.notices.enrolmentCancelled(e, actor);
		}
		Section current = this.store.findSection(s.id(), false).orElseThrow();
		recount(current, now);
	}

	/**
	 * A published section is cancelled (the tutor, the platform, the minimum not reached by the deadline, a suspension or an erasure): every
	 * session that has not started is cancelled and refunded to every paying family, holds end, the tutor's and the learners' times are
	 * freed and every classroom of the section is revoked. Answers the enrolments that were cancelled.
	 */
	List<UUID> cancelSection(Section s, String role, UUID actor, CancelReason reason, Instant now, boolean notify) {
		List<Session> sessions = this.store.sessions(s.id());
		int kept = GroupMoney.started(now, sessions.stream().map(Session::startsAt).toList());
		this.store.move(s, SectionStatus.CANCELLED, now,
				"cancelled_at = :at, cancelled_by = :by, cancelled_by_role = :role, cancel_reason = :reason, venue_envelope = null, venue_set_at = null", "at", now,
				"by", actor, "role", role, "reason", reason.name());
		List<UUID> notStarted = sessions.stream().filter((x) -> x.seq() > kept && x.status() == SessionStatus.SCHEDULED).map(Session::id).toList();
		for (UUID id : notStarted) {
			this.store.settleSession(id, SessionStatus.CANCELLED, now);
		}
		this.store.releaseTutorBlocks(notStarted, now);
		List<UUID> cancelled = new ArrayList<>();
		for (Enrolment listed : this.store.enrolmentsOf(s.id(), EnrolmentStatus.HELD, EnrolmentStatus.CONFIRMED)) {
			Enrolment e = this.store.findEnrolment(listed.id(), true).orElseThrow();
			if (e.status() == EnrolmentStatus.HELD) {
				this.store.move(e, EnrolmentStatus.EXPIRED, now, "hold_expires_at = least(hold_expires_at, :at)", "at", now);
				this.store.setLearnerBlocks(e.id(), false, 0);
			}
			else if (e.status() == EnrolmentStatus.CONFIRMED) {
				String enrolmentRole = "TUTOR".equals(role) ? "TUTOR" : "PLATFORM";
				this.store.move(e, EnrolmentStatus.CANCELLED, now,
						"cancelled_at = :at, cancelled_by = :by, cancelled_by_role = :role, cancel_reason = :reason, kept_sessions = :kept", "at", now, "by", actor,
						"role", enrolmentRole, "reason", reason.name(), "kept", Math.min(kept, e.sessionsPaid()));
				this.store.setLearnerBlocks(e.id(), false, kept);
				long refund = GroupMoney.sharesAfter(e.amountMinor(), e.sessionsPaid(), Math.min(kept, e.sessionsPaid()));
				this.store.insertRefund(e.id(), null, e.paymentId(), refund, e.currencyCode(), "SECTION_CANCELLED", actor, now);
				cancelled.add(e.id());
				if (notify) {
					this.notices.sectionCancelledToFamily(e);
				}
			}
		}
		int placesEnded = s.home() ? endPlacesOfSection(s, role, actor, reason, now, notify) : 0;
		this.audit.record(entry("tutoring.group_section.cancel", "tutoring_group_section", s.id()).metadata("role", role)
			.metadata("reason", reason.name())
			.metadata("sessionsHeld", kept)
			.metadata("enrolmentsCancelled", cancelled.size())
			.metadata("placesEnded", placesEnded));
		if (notify) {
			this.notices.sectionCancelledToTutor(s, actor);
		}
		this.events.publishEvent(new GroupRoomsClosing(sessions.stream().map(Session::id).toList(), true));
		return cancelled;
	}

	// --- settling a session ------------------------------------------------------------------------------

	/**
	 * Decides one session (still SCHEDULED, under the section's lock): the tutor present, each paying enrolment's share is earned; absent,
	 * each share is refunded (the section goes on). Then the section completes when nothing is left to settle.
	 */
	void settleSession(Section s, Session session, boolean tutorPresent, Instant now) {
		List<Enrolment> paying = this.store.enrolmentsOf(s.id(), EnrolmentStatus.CONFIRMED, EnrolmentStatus.COMPLETED, EnrolmentStatus.CANCELLED)
			.stream()
			.filter((e) -> e.pays(session.seq()))
			.toList();
		this.store.settleSession(session.id(), tutorPresent ? SessionStatus.COMPLETED : SessionStatus.TUTOR_ABSENT, now);
		long total = 0;
		for (Enrolment e : paying) {
			long share = GroupMoney.share(e.amountMinor(), e.sessionsPaid(), session.seq());
			total += share;
			if (tutorPresent) {
				this.wallet.earnedSession(e, session.id(), share, now);
			}
			else if (this.store.insertRefund(e.id(), session.id(), e.paymentId(), share, e.currencyCode(), "TUTOR_ABSENT", null, now)) {
				this.notices.sessionRefunded(e, session.id());
			}
		}
		this.audit.record(entry("tutoring.group_session.settle", "tutoring_group_session", session.id()).metadata("section", s.id().toString())
			.metadata("outcome", tutorPresent ? "TUTOR_PRESENT" : "TUTOR_ABSENT")
			.metadata("enrolments", paying.size())
			.metadata("amountMinor", total));
		this.events.publishEvent(new GroupRoomsClosing(List.of(session.id()), false));
		completeIfDone(this.store.findSection(s.id(), false).orElseThrow(), now);
	}

	/**
	 * A session of a HOME time is over (M47d): there is no classroom and no money, so nothing says whether the tutor was present; it simply
	 * took place (COMPLETED) and the time completes when its last session did. A family that has a problem reports the session or the tutor.
	 */
	void settleHomeSession(Section s, Session session, Instant now) {
		this.store.settleSession(session.id(), SessionStatus.COMPLETED, now);
		this.audit.record(entry("tutoring.group_session.settle", "tutoring_group_session", session.id()).metadata("section", s.id().toString())
			.metadata("outcome", "HOME"));
		completeIfDone(this.store.findSection(s.id(), false).orElseThrow(), now);
	}

	// --- places of HOME times (M47d) ----------------------------------------------------------------------

	/**
	 * Ends one request or place (the caller locked the section, then this place): CANCELLED with who and why, the learner's times freed, the
	 * seats counted again and, with {@code notify}, the side that did not act told once (generic). Nothing to refund: no money exists here.
	 */
	void endPlace(Section s, GroupPlaceStore.Place p, String role, UUID actor, String reasonCode, Instant now, boolean notify) {
		boolean wasSeat = p.status() == PlaceStatus.ACCEPTED;
		this.placeStore.close(p, PlaceStatus.CANCELLED, role, reasonCode, now);
		this.store.releasePlaceBlocks(p.id());
		this.audit.record(entry("tutoring.group_place.end", "tutoring_group_place", p.id()).metadata("section", s.id().toString())
			.metadata("role", role)
			.metadata("reason", reasonCode)
			.metadata("wasSeat", wasSeat));
		if (notify) {
			this.notices.placeEnded(p, actor);
		}
		if (wasSeat) {
			Section current = this.store.findSection(s.id(), false).orElseThrow();
			recount(current, now);
		}
	}

	/** A section ended (cancelled): every request and place of it is CANCELLED with the section's reason. Answers how many. */
	private int endPlacesOfSection(Section s, String role, UUID actor, CancelReason reason, Instant now, boolean notify) {
		int ended = 0;
		for (GroupPlaceStore.Place listed : this.placeStore.of(s.id(), PlaceStatus.REQUESTED, PlaceStatus.ACCEPTED)) {
			GroupPlaceStore.Place p = this.placeStore.find(listed.id(), true).orElseThrow();
			if (p.live()) {
				endPlace(s, p, role, actor, reason.name(), now, notify);
				ended++;
			}
		}
		return ended;
	}

	/** A RUNNING section whose sessions are all settled is COMPLETED, and its paid enrolments with it. */
	void completeIfDone(Section s, Instant now) {
		if (s.status() != SectionStatus.RUNNING) {
			return;
		}
		boolean open = this.store.sessions(s.id()).stream().anyMatch((x) -> x.status() == SessionStatus.SCHEDULED);
		if (open) {
			return;
		}
		this.store.move(s, SectionStatus.COMPLETED, now, "completed_at = :at, venue_envelope = null, venue_set_at = null", "at", now);
		for (GroupPlaceStore.Place listed : this.placeStore.of(s.id(), PlaceStatus.ACCEPTED)) {
			GroupPlaceStore.Place p = this.placeStore.find(listed.id(), true).orElseThrow();
			if (p.status() == PlaceStatus.ACCEPTED) {
				this.placeStore.close(p, PlaceStatus.COMPLETED, "SYSTEM", "COMPLETED", now);
				this.store.releasePlaceBlocks(p.id());
			}
		}
		for (Enrolment listed : this.store.enrolmentsOf(s.id(), EnrolmentStatus.CONFIRMED)) {
			Enrolment e = this.store.findEnrolment(listed.id(), true).orElseThrow();
			if (e.status() == EnrolmentStatus.CONFIRMED) {
				this.store.move(e, EnrolmentStatus.COMPLETED, now, "completed_at = :at", "at", now);
			}
		}
		this.audit.record(entry("tutoring.group_section.complete", "tutoring_group_section", s.id()));
	}

	/**
	 * After the commit, asynchronously and <b>outside any transaction</b> (the classroom locks the room and confirms the provider's end in a
	 * transaction of its own): revokes or ends the classroom of each session. Idempotent; a session without a room is nothing.
	 */
	@Async
	@TransactionalEventListener
	void on(GroupRoomsClosing event) {
		for (UUID id : event.sessionIds()) {
			if (event.revoke()) {
				this.classroom.revokeAll(OWNER_TYPE, id);
			}
			else {
				this.classroom.end(OWNER_TYPE, id);
			}
		}
	}

}
