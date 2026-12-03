package com.nemaz.school.library;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;

/**
 * What other modules that link library resources may ask (M39 lesson plans): which of some resources of one school the user can
 * read <em>now</em>. The library's own single predicate decides, so a link never shows more than the library itself would.
 */
public interface LibraryLookup {

	/**
	 * Of {@code resourceIds}, those that belong to the school and that the user may read right now, in no particular order.
	 * Empty when the school has the library off.
	 */
	List<LinkedResource> readable(CurrentUser user, UUID schoolId, Collection<UUID> resourceIds);

	/** The little a link shows: never the file, the link target or the audience. */
	record LinkedResource(UUID id, String title, String resourceType) {

		@Override
		public String toString() {
			return "LinkedResource[id=" + this.id + "]";
		}

	}

}
