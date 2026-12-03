package com.nemaz.school.portfolio.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.portfolio.PortfolioCollectionReviewed;
import com.nemaz.school.portfolio.PortfolioCollectionSubmitted;
import com.nemaz.school.portfolio.application.PortfolioCollectionWorkflow.CollectionMove;
import com.nemaz.school.portfolio.application.PortfolioModels.CollectionRow;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioCollectionRequest;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioCollectionType;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioCollectionUpdateRequest;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioCollectionView;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioDecision;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioReviewRequest;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioStatus;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioVisibility;
import com.nemaz.school.system.RateLimiter;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Collections a student curates and a teacher approves (rule book P10): a term, a project or a learning goal made of the student's
 * own items. The student creates and edits a DRAFT (or CHANGES_REQUESTED) collection and submits it; a reviewer of the collection's
 * class (the same people who review an item: the LEAD and CO teachers, the subject teacher of its subject, class managers, holders of
 * {@code school.portfolios.review}) approves, asks for changes or rejects it, and may only lower its audience. Only an APPROVED
 * collection reaches the student's own guardians. A change to an APPROVED collection goes through <em>reopen</em> (back to DRAFT).
 * A collection holds a student's text, so it is audited with ids, statuses and counts only and never appears in events or
 * notifications. The items in it keep their own rules (status, audience, consent): putting an item in a collection never
 * shows it to anybody new.
 */
@Service
public class PortfolioCollectionService {

	static final int COLLECTIONS_PER_DAY = 20;

	static final int MAX_ITEMS = 50;

	private final JdbcClient jdbc;

	private final PortfolioAccess access;

	private final PortfolioAudience audience;

	private final PortfolioItemService items;

	private final PortfolioCollectionViews views;

	private final PortfolioCollectionLedger ledger;

	private final PortfolioSettings settings;

	private final AuditLog audit;

	private final ApplicationEventPublisher events;

	private final RateLimiter limiter;

	private final Clock clock;

	PortfolioCollectionService(JdbcClient jdbc, PortfolioAccess access, PortfolioAudience audience, PortfolioItemService items,
			PortfolioCollectionViews views, PortfolioCollectionLedger ledger, PortfolioSettings settings, AuditLog audit,
			ApplicationEventPublisher events, RateLimiter limiter, Clock clock) {
		this.jdbc = jdbc;
		this.access = access;
		this.audience = audience;
		this.items = items;
		this.views = views;
		this.ledger = ledger;
		this.settings = settings;
		this.audit = audit;
		this.events = events;
		this.limiter = limiter;
		this.clock = clock;
	}

	// --- create and edit (the student) ---------------------------------------------------------------

