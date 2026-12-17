package com.nemaz.school.tutors.application;

import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.identity.AvatarViewerRule;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Lets the directory's visitors read the <b>listing photo</b> of a tutor, and nothing else of anybody's (the seam of
 * {@code identity}'s avatar policy). The upload must be the very picture the tutor's profile names as its listing photo
 * ({@code tutor_profiles.photo_media_id}), the tutor must be in the directory right now (verified, approved, not suspended, the
 * directory on in their country), and the visitor must be a verified adult of the same country: exactly the audience of the
 * profile itself, so the photo and the profile cannot disagree. Another avatar of the same tutor (their school picture, an
 * earlier upload) is not covered. Evaluated on every signed-URL request, nothing cached: a withdrawn listing stops showing the
 * photo at once.
 */
@Component
class TutorPhotoViewerRule implements AvatarViewerRule {

	private final JdbcClient jdbc;

	private final TutorDirectoryAccess access;

	private final TutorAccess tutors;

	TutorPhotoViewerRule(JdbcClient jdbc, TutorDirectoryAccess access, TutorAccess tutors) {
		this.jdbc = jdbc;
		this.access = access;
		this.tutors = tutors;
	}

	@Override
	public boolean mayView(CurrentUser viewer, UUID ownerUserId, UUID mediaId) {
		String country = this.jdbc.sql("""
				select p.country_code from tutor_profiles p join users u on u.id = p.user_id
				 where p.user_id = :tutor and p.photo_media_id = :media and\s""" + TutorDirectoryAccess.VISIBLE)
			.param("tutor", ownerUserId)
			.param("media", mediaId)
			.param("listingNow", this.access.now())
			.query(String.class)
			.optional()
			.map(String::trim)
			.orElse(null);
		if (country == null || !this.tutors.enabled(country)) {
			return false;
		}
		return country.equals(this.access.countryOf(viewer.userId())) && this.access.mayBrowse(viewer.userId());
	}

}
