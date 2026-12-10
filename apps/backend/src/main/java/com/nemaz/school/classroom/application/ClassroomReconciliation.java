package com.nemaz.school.classroom.application;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.classroom.application.ClassroomStore.Room;
import com.nemaz.school.classroom.application.ClassroomStore.Seat;
import com.nemaz.school.classroom.domain.PresenceIntervals;
import com.nemaz.school.classroom.domain.PresenceIntervals.Interval;
import com.nemaz.school.classroom.domain.VideoProviderException;
import com.nemaz.school.classroom.domain.VideoRoomProvider;
import com.nemaz.school.classroom.domain.VideoRoomProvider.ParticipantReport;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The nightly reconciliation ({@code classroom.usage-reconcile}): for the rooms of the last {@code reconcile-lookback} (48 hours)
 * that are over, the provider's session report is read for every session and participant of every seat (outside any transaction;
 * one room failing leaves it for the next night), a REPORT presence row is appended where no verified leave notice covers the
 * reported time (a missed webhook), and the usage is recomputed and marked reconciled. It also retries ending rooms at the provider
 * whose end was not confirmed. Reporting only: nothing is ever charged or deducted. Idempotent; safe on several instances
 * (ShedLock); returns {@code Integer} (ShedLock refuses primitives).
 */
@Component
public class ClassroomReconciliation {

	private static final Logger log = LoggerFactory.getLogger(ClassroomReconciliation.class);

	/** A room still OPEN this long after it was created is over (its end notice was missed). */
	private static final java.time.Duration STALE = PresenceIntervals.MAX_INTERVAL;

	/** The most report calls for one room. */
	private static final int MAX_CALLS_PER_ROOM = 500;

	private final ClassroomStore store;

	private final ClassroomUsage usage;

	private final ClassroomService classroom;

	private final VideoRoomProviders providers;

	private final ClassroomProperties props;

	private final TransactionTemplate tx;

	private final Clock clock;

	ClassroomReconciliation(ClassroomStore store, ClassroomUsage usage, ClassroomService classroom, VideoRoomProviders providers,
			ClassroomProperties props, TransactionTemplate tx, Clock clock) {
		this.store = store;
		this.usage = usage;
		this.classroom = classroom;
		this.providers = providers;
		this.props = props;
		this.tx = tx;
		this.clock = clock;
	}

	@Scheduled(cron = "0 10 4 * * *", zone = "UTC")
	@SchedulerLock(name = "classroom.usage-reconcile", lockAtMostFor = "PT1H")
	public Integer reconcileJob() {
		return reconcile();
	}

	/** One pass; returns how many rooms were reconciled. */
	public Integer reconcile() {
		Instant now = this.clock.instant();
		for (UUID id : this.store.roomsToCloseAtProvider()) {
			this.store.roomById(id, false).ifPresent(this.classroom::closeAtProvider);
		}
		int reconciled = 0;
		for (UUID id : this.store.roomsToReconcile(now.minus(this.props.reconcileLookback()), now.minus(STALE))) {
			if (reconcileRoom(id)) {
				reconciled++;
			}
		}
		if (reconciled > 0) {
			log.info("Classroom usage reconciled for {} room(s)", reconciled);
		}
		return reconciled;
	}

	private boolean reconcileRoom(UUID roomId) {
		Room room = this.store.roomById(roomId, false).orElse(null);
		VideoRoomProvider adapter = (room != null) ? this.providers.adapter(room.provider()).orElse(null) : null;
		if (adapter == null) {
			return false;
		}
		Map<UUID, List<ParticipantReport>> reports = new HashMap<>();
		int calls = 0;
		List<Seat> seats = this.store.seats(roomId);
		try {
			calls: for (String session : room.sessionIds()) {
				for (Seat seat : seats) {
					for (String participant : seat.participantIds()) {
						if (++calls > MAX_CALLS_PER_ROOM) {
							log.warn("Classroom room {} has more report calls than {}: reconciled with what was read", roomId,
									MAX_CALLS_PER_ROOM);
							break calls;
						}
						adapter.sessionParticipant(session, participant)
							.filter((r) -> r.customParticipantId() == null || r.customParticipantId().equals(seat.seatRef()))
							.ifPresent((r) -> reports.computeIfAbsent(seat.id(), (k) -> new ArrayList<>()).add(r));
					}
				}
			}
		}
		catch (VideoProviderException ex) {
			log.warn("Classroom room {} not reconciled tonight: {}", roomId, ex.code());
			return false;
		}
		this.tx.executeWithoutResult((status) -> {
			Room locked = this.store.roomById(roomId, true).orElseThrow();
			Instant now = this.clock.instant();
			Map<UUID, List<Interval>> known = this.usage.intervals(roomId);
			reports.forEach((seatId, list) -> {
				for (ParticipantReport report : list) {
					Instant end = (report.leftAt() != null) ? report.leftAt() : locked.closeAt();
					if (end == null || end.isBefore(report.joinedAt())) {
						continue;
					}
					Interval reported = new Interval(report.joinedAt(), end);
					boolean covered = known.getOrDefault(seatId, List.of())
						.stream()
						.anyMatch((interval) -> PresenceIntervals.overlap(interval, reported));
					if (!covered) {
						this.store.insertPresence(seatId, null, report.joinedAt(), end, "REPORT", now);
					}
				}
			});
			this.usage.recompute(locked, true);
			this.store.reconciled(roomId, now);
		});
		return true;
	}

}
