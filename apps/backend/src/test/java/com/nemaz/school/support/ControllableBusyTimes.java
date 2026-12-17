package com.nemaz.school.support;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.Map;

import com.nemaz.school.tutors.BusyTimes;

/**
 * The busy times of the integration tests (M44): what the booking milestone's holds and lessons will report through
 * {@link BusyTimes}. Nothing is busy unless a test adds an interval with {@link #add}; a test that does calls {@link #reset()} in an
 * {@code @AfterEach}.
 */
public class ControllableBusyTimes implements BusyTimes {

	private final Map<UUID, List<Busy>> busy = new ConcurrentHashMap<>();

	@Override
	public List<Busy> busy(UUID tutorId, Instant from, Instant to) {
		List<Busy> all = this.busy.getOrDefault(tutorId, List.of());
		List<Busy> overlapping = new ArrayList<>();
		for (Busy b : all) {
			if (b.startsAt().isBefore(to) && from.isBefore(b.endsAt())) {
				overlapping.add(b);
			}
		}
		return overlapping;
	}

	public void add(UUID tutorId, Instant from, Instant to) {
		this.busy.computeIfAbsent(tutorId, (k) -> new CopyOnWriteArrayList<>()).add(new Busy(from, to));
	}

	public void reset() {
		this.busy.clear();
	}

}
