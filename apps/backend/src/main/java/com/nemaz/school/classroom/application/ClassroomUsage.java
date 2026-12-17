package com.nemaz.school.classroom.application;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.classroom.MediaFormat;
import com.nemaz.school.classroom.SeatRole;
import com.nemaz.school.classroom.application.ClassroomStore.Presence;
import com.nemaz.school.classroom.application.ClassroomStore.Room;
import com.nemaz.school.classroom.application.ClassroomStore.Seat;
import com.nemaz.school.classroom.domain.CostEstimate;
import com.nemaz.school.classroom.domain.PresenceIntervals;
import com.nemaz.school.classroom.domain.PresenceIntervals.Interval;

import org.springframework.stereotype.Component;

/**
 * Presence intervals and usage per seat. A seat's intervals: per provider peer, the leave notice's whole interval, else its join
 * notice (open); plus the rows of the provider's session report. Seconds are the length of their union (so nothing is counted
 * twice); an open interval ends where the room's live session ended (or at {@code openUntil}).
 * <p>
 * Billing format: a HOST or LEARNER seat is billed at the room's format; an OBSERVER seat at the video rate (one observer preset
 * serves both formats, so its meeting type is not known here: the estimate errs on the high side).
 */
@Component
class ClassroomUsage {

	private final ClassroomStore store;

	private final ClassroomSettings settings;

	private final Clock clock;

	ClassroomUsage(ClassroomStore store, ClassroomSettings settings, Clock clock) {
		this.store = store;
		this.settings = settings;
		this.clock = clock;
	}

	static MediaFormat billedFormat(SeatRole role, MediaFormat roomFormat) {
		return (role == SeatRole.OBSERVER) ? MediaFormat.VIDEO : roomFormat;
	}

	/** Intervals per seat of a room. */
	Map<UUID, List<Interval>> intervals(UUID roomId) {
		Map<UUID, Map<String, Interval>> webhook = new HashMap<>();
		Map<UUID, List<Interval>> bySeat = new HashMap<>();
		for (Presence row : this.store.presence(roomId)) {
			if ("REPORT".equals(row.source())) {
				bySeat.computeIfAbsent(row.seatId(), (k) -> new ArrayList<>()).add(new Interval(row.joinedAt(), row.leftAt()));
				continue;
			}
			Map<String, Interval> peers = webhook.computeIfAbsent(row.seatId(), (k) -> new HashMap<>());
			Interval known = peers.get(row.peerId());
			// a leave row holds the whole interval and wins over the join row of the same peer
			if (known == null || (known.end() == null && row.leftAt() != null)) {
				peers.put(row.peerId(), new Interval(row.joinedAt(), row.leftAt()));
			}
		}
		webhook.forEach((seat, peers) -> bySeat.computeIfAbsent(seat, (k) -> new ArrayList<>()).addAll(peers.values()));
		return bySeat;
	}

	/** Recomputes the usage of every seat of a room (open intervals end where the room's session ended); idempotent. */
	void recompute(Room room, boolean reconciled) {
		Instant now = this.clock.instant();
		Map<UUID, List<Interval>> intervals = intervals(room.id());
		Map<MediaFormat, Long> rates = new HashMap<>();
		for (Seat seat : this.store.seats(room.id())) {
			long seconds = PresenceIntervals.seconds(intervals.getOrDefault(seat.id(), List.of()), room.closeAt());
			MediaFormat format = billedFormat(seat.role(), room.mediaFormat());
			long rate = rates.computeIfAbsent(format, this.settings::costPerMinuteMicroUsd);
			long cost = CostEstimate.microUsd(rate, seconds);
			this.store.upsertUsage(seat.id(), room.id(), (format == MediaFormat.AUDIO) ? seconds : 0,
					(format == MediaFormat.VIDEO) ? seconds : 0, cost, reconciled, now);
		}
	}

}
