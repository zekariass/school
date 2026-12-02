package com.nemaz.school.curriculum;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;

/**
 * The tagging port other modules call (M17 assignments, M18 assessments and quiz questions, M19 library, M20 portfolio, M39
 * lesson plans, M42 question banks, M1 activity templates) to tag their objects with learning objectives (spec section 127).
 * <p>
 * <b>The owning module authorizes.</b> Every call asks the {@link CurriculumTargetPolicy} bean of the target's type: with none
 * registered the call is refused (403 {@code curriculum.target_type_unsupported}, fail closed); a target the user cannot read is
 * 404 {@code curriculum.target_not_found}; one they can read but not edit is 403 {@code curriculum.tag_denied}. A tag is never
 * readable without the target being readable.
 * <p>
 * <b>Off means invisible.</b> Tags of a target whose school has the {@code curriculum} feature off are not returned and cannot
 * be written (403 {@code curriculum.feature_disabled}). All methods join the caller's transaction.
 */
public interface CurriculumTagging {

	/** Most objectives one target may carry. */
	int MAX_TAGS_PER_TARGET = 50;

	/** Most targets one {@link #tagsOfMany} call may ask about. */
	int MAX_TARGETS_PER_CALL = 200;

	/** The target's tags, oldest first. Empty when the school has the feature off. */
	List<ObjectiveTag> tagsOf(CurrentUser user, CurriculumTargetType type, UUID targetId);

	/**
	 * The tags of several targets of one type (a list screen), for the targets the user may read; unreadable and unknown ids are
	 * left out of the map, targets without tags map to an empty list.
	 */
	Map<UUID, List<ObjectiveTag>> tagsOfMany(CurrentUser user, CurriculumTargetType type, Collection<UUID> targetIds);

	/**
	 * Makes the target's tags exactly {@code objectiveIds} (an empty collection removes them all). A <em>new</em> tag needs an
	 * objective of an ACTIVE version that is effective today (the school's date) and that the target's school may use; a tag the
	 * target already has stays even if its version was retired since. At most {@link #MAX_TAGS_PER_TARGET}.
	 *
	 * @return the tags after the change
	 */
	List<ObjectiveTag> replaceTags(CurrentUser user, CurriculumTargetType type, UUID targetId, Collection<UUID> objectiveIds);

	/**
	 * Ids of up to {@code limit} targets of {@code type} tagged with the objective that the user may read (oldest tag first;
	 * only the first 1,000 tags are inspected, so a very popular objective may return fewer than asked).
	 */
	List<UUID> readableTargets(CurrentUser user, CurriculumTargetType type, UUID objectiveId, int limit);

	/**
	 * Removes every tag of a target the owner is deleting. No user check: the owner calls it from its own, already authorized
	 * deletion.
	 *
	 * @return how many tags were removed
	 */
	int removeAllTags(CurriculumTargetType type, UUID targetId);

}
