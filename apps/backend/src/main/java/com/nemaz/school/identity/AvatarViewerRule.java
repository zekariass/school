package com.nemaz.school.identity;

import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;

/**
 * A module's extra rule for who may read <em>one specific</em> avatar upload of a user (the seam of R-30: access derives from the
 * owning object; {@code identity} owns the AVATAR purpose and depends on none of the modules that add a rule). The first user is
 * the tutor directory: a visitor may read the listing photo of a tutor who is listed, and no other picture of that tutor.
 * <p>
 * A rule only ever <em>adds</em> a reader of the named media row, never of the person's other avatars, so it must test the media id
 * and not only the owner. Implementations are Spring beans, must deny by default, must not throw, and are asked on every signed
 * URL request (nothing may be cached: a listing that was withdrawn stops being readable at once).
 */
public interface AvatarViewerRule {

	/** May {@code viewer} read the avatar upload {@code mediaId}, which belongs to the account {@code ownerUserId}? */
	boolean mayView(CurrentUser viewer, UUID ownerUserId, UUID mediaId);

}
