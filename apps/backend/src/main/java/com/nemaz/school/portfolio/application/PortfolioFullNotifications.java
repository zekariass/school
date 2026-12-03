package com.nemaz.school.portfolio.application;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.notifications.NotificationRequest;
import com.nemaz.school.notifications.NotificationService;
import com.nemaz.school.portfolio.PortfolioCollectionReviewed;
import com.nemaz.school.portfolio.PortfolioCollectionSubmitted;
import com.nemaz.school.portfolio.PortfolioFeedbackGiven;
import com.nemaz.school.portfolio.application.PortfolioModels.CollectionRow;
import com.nemaz.school.portfolio.application.PortfolioModels.ItemRow;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioStatus;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * The notifications of the full portfolio (rule book P3, P10, P11): generic text only (never a title, a note, the feedback, a score
 * or a child's name), {@code data.path} {@code /portfolio/collections/{id}} or {@code /portfolio/items/{id}}. Nothing is sent for a
 * school that has not been given the full portfolio ({@code portfolio.full.enabled}, read again when the handler runs), and the
 * handlers are idempotent ({@code alreadyNotified}) because delivery is at least once. What is true is re-read: a collection or
 * item that was deleted or taken down meanwhile notifies nobody.
 */
@Component
class PortfolioFullNotifications {

	static final String COLLECTION_SUBMITTED = "PORTFOLIO_COLLECTION_SUBMITTED";

	static final String COLLECTION_REVIEWED = "PORTFOLIO_COLLECTION_REVIEWED";

	static final String FEEDBACK = "PORTFOLIO_FEEDBACK";

	private final NotificationService notifications;

	private final JdbcClient jdbc;

	private final PortfolioAudience audience;

	private final PortfolioSettings settings;

	PortfolioFullNotifications(NotificationService notifications, JdbcClient jdbc, PortfolioAudience audience, PortfolioSettings settings) {
		this.notifications = notifications;
		this.jdbc = jdbc;
		this.audience = audience;
		this.settings = settings;
	}

	/** The reviewing teachers of the collection's class (LEAD, CO_TEACHER, a matching SUBJECT_TEACHER) hear that a collection waits. */
	@ApplicationModuleListener
	void on(PortfolioCollectionSubmitted event) {
		CollectionRow row = this.audience.rawCollection(event.collectionId()).orElse(null);
		if (row == null || row.status() != PortfolioStatus.SUBMITTED || row.classId() == null || !this.settings.fullEnabled(row.schoolId())) {
			return;
		}
		List<UUID> teachers = this.jdbc.sql("""
				select distinct ct.teacher_id from class_teachers ct
				where ct.class_id = :class and ct.status = 'ACTIVE'
				  and (ct.role in ('LEAD', 'CO_TEACHER') or (ct.role = 'SUBJECT_TEACHER' and ct.subject_id = cast(:subject as uuid)))""")
			.param("class", row.classId())
			.param("subject", row.subjectId())
			.query(UUID.class)
			.list();
		notifyOnce(teachers, COLLECTION_SUBMITTED, "portfolio_collection_approval", event.approvalId(), row);
	}

	/** The student hears about the decision (never what it was). */
	@ApplicationModuleListener
	void on(PortfolioCollectionReviewed event) {
		CollectionRow row = this.audience.rawCollection(event.collectionId()).orElse(null);
		if (row == null || !this.settings.fullEnabled(row.schoolId())) {
			return;
		}
		notifyOnce(List.of(row.studentId()), COLLECTION_REVIEWED, "portfolio_collection_approval", event.approvalId(), row);
	}

	/** The student hears about a teacher's feedback (never its text or a score). */
	@ApplicationModuleListener
	void on(PortfolioFeedbackGiven event) {
		ItemRow item = this.audience.raw(event.itemId()).orElse(null);
		if (item == null || item.hidden() || !this.settings.fullEnabled(item.schoolId()) || item.studentId().equals(event.authorId())) {
			return;
		}
		boolean published = this.jdbc.sql("select exists (select 1 from portfolio_feedback where id = :id and status = 'PUBLISHED')")
			.param("id", event.feedbackId())
			.query(Boolean.class)
			.single();
		if (!published || this.notifications.alreadyNotified(item.studentId(), FEEDBACK, "portfolio_feedback", event.feedbackId())) {
			return;
		}
		this.notifications.notify(NotificationRequest.to(FEEDBACK, Set.of(item.studentId()))
			.school(item.schoolId())
			.source("portfolio_feedback", event.feedbackId())
			.path("/portfolio/items/" + item.id())
			.build());
	}

	private void notifyOnce(List<UUID> recipients, String type, String sourceType, UUID sourceId, CollectionRow row) {
		Set<UUID> fresh = new LinkedHashSet<>();
		for (UUID user : recipients) {
			if (!this.notifications.alreadyNotified(user, type, sourceType, sourceId)) {
				fresh.add(user);
			}
		}
		if (fresh.isEmpty()) {
			return;
		}
		this.notifications.notify(NotificationRequest.to(type, fresh)
			.school(row.schoolId())
			.source(sourceType, sourceId)
			.path("/portfolio/collections/" + row.id())
			.build());
	}

}
