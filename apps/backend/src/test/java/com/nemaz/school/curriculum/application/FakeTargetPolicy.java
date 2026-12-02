package com.nemaz.school.curriculum.application;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.curriculum.CurriculumTargetPolicy;
import com.nemaz.school.curriculum.CurriculumTargetType;

/**
 * A stand-in for the module that owns a kind of object: it decides who may read and tag each registered target, as a real owner
 * would with its own predicate. Not a Spring bean on purpose: the shared test context must not hold a policy for a type that a
 * real module will register (two policies for one type stop the application), so tests build the tagging service by hand.
 */
class FakeTargetPolicy implements CurriculumTargetPolicy {

	private record Target(UUID school, Set<UUID> readers, Set<UUID> editors) {
	}

	private final CurriculumTargetType type;

	private final Map<UUID, Target> targets = new ConcurrentHashMap<>();

	FakeTargetPolicy(CurriculumTargetType type) {
		this.type = type;
	}

	/** Registers a target of {@code school} (null: a platform-level object) that the editors may tag and the readers may read. */
	UUID target(UUID school, Set<UUID> readers, Set<UUID> editors) {
		UUID id = UUID.randomUUID();
		this.targets.put(id, new Target(school, readers, editors));
		return id;
	}

	@Override
	public CurriculumTargetType targetType() {
		return this.type;
	}

	@Override
	public boolean canRead(CurrentUser user, UUID targetId) {
		Target target = this.targets.get(targetId);
		return target != null && (target.readers().contains(user.userId()) || target.editors().contains(user.userId()));
	}

	@Override
	public boolean canTag(CurrentUser user, UUID targetId) {
		Target target = this.targets.get(targetId);
		return target != null && target.editors().contains(user.userId());
	}

	@Override
	public Optional<UUID> schoolOf(UUID targetId) {
		Target target = this.targets.get(targetId);
		return (target == null) ? Optional.empty() : Optional.ofNullable(target.school());
	}

}
