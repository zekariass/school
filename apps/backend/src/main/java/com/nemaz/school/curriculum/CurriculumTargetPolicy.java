package com.nemaz.school.curriculum;

import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;

/**
 * Who may read and tag one kind of object (the pattern of {@code media.MediaPurposePolicy}): the module that owns the objects
 * implements it as a Spring bean, so {@code curriculum} depends on none of them and the owner stays the only authority over its
 * own objects. A tag is never readable without the target being readable, and never changeable without the right to edit it.
 * <p>
 * Implementations must deny by default, must not reveal whether an id exists (return {@code false} for an unknown id), and
 * must apply the same rule as their own read and edit endpoints (one predicate, not a second copy). Only one bean per
 * {@link CurriculumTargetType} may exist (the application refuses to start otherwise); with no bean for a type, tagging and
 * reading tags of that type is refused.
 */
public interface CurriculumTargetPolicy {

	CurriculumTargetType targetType();

	/** May {@code user} read the target (so also its tags)? */
	boolean canRead(CurrentUser user, UUID targetId);

	/** May {@code user} change the target's tags? Implies {@link #canRead} for the same user. */
	boolean canTag(CurrentUser user, UUID targetId);

	/**
	 * The school that owns the target, so that the curriculum feature of that school and the objective's availability to it can
	 * be checked. Empty for a platform-level object (for example a library resource of the whole platform): then no school
	 * feature applies and any ACTIVE curriculum version may be used.
	 */
	Optional<UUID> schoolOf(UUID targetId);

}
