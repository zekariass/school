package com.nemaz.school.tutoring.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.identity.AdultConfirmation;
import com.nemaz.school.moderation.CaseDecided;
import com.nemaz.school.moderation.ModerationTarget;
import com.nemaz.school.moderation.ReportTarget;
import com.nemaz.school.moderation.ReviewContent;
import com.nemaz.school.moderation.TargetRef;
import com.nemaz.school.moderation.TargetTypes;
import com.nemaz.school.tutoring.application.ReviewModels.ReviewStatus;
import com.nemaz.school.tutoring.application.ReviewStore.Row;
import com.nemaz.school.tutors.TutorContacts;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The reviews' side of the moderation SPIs (M50, {@code TUTOR_REVIEW}, CLAUDE.md "a new owner of reportable content").
 * <ul>
 * <li><b>May this reporter see it?</b> The tutor the review is about, and any verified adult of the tutor's country who can read it in the
 * directory now (the tutor is listed and the reviews are shown: on in the country and at the minimum). A student's or managed account
 * never. Whoever cannot gets the same generic 404 as a review that does not exist. The subject of the case is the author (so an author
 * cannot report their own review, 409 {@code moderation.cannot_report_own}); the target has no school, so the case goes to the PLATFORM
 * queue.</li>
 * <li><b>Hide and remove never destroy anything.</b> They set {@code moderation_hidden_at} and {@code moderation_case_id} and move a
 * PUBLISHED review to HIDDEN_BY_MODERATION: every list, the average, the count and the tutor's own page read PUBLISHED only, so a hidden
 * review is gone from all of them at once (it counts neither for the rating nor for the minimum); the author still reads their own. The
 * tutor's reply goes with it. Nobody is notified of the take-down. A restore of a HIDE puts it back.</li>
 * <li><b>The reviewer path</b> returns the rating, the role label, the grade and subject labels, the words and the reply, in any state.</li>
 * </ul>
 * No text reaches an event, a log, an audit row or a notification from here.
 */
@Component
class ReviewModeration implements ReportTarget, ModerationTarget {

	private static final Set<String> TYPES = Set.of(TargetTypes.TUTOR_REVIEW);

	private final JdbcClient jdbc;

	private final ReviewStore store;

	private final ReviewDirectory directory;

	private final AdultConfirmation adults;

	private final TutorContacts tutors;

	private final Clock clock;

	ReviewModeration(JdbcClient jdbc, ReviewStore store, ReviewDirectory directory, AdultConfirmation adults, TutorContacts tutors, Clock clock) {
		this.jdbc = jdbc;
		this.store = store;
		this.directory = directory;
		this.adults = adults;
		this.tutors = tutors;
		this.clock = clock;
	}

	@Override
	public Set<String> targetTypes() {
		return TYPES;
	}

	private static TargetRef ref(Row r) {
		return new TargetRef(TargetTypes.TUTOR_REVIEW, r.id(), null, r.authorId());
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<TargetRef> resolveFor(CurrentUser reporter, String targetType, UUID targetId) {
		if (targetId == null || this.adults.isChildAccount(reporter.userId())) {
			return Optional.empty();
		}
		return this.store.find(targetId, false)
			.filter((r) -> r.status() == ReviewStatus.PUBLISHED && r.moderationHiddenAt() == null)
			.filter((r) -> r.tutorId() != null && (reporter.userId().equals(r.tutorId()) ? this.directory.shown(r.tutorId(), r.countryCode()) : readable(reporter, r)))
			.map(ReviewModeration::ref);
	}

	/** A verified adult of the tutor's country who may read the review in the directory now. */
	private boolean readable(CurrentUser reporter, Row r) {
		return this.tutors.inquirerCountry(reporter.userId()).filter((country) -> country.equals(r.countryCode())).isPresent()
				&& this.tutors.listingLive(r.tutorId()) && this.tutors.directoryOpenFor(r.tutorId()) && this.directory.shown(r.tutorId(), r.countryCode());
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<TargetRef> describe(String targetType, UUID targetId) {
		return this.store.find(targetId, false).map(ReviewModeration::ref);
	}

	@Override
	@Transactional
	public void hold(String targetType, UUID targetId, UUID caseId) {
		this.jdbc.sql("update tutor_reviews set moderation_case_id = :c where id = :id and moderation_case_id is null and status = 'PUBLISHED'").param("c", caseId).param("id", targetId).update();
	}

	@Override
	@Transactional
	public void takeDown(String targetType, UUID targetId, UUID caseId, UUID actorId, boolean removal) {
		Timestamp now = Timestamp.from(this.clock.instant());
		this.jdbc.sql("""
				update tutor_reviews set moderation_case_id = :c, moderation_hidden_at = coalesce(moderation_hidden_at, :now),
				       status = case when status = 'PUBLISHED' then 'HIDDEN_BY_MODERATION' else status end, updated_at = :now, version = version + 1
				 where id = :id""")
			.param("c", caseId)
			.param("now", now)
			.param("id", targetId)
			.update();
	}

	@Override
	@Transactional
	public void restore(String targetType, UUID targetId, UUID caseId, UUID actorId) {
		this.jdbc.sql("""
				update tutor_reviews set moderation_hidden_at = null, moderation_case_id = null, status = 'PUBLISHED', updated_at = :now, version = version + 1
				 where id = :id and moderation_case_id = :c and status = 'HIDDEN_BY_MODERATION'""")
			.param("now", Timestamp.from(this.clock.instant()))
			.param("c", caseId)
			.param("id", targetId)
			.update();
	}

	@Override
	@Transactional(readOnly = true)
	public ReviewContent read(String targetType, UUID targetId) {
		List<ReviewContent.Item> items = this.store.find(targetId, false).map((r) -> {
			StringBuilder text = new StringBuilder();
			text.append("rating=").append(r.rating()).append('\n');
			text.append("authorRole=").append(r.authorRole()).append('\n');
			text.append("grade=").append((r.grade() == null || r.grade().isEmpty()) ? "" : String.join(" / ", r.grade().values())).append('\n');
			text.append("ageBand=").append((r.ageBand() == null) ? "" : r.ageBand()).append('\n');
			text.append("subject=").append((r.subject() == null) ? "" : r.subject()).append('\n');
			text.append("TUTOR=").append(r.tutorId()).append('\n');
			text.append("review=").append((r.body() == null) ? "" : r.body());
			if (r.replyBody() != null) {
				text.append("\ntutorReply=").append(r.replyBody());
			}
			return new ReviewContent.Item(TargetTypes.TUTOR_REVIEW, r.id(), r.authorId(), r.authorRole().name(), text.toString(), r.status().name(), List.of(),
					r.createdAt(), true);
		}).stream().toList();
		return ReviewContent.text(items);
	}

	/**
	 * A case resolved without a take-down (NO_ACTION or WARN_USER): the evidence hold of the review ends, so its author may withdraw it again
	 * (idempotent: delivery is at least once; a review that a case hid keeps its hold).
	 */
	@ApplicationModuleListener
	void on(CaseDecided event) {
		if (!TargetTypes.TUTOR_REVIEW.equals(event.targetType()) || !("NO_ACTION".equals(event.decision()) || "WARN_USER".equals(event.decision()))) {
			return;
		}
		this.jdbc.sql("update tutor_reviews set moderation_case_id = null where id = :id and moderation_case_id = :c and moderation_hidden_at is null")
			.param("id", event.targetId())
			.param("c", event.caseId())
			.update();
	}

}
