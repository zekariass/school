package com.nemaz.school.support;

import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import com.nemaz.school.classroom.ClassroomOwnerPolicy;
import com.nemaz.school.classroom.SeatRole;

/**
 * The owner of classrooms until M46 exists (owner type {@code TEST_ONLY}), registered through the classroom SPI only: proves that the
 * classroom needs nothing from its owner but {@link ClassroomOwnerPolicy}. A test lets a person hold a seat of a role in an owner
 * object ({@link #allow}) and can withdraw it ({@link #deny}); everybody else is refused.
 */
public class FakeClassroomOwner implements ClassroomOwnerPolicy {

	public static final String TYPE = "TEST_ONLY";

	private final Map<UUID, Set<String>> allowed = new ConcurrentHashMap<>();

	private final AtomicInteger asked = new AtomicInteger();

	/** A new owner object in which {@code userId} may hold a {@code role} seat. */
	public UUID lesson(UUID userId, SeatRole role) {
		UUID id = UUID.randomUUID();
		allow(id, userId, role);
		return id;
	}

	public void allow(UUID ownerId, UUID userId, SeatRole role) {
		this.allowed.computeIfAbsent(ownerId, (k) -> ConcurrentHashMap.newKeySet()).add(userId + "|" + role);
	}

	public void deny(UUID ownerId, UUID userId, SeatRole role) {
		Set<String> set = this.allowed.get(ownerId);
		if (set != null) {
			set.remove(userId + "|" + role);
		}
	}

	public int asked() {
		return this.asked.get();
	}

	@Override
	public String ownerType() {
		return TYPE;
	}

	@Override
	public boolean mayJoin(UUID ownerId, UUID userId, SeatRole role, Instant now) {
		this.asked.incrementAndGet();
		Set<String> set = (ownerId != null) ? this.allowed.get(ownerId) : null;
		return set != null && set.contains(userId + "|" + role);
	}

}
