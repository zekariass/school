package com.nemaz.school.tutors.application;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.moderation.CaseDecided;
import com.nemaz.school.moderation.CaseSuspensionLifted;
import com.nemaz.school.moderation.ModerationTarget;
import com.nemaz.school.moderation.ReportTarget;
import com.nemaz.school.moderation.ReviewContent;
import com.nemaz.school.moderation.TargetRef;
import com.nemaz.school.moderation.TargetTypes;
import com.nemaz.school.tutors.TutorListingStatus;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The tutors side of the moderation SPIs (M27a, Messaging_Rules R14.7, Database_Design §4.27): a <b>tutor profile</b> is reportable
 * by an adult who may see it (in the directory of their own country, or because they contacted the tutor), never by a child account.
 * The target has no school, so its case goes to the PLATFORM moderation queue. A confirmed case (HIDE or REMOVE, or a suspension of
 * the tutor's account) suspends the listing at once, which closes every open inquiry of the tutor ({@code TutorListingChanged} SUSPENDED);
 * nothing is deleted. A restore of a hidden profile returns the listing to what it was (a changed text goes back to review). The
 * case-bound read shows the listing text the families saw (headline, bio, photo id).
 */
@Component
class TutorModeration implements ReportTarget, ModerationTarget {

	private static final Set<String> TYPES = Set.of(TargetTypes.TUTOR_PROFILE);

	private final JdbcClient jdbc;

	private final TutorDirectoryAccess directory;

	private final TutorListingStatus listings;

	private final TutorContactService contacts;

	TutorModeration(JdbcClient jdbc, TutorDirectoryAccess directory, TutorListingStatus listings, TutorContactService contacts) {
		this.jdbc = jdbc;
		this.directory = directory;
		this.listings = listings;
		this.contacts = contacts;
	}

	@Override
	public Set<String> targetTypes() {
		return TYPES;
	}

	private boolean exists(UUID tutorId) {
		return this.jdbc.sql("select exists (select 1 from tutor_profiles where user_id = :t)").param("t", tutorId).query(Boolean.class).single();
	}

	private static TargetRef ref(UUID tutorId) {
		return new TargetRef(TargetTypes.TUTOR_PROFILE, tutorId, null, tutorId);
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<TargetRef> resolveFor(CurrentUser reporter, String targetType, UUID targetId) {
		if (targetId == null || reporter.userId().equals(targetId) || !exists(targetId) || this.directory.studentAccount(reporter.userId())) {
			return Optional.empty();
		}
		boolean contacted = this.jdbc.sql("select exists (select 1 from tutor_inquiries where inquirer_id = :u and tutor_id = :t)")
			.param("u", reporter.userId())
			.param("t", targetId)
			.query(Boolean.class)
			.single();
		if (contacted) {
			return Optional.of(ref(targetId));
		}
		boolean sameCountry = this.jdbc.sql("select country_code from tutor_profiles where user_id = :t")
			.param("t", targetId)
			.query(String.class)
			.optional()
			.map((c) -> c.trim().equals(this.directory.countryOf(reporter.userId())))
			.orElse(false);
		if (sameCountry && this.directory.mayBrowse(reporter.userId()) && this.listings.isContactable(targetId)) {
			return Optional.of(ref(targetId));
		}
		return Optional.empty();
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<TargetRef> describe(String targetType, UUID targetId) {
		return (targetId != null && exists(targetId)) ? Optional.of(ref(targetId)) : Optional.empty();
	}

	@Override
	@Transactional
	public void hold(String targetType, UUID targetId, UUID caseId) {
		this.jdbc.sql("update tutor_profiles set moderation_case_id = :c where user_id = :t and moderation_case_id is null")
			.param("c", caseId)
			.param("t", targetId)
			.update();
	}

	@Override
	@Transactional
	public void takeDown(String targetType, UUID targetId, UUID caseId, UUID actorId, boolean removal) {
		this.contacts.suspendForCase(targetId, caseId);
	}

	@Override
	@Transactional
	public void restore(String targetType, UUID targetId, UUID caseId, UUID actorId) {
		this.contacts.liftCaseSuspension(targetId, caseId);
	}

	@Override
	@Transactional(readOnly = true)
	public ReviewContent read(String targetType, UUID targetId) {
		List<ReviewContent.Item> items = this.jdbc.sql("""
				select user_id, headline, bio, listing_status, photo_media_id, created_at from tutor_profiles where user_id = :t""")
			.param("t", targetId)
			.query((rs, i) -> {
				String headline = rs.getString("headline");
				String bio = rs.getString("bio");
				String text = ((headline != null) ? headline : "") + ((bio != null) ? "\n\n" + bio : "");
				UUID photo = Rows.uuid(rs, "photo_media_id");
				return new ReviewContent.Item(TargetTypes.TUTOR_PROFILE, targetId, targetId, "TUTOR", text, rs.getString("listing_status"),
						(photo != null) ? List.of(photo) : List.of(), Rows.instant(rs, "created_at"), true);
			})
			.list();
		return ReviewContent.text(items);
	}

	/** A case about the tutor's profile that suspended the tutor's account also suspends the listing (idempotent). */
	/** The account suspension a profile case decided was lifted: the listing suspension of that case is lifted too. */
	@ApplicationModuleListener
	void on(CaseSuspensionLifted event) {
		if (TargetTypes.TUTOR_PROFILE.equals(event.targetType())) {
			this.contacts.liftCaseSuspension(event.targetId(), event.caseId());
		}
	}

	@ApplicationModuleListener
	void on(CaseDecided event) {
		if (!TargetTypes.TUTOR_PROFILE.equals(event.targetType())) {
			return;
		}
		if ("SUSPEND_USER".equals(event.decision())) {
			this.contacts.suspendForCase(event.targetId(), event.caseId());
		}
		else if ("NO_ACTION".equals(event.decision()) || "WARN_USER".equals(event.decision())) {
			// resolved without a takedown: the evidence hold of this case ends
			this.contacts.releaseHold(event.targetId(), event.caseId());
		}
	}

}