	@Transactional
	public PortfolioCollectionView create(CurrentUser user, UUID schoolId, PortfolioCollectionRequest req) {
		this.access.requireStudentWriter(user, schoolId);
		this.access.requireFull(schoolId);
		this.limiter.consume("portfolio-collection-create", user.userId().toString(), COLLECTIONS_PER_DAY, Duration.ofDays(1),
				"portfolio.rate_limited", RateLimiter.FailureMode.OPEN);
		UUID studentId = user.userId();
		String title = PortfolioText.required(req.title(), PortfolioText.TITLE_MAX, "title");
		String description = PortfolioText.optional(req.description(), PortfolioText.DESCRIPTION_MAX, "description");
		UUID classId = this.items.classOf(studentId, schoolId, req.classId());
		this.items.requireSubject(schoolId, req.subjectId());
		PortfolioVisibility visibility = collectionVisibility(req.visibility());
		Set<UUID> itemIds = ownItems(schoolId, studentId, req.itemIds());
		UUID portfolioId = this.items.portfolioOf(studentId, schoolId);
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into portfolio_collections (id, portfolio_id, school_id, student_id, class_id, subject_id, created_by, title,
				  description, collection_type, status, visibility)
				values (:id, :portfolio, :school, :student, :class, :subject, :student, :title, :description, :type, 'DRAFT', :visibility)""")
			.param("id", id)
			.param("portfolio", portfolioId)
			.param("school", schoolId)
			.param("student", studentId)
			.param("class", classId)
			.param("subject", req.subjectId())
			.param("title", title)
			.param("description", description)
			.param("type", (req.collectionType() != null) ? req.collectionType().name() : PortfolioCollectionType.CUSTOM.name())
			.param("visibility", visibility.name())
			.update();
		replaceItems(id, schoolId, itemIds);
		this.audit.record(AuditEntry.of("portfolio.collection.create", AuditOutcome.SUCCESS)
			.target("portfolio_collection", id)
			.school(schoolId)
			.metadata("visibility", visibility.name())
			.metadata("itemCount", itemIds.size()));
		return view(user, id);
	}

	@Transactional
	public PortfolioCollectionView update(CurrentUser user, UUID schoolId, UUID collectionId, PortfolioCollectionUpdateRequest req) {
		CollectionRow row = studentCollection(user, schoolId, collectionId);
		row = lock(collectionId);
		if (row.status() != PortfolioStatus.DRAFT && row.status() != PortfolioStatus.CHANGES_REQUESTED) {
			throw ApiException.conflict("portfolio.invalid_state");
		}
		String title = (req.title() != null) ? PortfolioText.required(req.title(), PortfolioText.TITLE_MAX, "title") : row.title();
		String description = (req.description() != null)
				? PortfolioText.optional(req.description(), PortfolioText.DESCRIPTION_MAX, "description") : row.description();
		UUID classId = (req.classId() != null) ? this.items.classOf(row.studentId(), schoolId, req.classId()) : row.classId();
		UUID subjectId = row.subjectId();
		if (req.subjectId() != null) {
			this.items.requireSubject(schoolId, req.subjectId());
			subjectId = req.subjectId();
		}
		PortfolioVisibility visibility = (req.visibility() != null) ? collectionVisibility(req.visibility()) : row.visibility();
		PortfolioCollectionType type = (req.collectionType() != null) ? req.collectionType() : row.type();
		this.jdbc.sql("""
				update portfolio_collections set title = :title, description = :description, class_id = :class, subject_id = :subject,
				  visibility = :visibility, collection_type = :type, updated_at = :t, version = version + 1 where id = :id""")
			.param("title", title)
			.param("description", description)
			.param("class", classId)
			.param("subject", subjectId)
			.param("visibility", visibility.name())
			.param("type", type.name())
			.param("t", Timestamp.from(this.clock.instant()))
			.param("id", collectionId)
			.update();
		int count = -1;
		if (req.itemIds() != null) {
			Set<UUID> itemIds = ownItems(schoolId, row.studentId(), req.itemIds());
			replaceItems(collectionId, schoolId, itemIds);
			count = itemIds.size();
		}
		this.audit.record(AuditEntry.of("portfolio.collection.update", AuditOutcome.SUCCESS)
			.target("portfolio_collection", collectionId)
			.school(schoolId)
			.metadata("visibility", visibility.name())
			.metadata("itemsReplaced", count >= 0)
			.metadata("itemCount", count));
		return view(user, collectionId);
	}

	/** Takes an APPROVED collection back to DRAFT so that the student can change it; it leaves the guardians' view until approved again. */
	@Transactional
	public PortfolioCollectionView reopen(CurrentUser user, UUID schoolId, UUID collectionId) {
		CollectionRow row = studentCollection(user, schoolId, collectionId);
		row = lock(collectionId);
		PortfolioStatus to = PortfolioCollectionWorkflow.require(row.status(), CollectionMove.REOPEN);
		this.jdbc.sql("update portfolio_collections set status = 'DRAFT', updated_at = :t, version = version + 1 where id = :id")
			.param("t", Timestamp.from(this.clock.instant()))
			.param("id", collectionId)
			.update();
		this.ledger.append(collectionId, "REOPENED", row.status(), to, user.userId(), null);
		this.audit.record(AuditEntry.of("portfolio.collection.reopen", AuditOutcome.SUCCESS).target("portfolio_collection", collectionId).school(schoolId));
		return view(user, collectionId);
	}

	@Transactional
	public PortfolioCollectionView submit(CurrentUser user, UUID schoolId, UUID collectionId) {
		CollectionRow row = studentCollection(user, schoolId, collectionId);
		row = lock(collectionId);
		PortfolioStatus to = PortfolioCollectionWorkflow.require(row.status(), CollectionMove.SUBMIT);
		boolean hasItems = this.jdbc.sql("select exists (select 1 from portfolio_collection_items where collection_id = :id)")
			.param("id", collectionId)
			.query(Boolean.class)
			.single();
		if (!hasItems) {
			throw ApiException.badRequest("portfolio.collection_items_required");
		}
		Instant now = this.clock.instant();
		this.jdbc.sql("update portfolio_collections set status = 'SUBMITTED', submitted_at = :t, updated_at = :t, version = version + 1 where id = :id")
			.param("t", Timestamp.from(now))
			.param("id", collectionId)
			.update();
		UUID approval = this.ledger.append(collectionId, "SUBMITTED", row.status(), to, user.userId(), null);
		this.audit.record(AuditEntry.of("portfolio.collection.submit", AuditOutcome.SUCCESS).target("portfolio_collection", collectionId).school(schoolId));
		this.events.publishEvent(new PortfolioCollectionSubmitted(collectionId, schoolId, approval));
		return view(user, collectionId);
	}

	/** Deletes a collection (soft; its text is erased, its list of items dropped, the history stays): the student's own unreviewed one, or any non-draft one by a reviewer. */
	@Transactional
	public void delete(CurrentUser user, UUID schoolId, UUID collectionId) {
		this.access.requireSchool(user, schoolId);
		this.access.requireFull(schoolId);
		CollectionRow row = visible(user, schoolId, collectionId);
		boolean own = row.studentId().equals(user.userId()) && row.createdBy().equals(row.studentId())
				&& (row.status() == PortfolioStatus.DRAFT || row.status() == PortfolioStatus.SUBMITTED
						|| row.status() == PortfolioStatus.CHANGES_REQUESTED);
		boolean reviewer = row.status() != PortfolioStatus.DRAFT && this.audience.reviewsCollection(user, collectionId);
		if (!own && !reviewer) {
			throw ApiException.forbidden("portfolio.delete_not_allowed");
		}
		row = lock(collectionId);
		erase(row, user.userId());
		this.audit.record(AuditEntry.of("portfolio.collection.delete", AuditOutcome.SUCCESS)
			.target("portfolio_collection", collectionId)
			.school(schoolId)
			.metadata("status", row.status().name())
			.metadata("by", own ? "STUDENT" : "REVIEWER"));
	}

	/** The soft delete: tombstone row, text erased, the list of items dropped (also the hook of data-subject erasure and retention). */
	void erase(CollectionRow row, UUID actor) {
		this.ledger.append(row.id(), "DELETED", row.status(), null, actor, null);
		this.jdbc.sql("""
				update portfolio_collections set deleted_at = :now, deleted_by = :actor, title = null, description = null, updated_at = :now
				where id = :id""")
			.param("now", Timestamp.from(this.clock.instant()))
			.param("actor", actor)
			.param("id", row.id())
			.update();
		this.jdbc.sql("delete from portfolio_collection_items where collection_id = :id").param("id", row.id()).update();
	}

	// --- review (the collection's reviewers) ---------------------------------------------------------

	@Transactional
	public PortfolioCollectionView review(CurrentUser user, UUID schoolId, UUID collectionId, PortfolioReviewRequest req) {
		CollectionRow row = reviewable(user, schoolId, collectionId);
		row = lock(collectionId);
		CollectionMove move = switch (req.decision()) {
			case APPROVE -> CollectionMove.APPROVE;
			case REQUEST_CHANGES -> CollectionMove.REQUEST_CHANGES;
			case REJECT -> CollectionMove.REJECT;
		};
		PortfolioStatus to = PortfolioCollectionWorkflow.require(row.status(), move);
		String note = (req.decision() == PortfolioDecision.APPROVE) ? PortfolioText.optional(req.note(), PortfolioText.NOTE_MAX, "note")
				: PortfolioText.required(req.note(), PortfolioText.NOTE_MAX, "note");
		PortfolioVisibility visibility = row.visibility();
		if (req.visibility() != null) {
			if (req.visibility().rank() > row.visibility().rank()) {
				throw ApiException.badRequest("portfolio.visibility_raise_not_allowed");
			}
			visibility = req.visibility();
		}
		Instant now = this.clock.instant();
		this.jdbc.sql("""
				update portfolio_collections set status = :status, visibility = :visibility, reviewed_by = :user, reviewed_at = :t,
				  updated_at = :t, version = version + 1 where id = :id""")
			.param("status", to.name())
			.param("visibility", visibility.name())
			.param("user", user.userId())
			.param("t", Timestamp.from(now))
			.param("id", collectionId)
			.update();
		UUID approval = this.ledger.append(collectionId, to.name(), row.status(), to, user.userId(), note);
		this.audit.record(AuditEntry.of("portfolio.collection.review", AuditOutcome.SUCCESS)
			.target("portfolio_collection", collectionId)
			.school(schoolId)
			.metadata("decision", req.decision().name())
			.metadata("from", row.status().name())
			.metadata("to", to.name())
			.metadata("visibility", visibility.name())
			.metadata("visibilityLowered", visibility != row.visibility()));
		this.events.publishEvent(new PortfolioCollectionReviewed(collectionId, schoolId, row.studentId(), approval, to.name()));
		return view(user, collectionId);
	}

	/** Archives an APPROVED collection: the student or a reviewer. Hides it from the guardians. */
	@Transactional
	public PortfolioCollectionView archive(CurrentUser user, UUID schoolId, UUID collectionId, String rawNote) {
		this.access.requireSchool(user, schoolId);
		this.access.requireFull(schoolId);
		CollectionRow row = visible(user, schoolId, collectionId);
		boolean own = row.studentId().equals(user.userId());
		if (!own && !this.audience.reviewsCollection(user, collectionId)) {
			throw ApiException.forbidden("portfolio.access_denied");
		}
		row = lock(collectionId);
		PortfolioStatus to = PortfolioCollectionWorkflow.require(row.status(), CollectionMove.ARCHIVE);
		Instant now = this.clock.instant();
		this.jdbc.sql("""
				update portfolio_collections set status = 'ARCHIVED', archived_by = :user, archived_at = :t, updated_at = :t,
				  version = version + 1 where id = :id""")
			.param("user", user.userId())
			.param("t", Timestamp.from(now))
			.param("id", collectionId)
			.update();
		this.ledger.append(collectionId, "ARCHIVED", row.status(), to, user.userId(), PortfolioText.optional(rawNote, PortfolioText.NOTE_MAX, "note"));
		this.audit.record(AuditEntry.of("portfolio.collection.archive", AuditOutcome.SUCCESS)
			.target("portfolio_collection", collectionId)
			.school(schoolId)
			.metadata("by", own ? "STUDENT" : "REVIEWER"));
		return view(user, collectionId);
	}

	/** Brings an ARCHIVED collection back to APPROVED (reviewers only). */
	@Transactional
	public PortfolioCollectionView unarchive(CurrentUser user, UUID schoolId, UUID collectionId, String rawNote) {
		CollectionRow row = reviewable(user, schoolId, collectionId);
		row = lock(collectionId);
		PortfolioStatus to = PortfolioCollectionWorkflow.require(row.status(), CollectionMove.UNARCHIVE);
		this.jdbc.sql("""
				update portfolio_collections set status = 'APPROVED', archived_by = null, archived_at = null, updated_at = :t,
				  version = version + 1 where id = :id""")
			.param("t", Timestamp.from(this.clock.instant()))
			.param("id", collectionId)
			.update();
		this.ledger.append(collectionId, "UNARCHIVED", row.status(), to, user.userId(), PortfolioText.optional(rawNote, PortfolioText.NOTE_MAX, "note"));
		this.audit.record(AuditEntry.of("portfolio.collection.unarchive", AuditOutcome.SUCCESS).target("portfolio_collection", collectionId).school(schoolId));
		return view(user, collectionId);
	}

	// --- helpers -----------------------------------------------------------------------------------

	/** A collection of the caller as its student: 404 when not visible, 403 for others, 403 while students may not write. */
	private CollectionRow studentCollection(CurrentUser user, UUID schoolId, UUID collectionId) {
		this.access.requireSchool(user, schoolId);
		this.access.requireFull(schoolId);
		CollectionRow row = visible(user, schoolId, collectionId);
		if (!row.studentId().equals(user.userId()) || !row.createdBy().equals(row.studentId())) {
			throw ApiException.forbidden("portfolio.access_denied");
		}
		this.access.requireStudentWriter(user, schoolId);
		return row;
	}

	/** The collection as seen by a reviewer: 404 when not visible, 403 when visible but not reviewable by the caller. */
	private CollectionRow reviewable(CurrentUser user, UUID schoolId, UUID collectionId) {
		this.access.requireSchool(user, schoolId);
		this.access.requireFull(schoolId);
		CollectionRow row = visible(user, schoolId, collectionId);
		if (!this.audience.reviewsCollection(user, collectionId)) {
			throw ApiException.forbidden("portfolio.review_not_allowed");
		}
		return row;
	}

	private CollectionRow visible(CurrentUser user, UUID schoolId, UUID collectionId) {
		return this.audience.findCollection(user, collectionId)
			.filter((c) -> c.schoolId().equals(schoolId))
			.orElseThrow(() -> ApiException.notFound("portfolio.collection_not_found"));
	}

	/** Locks the row and returns it as it is now (another request may have moved it since it was read). */
	private CollectionRow lock(UUID collectionId) {
		this.jdbc.sql("select id from portfolio_collections where id = :id for update").param("id", collectionId).query(UUID.class).optional();
		return this.audience.rawCollection(collectionId).orElseThrow(() -> ApiException.notFound("portfolio.collection_not_found"));
	}

	private PortfolioCollectionView view(CurrentUser user, UUID collectionId) {
		CollectionRow row = this.audience.rawCollection(collectionId).orElseThrow(() -> ApiException.notFound("portfolio.collection_not_found"));
		return this.views.view(user, row);
	}

	/** A collection is for the student, the teachers and the family: CLASS and SCHOOL are 400 (restrictive: a collection has no report path). */
	private static PortfolioVisibility collectionVisibility(PortfolioVisibility requested) {
		if (requested == null) {
			return PortfolioVisibility.GUARDIANS;
		}
		if (requested.rank() > PortfolioVisibility.GUARDIANS.rank()) {
			throw ApiException.badRequest("portfolio.collection_visibility_invalid");
		}
		return requested;
	}

	/** The student's own, not deleted items among the ids (at most 50); anything else is 400 {@code portfolio.collection_item_invalid}. */
	private Set<UUID> ownItems(UUID schoolId, UUID studentId, List<UUID> requested) {
		Set<UUID> ids = new LinkedHashSet<>((requested != null) ? requested : List.of());
		if (ids.size() > MAX_ITEMS) {
			throw ApiException.badRequest("portfolio.collection_too_many_items", MAX_ITEMS);
		}
		if (ids.isEmpty()) {
			return ids;
		}
		int found = this.jdbc.sql("""
				select count(*) from portfolio_items where id in (:ids) and student_id = :student and school_id = :school
				  and deleted_at is null and moderation_hidden_at is null""")
			.param("ids", ids)
			.param("student", studentId)
			.param("school", schoolId)
			.query(Integer.class)
			.single();
		if (found != ids.size()) {
			throw ApiException.badRequest("portfolio.collection_item_invalid");
		}
		return ids;
	}

	private void replaceItems(UUID collectionId, UUID schoolId, Set<UUID> itemIds) {
		this.jdbc.sql("delete from portfolio_collection_items where collection_id = :id").param("id", collectionId).update();
		short order = 0;
		for (UUID item : itemIds) {
			this.jdbc.sql("insert into portfolio_collection_items (collection_id, item_id, school_id, sort_order) values (:c, :i, :s, :o)")
				.param("c", collectionId)
				.param("i", item)
				.param("s", schoolId)
				.param("o", order++)
				.update();
		}
	}

}
