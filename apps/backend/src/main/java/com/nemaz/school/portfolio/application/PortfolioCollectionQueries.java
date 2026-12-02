package com.nemaz.school.portfolio.application;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.academic.ClassAccess.ClassRef;
import com.nemaz.school.academic.SqlFragment;
import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.portfolio.application.PortfolioCollectionViews.Relation;
import com.nemaz.school.portfolio.application.PortfolioModels.CollectionRow;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioCollectionView;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioHistoryEntry;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioStatus;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads and lists of collections (rule book P10). Every list is filtered in SQL by {@link PortfolioAudience#viewableCollection} (the
 * same predicate as the single read), keyset paged, and shown through {@link PortfolioCollectionViews}. A school, student, class
 * or collection the caller cannot see is 404; a member who may not use the list is 403; a school that has not been given the full
 * portfolio is 403 {@code portfolio.full_disabled}.
 */
@Service
@Transactional(readOnly = true)
public class PortfolioCollectionQueries {

	private final JdbcClient jdbc;

	private final PortfolioAccess access;

	private final PortfolioAudience audience;

	private final PortfolioCollectionViews views;

	private final PortfolioCollectionLedger ledger;

	private final PortfolioQueries queries;

	private final AuditLog audit;

	PortfolioCollectionQueries(JdbcClient jdbc, PortfolioAccess access, PortfolioAudience audience, PortfolioCollectionViews views,
			PortfolioCollectionLedger ledger, PortfolioQueries queries, AuditLog audit) {
		this.jdbc = jdbc;
		this.access = access;
		this.audience = audience;
		this.views = views;
		this.ledger = ledger;
		this.queries = queries;
		this.audit = audit;
	}

	/** One collection with the items the caller may see. Oversight reads (only through {@code school.portfolios.review}) are audited (spec 131). */
	@Transactional
	public PortfolioCollectionView get(CurrentUser user, UUID schoolId, UUID collectionId) {
		CollectionRow row = visible(user, schoolId, collectionId);
		if (this.audience.oversightOnlyCollection(user, collectionId)) {
			this.audit.record(AuditEntry.of("portfolio.collection.read_oversight", AuditOutcome.SUCCESS)
				.target("portfolio_collection", collectionId)
				.school(schoolId));
		}
		return this.views.view(user, row);
	}

	/** The status history: the student and the reviewers only. */
	public List<PortfolioHistoryEntry> history(CurrentUser user, UUID schoolId, UUID collectionId) {
		CollectionRow row = visible(user, schoolId, collectionId);
		Relation rel = this.views.relations(user, List.of(row)).getFirst();
		if (!rel.self() && !rel.reviewer()) {
			throw ApiException.forbidden("portfolio.history_not_allowed");
		}
		return this.ledger.history(row);
	}

	/** A student's collections: for the student, their own guardians (APPROVED only), their teachers and reviewers; everybody else gets 404. */
	public CursorPage<PortfolioCollectionView> ofStudent(CurrentUser user, UUID schoolId, UUID studentId, PortfolioStatus status,
			String cursor, Integer limit) {
		this.access.requireSchool(user, schoolId);
		this.access.requireFull(schoolId);
		if (!this.queries.mayOpenPortfolioOf(user, schoolId, studentId)) {
			throw ApiException.notFound("student.not_found");
		}
		Map<String, Object> params = new HashMap<>();
		String where = "c.school_id = :q_school and c.student_id = :q_student";
		params.put("q_school", schoolId);
		params.put("q_student", studentId);
		if (status != null) {
			where += " and c.status = :q_status";
			params.put("q_status", status.name());
		}
		return newestFirst(user, schoolId, where, params, cursor, limit);
	}

	/** SUBMITTED collections of the class, oldest first, for its reviewers (a reviewer sees only what the collection's rule shows them). */
	public CursorPage<PortfolioCollectionView> reviewQueue(CurrentUser user, UUID schoolId, UUID classId, String cursor, Integer limit) {
		this.access.requireSchool(user, schoolId);
		this.access.requireFull(schoolId);
		ClassRef ref = this.access.viewableClass(user, schoolId, classId);
		if (!this.access.reviewsClass(user, ref)) {
			throw ApiException.forbidden("portfolio.review_not_allowed");
		}
		SqlFragment reviewers = this.audience.reviewers(user, "c");
		SqlFragment visible = this.audience.viewableCollection(user, "c", List.of(schoolId));
		int size = Cursors.clampLimit(limit);
		Map<String, Object> params = new HashMap<>(visible.params());
		params.putAll(reviewers.params());
		params.put("q_class", classId);
		String position = "";
		if (cursor != null) {
			List<String> parts = Cursors.decode(cursor, 2);
			try {
				params.put("q_at", Timestamp.from(Instant.parse(parts.get(0))));
				params.put("q_id", UUID.fromString(parts.get(1)));
			}
			catch (RuntimeException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
			position = " and (c.submitted_at, c.id) > (:q_at, :q_id)";
		}
		List<CollectionRow> rows = this.jdbc.sql("select " + PortfolioRows.COLLECTION_COLUMNS + " from portfolio_collections c where c.class_id = :q_class"
				+ " and c.status = 'SUBMITTED' and (" + visible.sql() + ") and (" + reviewers.sql() + ")" + position
				+ " order by c.submitted_at, c.id limit " + (size + 1))
			.params(params)
			.query(PortfolioRows::collection)
			.list();
		CursorPage<CollectionRow> page = CursorPage.fromOverfetch(rows, size,
				(r) -> Cursors.encode(r.submittedAt().toString(), r.id().toString()));
		return new CursorPage<>(this.views.views(user, page.items(), false), page.nextCursor());
	}

	// --- helpers -----------------------------------------------------------------------------------

	private CollectionRow visible(CurrentUser user, UUID schoolId, UUID collectionId) {
		this.access.requireSchool(user, schoolId);
		this.access.requireFull(schoolId);
		return this.audience.findCollection(user, collectionId)
			.filter((c) -> c.schoolId().equals(schoolId))
			.orElseThrow(() -> ApiException.notFound("portfolio.collection_not_found"));
	}

	/** Newest first by id (UUIDv7 ids are creation order), keyset paged. */
	private CursorPage<PortfolioCollectionView> newestFirst(CurrentUser user, UUID schoolId, String where, Map<String, Object> params,
			String cursor, Integer limit) {
		SqlFragment visible = this.audience.viewableCollection(user, "c", List.of(schoolId));
		int size = Cursors.clampLimit(limit);
		Map<String, Object> all = new HashMap<>(visible.params());
		all.putAll(params);
		String position = "";
		if (cursor != null) {
			try {
				all.put("q_after", UUID.fromString(Cursors.decode(cursor, 1).getFirst()));
			}
			catch (IllegalArgumentException ex) {
				throw ApiException.badRequest("invalid_cursor");
			}
			position = " and c.id < :q_after";
		}
		List<CollectionRow> rows = this.jdbc.sql("select " + PortfolioRows.COLLECTION_COLUMNS + " from portfolio_collections c where (" + where
				+ ") and (" + visible.sql() + ")" + position + " order by c.id desc limit " + (size + 1))
			.params(all)
			.query(PortfolioRows::collection)
			.list();
		CursorPage<CollectionRow> page = CursorPage.fromOverfetch(rows, size, (r) -> Cursors.encode(r.id().toString()));
		return new CursorPage<>(this.views.views(user, page.items(), false), page.nextCursor());
	}

}
