package com.nemaz.school.tutoring.application;

import java.sql.Timestamp;
import java.util.UUID;

import com.nemaz.school.common.security.AccessControl;
import com.nemaz.school.common.security.AccessScope;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.identity.AdultConfirmation;
import com.nemaz.school.media.ContextType;
import com.nemaz.school.media.MediaContext;
import com.nemaz.school.media.MediaInfo;
import com.nemaz.school.media.MediaPurpose;
import com.nemaz.school.media.MediaPurposePolicy;
import com.nemaz.school.tutors.GroupClassOffering;
import com.nemaz.school.tutors.TutorListingStatus;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The image of a group class (media purpose {@code GROUP_CLASS}, context USER: the tutor's own account; images only, re-encoded variants,
 * never an original). Reviewed with its class (D67), like the listing photo is with the listing:
 * <ul>
 * <li><b>Upload</b>: a tutor (a profile) into their own context, while group classes are on in the tutor's country.</li>
 * <li><b>Read</b>: the tutor; holders of {@code platform.tutors.review} while the image belongs to one of the tutor's classes (the review
 * queue shows it); a verified adult of the tutor's country only while it is the <b>approved</b> image of a class offered now
 * ({@link GroupDirectoryService#OFFERED}) by a tutor the directory shows; the booking adult of an enrolment in one of the class's weekly
 * times, the <b>last approved</b> image only (a new image waiting for the review is the tutor's and the reviewers'). Nobody else, a school
 * role included. Evaluated on every signed-URL request; nothing cached. The image must show nobody but the tutor (no identifiable child):
 * the reviewers return the class to its draft otherwise.</li>
 * <li>The tutor cannot delete an image a class names (current or approved).</li>
 * </ul>
 */
@Component
class GroupClassMediaPolicy implements MediaPurposePolicy {

	private final JdbcClient jdbc;

	private final AccessControl access;

	private final AdultConfirmation adults;

	private final GroupClassOffering offering;

	private final TutorListingStatus listings;

	private final LessonSettings settings;

	private final GroupAudience audience;

	private final java.time.Clock clock;

	GroupClassMediaPolicy(JdbcClient jdbc, AccessControl access, AdultConfirmation adults, GroupClassOffering offering, TutorListingStatus listings,
			LessonSettings settings, GroupAudience audience, java.time.Clock clock) {
		this.jdbc = jdbc;
		this.access = access;
		this.adults = adults;
		this.offering = offering;
		this.listings = listings;
		this.settings = settings;
		this.audience = audience;
		this.clock = clock;
	}

	@Override
	public MediaPurpose purpose() {
		return MediaPurpose.GROUP_CLASS;
	}

	@Override
	public boolean canCreate(CurrentUser user, MediaContext context) {
		if (context.type() != ContextType.USER || !context.id().equals(user.userId())) {
			return false;
		}
		return this.offering.basics(user.userId()).map((t) -> this.settings.groupClassesEnabled(t.countryCode())).orElse(false);
	}

	@Override
	public boolean canRead(CurrentUser user, MediaInfo media) {
		if (media.context().type() != ContextType.USER) {
			return false;
		}
		UUID tutorId = media.context().id();
		if (tutorId.equals(user.userId())) {
			return true;
		}
		boolean named = this.jdbc.sql("""
				select exists (select 1 from tutoring_group_classes where tutor_id = :t and (image_media_id = :m or approved_image_media_id = :m))""")
			.param("t", tutorId)
			.param("m", media.id())
			.query(Boolean.class)
			.single();
		if (!named) {
			return false;
		}
		if (this.access.can(user, Permissions.PLATFORM_TUTORS_REVIEW, AccessScope.platform())) {
			return true;
		}
		boolean enrolled = this.jdbc.sql("""
				select exists (select 1 from tutoring_group_enrolments e join tutoring_group_sections s on s.id = e.section_id
				                join tutoring_group_classes c on c.id = s.class_id
				                where c.approved_image_media_id = :m and e.booked_by = :u and e.status in ('HELD', 'CONFIRMED', 'COMPLETED', 'CANCELLED'))""")
			.param("m", media.id())
			.param("u", user.userId())
			.query(Boolean.class)
			.single();
		if (enrolled) {
			return true;
		}
		// M47d: the adult of a request or a place in a HOME weekly time of the class reads the approved image too
		boolean placed = this.jdbc.sql("""
				select exists (select 1 from tutoring_group_places pl join tutoring_group_sections s on s.id = pl.section_id
				                join tutoring_group_classes c on c.id = s.class_id
				                where c.approved_image_media_id = :m and pl.requested_by = :u and pl.status in ('REQUESTED', 'ACCEPTED', 'COMPLETED'))""")
			.param("m", media.id())
			.param("u", user.userId())
			.query(Boolean.class)
			.single();
		if (placed) {
			return true;
		}
		if (this.adults.isChildAccount(user.userId()) || !this.adults.isVerifiedAdult(user.userId())) {
			return false;
		}
		String country = this.audience.homeCountry(user.userId());
		if (!this.settings.enabled(country) || !this.settings.groupClassesEnabled(country)) {
			return false;
		}
		boolean offered = this.jdbc.sql("select exists (select 1 from tutoring_group_classes c where c.approved_image_media_id = :m and c.tutor_id = :t "
				+ "and c.country_code = :country and " + GroupDirectoryService.OFFERED + ")")
			.param("m", media.id())
			.param("t", tutorId)
			.param("country", country)
			.param("now", Timestamp.from(this.clock.instant()))
			.param("homeOn", this.settings.homeEnabled(country))
			.query(Boolean.class)
			.single();
		return offered && this.listings.isContactable(tutorId);
	}

	@Override
	public boolean canManage(CurrentUser user, MediaInfo media) {
		if (!media.ownerId().equals(user.userId())) {
			return false;
		}
		return !this.jdbc.sql("select exists (select 1 from tutoring_group_classes where image_media_id = :m or approved_image_media_id = :m)")
			.param("m", media.id())
			.query(Boolean.class)
			.single();
	}

}
