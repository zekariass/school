package com.nemaz.school.portfolio.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.academic.SchoolPeople.PersonCard;
import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.grading.RubricCatalog;
import com.nemaz.school.grading.RubricCatalog.CriterionSnapshot;
import com.nemaz.school.grading.RubricCatalog.LevelSnapshot;
import com.nemaz.school.grading.RubricCatalog.RubricSnapshot;
import com.nemaz.school.portfolio.PortfolioFeedbackGiven;
import com.nemaz.school.portfolio.application.PortfolioModels.ItemRow;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioFeedbackRequest;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioFeedbackView;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioRubricScoreRequest;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioRubricScoreView;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioStatus;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioVisibility;
import com.nemaz.school.portfolio.application.PortfolioViews.Relation;
import com.nemaz.school.system.RateLimiter;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Formal teacher feedback on an item, optionally scored with a rubric of the school (rule book P11; M18a rubrics through the
 * {@link RubricCatalog} port). It is written by the item's reviewers (on a SUBMITTED or APPROVED item) and <b>read only by the
 * student, their own guardians and the item's reviewers</b>, never by classmates, however wide the item's audience is. The guardians
 * read it only on an APPROVED item whose effective visibility reaches them ({@link #readable}), the same rule for the single list,
 * the count shown on an item and the capability. A guardian cannot change or answer it (guardians have comments for that). The
 * rubric's criteria and the chosen levels are snapshots: a later change or deletion of the rubric never rewrites what a family
 * read. The author edits or retracts their own feedback (a retraction erases the text and the scores). Text and scores are a child's
 * educational record: audit rows carry ids and counts only, events ids only, notifications generic text.
 */
@Service
public class PortfolioFeedbackService {

	static final int FEEDBACK_PER_HOUR = 60;

	static final int FEEDBACK_MAX = 2000;

	static final int SCORE_COMMENT_MAX = 300;

	private final JdbcClient jdbc;

	private final PortfolioAccess access;

	private final PortfolioAudience audience;

	private final PortfolioViews views;

	private final PortfolioSettings settings;

	private final RubricCatalog rubrics;

	private final AuditLog audit;

	private final ApplicationEventPublisher events;

	private final RateLimiter limiter;

	private final Clock clock;

	PortfolioFeedbackService(JdbcClient jdbc, PortfolioAccess access, PortfolioAudience audience, PortfolioViews views,
			PortfolioSettings settings, RubricCatalog rubrics, AuditLog audit, ApplicationEventPublisher events, RateLimiter limiter,
			Clock clock) {
		this.jdbc = jdbc;
		this.access = access;
		this.audience = audience;
		this.views = views;
		this.settings = settings;
		this.rubrics = rubrics;
		this.audit = audit;
		this.events = events;
		this.limiter = limiter;
		this.clock = clock;
	}

	/**
	 * The one rule of who reads the feedback of an item (used by the list, the count on an item and the capabilities): the student and
	 * the reviewers always (they already see the item); an own guardian only while the item is APPROVED and its effective audience
	 * reaches the guardians; nobody else.
	 */
	static boolean readable(Relation rel, ItemRow item, PortfolioVisibility effective) {
		if (rel.self() || rel.reviewer()) {
			return true;
		}
		return rel.ownGuardian() && !item.hidden() && item.status() == PortfolioStatus.APPROVED
				&& effective.rank() >= PortfolioVisibility.GUARDIANS.rank();
	}

	/** The reviewers may give feedback on a SUBMITTED or APPROVED item that no moderation case took down. */
	static boolean writable(ItemRow item) {
		return !item.hidden() && (item.status() == PortfolioStatus.SUBMITTED || item.status() == PortfolioStatus.APPROVED);
	}

	private record Ctx(ItemRow item, Relation relation) {
	}

	private Ctx context(CurrentUser user, UUID schoolId, UUID itemId) {
		this.access.requireSchool(user, schoolId);
		this.access.requireFull(schoolId);
		ItemRow item = this.audience.find(user, itemId)
			.filter((i) -> i.schoolId().equals(schoolId))
			.orElseThrow(() -> ApiException.notFound("portfolio.item_not_found"));
		return new Ctx(item, this.views.relations(user, List.of(item)).getFirst());
	}

	// --- write ---------------------------------------------------------------------------------------

	@Transactional
	public PortfolioFeedbackView create(CurrentUser user, UUID schoolId, UUID itemId, PortfolioFeedbackRequest req) {
		Ctx c = context(user, schoolId, itemId);
		requireWriter(c);
		this.limiter.consume("portfolio-feedback", user.userId().toString(), FEEDBACK_PER_HOUR, Duration.ofHours(1),
				"portfolio.rate_limited", RateLimiter.FailureMode.OPEN);
		Content content = content(user, schoolId, req);
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into portfolio_feedback (id, item_id, school_id, author_id, body, rubric_id, rubric_title, score, max_score, created_at,
				  updated_at)
				values (:id, :item, :school, :author, :body, :rubric, :rubricTitle, :score, :max, :now, :now)""")
			.param("id", id)
			.param("item", itemId)
			.param("school", schoolId)
			.param("author", user.userId())
			.param("body", content.body())
			.param("rubric", content.rubricId())
			.param("rubricTitle", content.rubricTitle())
			.param("score", content.score())
			.param("max", content.max())
			.param("now", Timestamp.from(this.clock.instant()))
			.update();
		insertScores(id, content.lines());
		this.audit.record(AuditEntry.of("portfolio.feedback.create", AuditOutcome.SUCCESS)
			.target("portfolio_feedback", id)
			.school(schoolId)
			.metadata("itemId", itemId.toString())
			.metadata("withRubric", content.rubricId() != null)
			.metadata("criteria", content.lines().size()));
		this.events.publishEvent(new PortfolioFeedbackGiven(id, itemId, schoolId, user.userId()));
		return one(user, c, id);
	}

	/** The author replaces their feedback (text, rubric and scores): it keeps its place and records the time of the edit. */
	@Transactional
	public PortfolioFeedbackView update(CurrentUser user, UUID schoolId, UUID itemId, UUID feedbackId, PortfolioFeedbackRequest req) {
		Ctx c = context(user, schoolId, itemId);
		Row existing = find(itemId, feedbackId);
		requireAuthor(user, c, existing);
		requireWriter(c);
		Content content = content(user, schoolId, req);
		Instant now = this.clock.instant();
		this.jdbc.sql("""
				update portfolio_feedback set body = :body, rubric_id = :rubric, rubric_title = :rubricTitle, score = :score,
				  max_score = :max, edited_at = :now, updated_at = :now, version = version + 1 where id = :id""")
			.param("body", content.body())
			.param("rubric", content.rubricId())
			.param("rubricTitle", content.rubricTitle())
			.param("score", content.score())
			.param("max", content.max())
			.param("now", Timestamp.from(now))
			.param("id", feedbackId)
			.update();
		this.jdbc.sql("delete from portfolio_feedback_scores where feedback_id = :id").param("id", feedbackId).update();
		insertScores(feedbackId, content.lines());
		this.audit.record(AuditEntry.of("portfolio.feedback.update", AuditOutcome.SUCCESS)
			.target("portfolio_feedback", feedbackId)
			.school(schoolId)
			.metadata("itemId", itemId.toString())
			.metadata("withRubric", content.rubricId() != null)
			.metadata("criteria", content.lines().size()));
		return one(user, c, feedbackId);
	}

	/** The author withdraws their feedback: the text and the scores are erased, the row stays as a tombstone nobody reads. */
	@Transactional
	public void retract(CurrentUser user, UUID schoolId, UUID itemId, UUID feedbackId) {
		Ctx c = context(user, schoolId, itemId);
		Row existing = find(itemId, feedbackId);
		requireAuthor(user, c, existing);
		erase(feedbackId);
		this.audit.record(AuditEntry.of("portfolio.feedback.retract", AuditOutcome.SUCCESS)
			.target("portfolio_feedback", feedbackId)
			.school(schoolId)
			.metadata("itemId", itemId.toString()));
	}

	/** Erases one feedback's text, rubric snapshot and scores and marks it RETRACTED (also used when an item is erased). */
	void erase(UUID feedbackId) {
		this.jdbc.sql("""
				update portfolio_feedback set status = 'RETRACTED', body = null, rubric_id = null, rubric_title = null, score = null,
				  max_score = null, retracted_at = :now, updated_at = :now where id = :id""")
			.param("now", Timestamp.from(this.clock.instant()))
			.param("id", feedbackId)
			.update();
		this.jdbc.sql("delete from portfolio_feedback_scores where feedback_id = :id").param("id", feedbackId).update();
	}

	// --- read ----------------------------------------------------------------------------------------

	/** The item's PUBLISHED feedback, oldest first: for the student, their own guardians (an APPROVED, guardian-visible item only) and the reviewers. */
	@Transactional(readOnly = true)
	public CursorPage<PortfolioFeedbackView> list(CurrentUser user, UUID schoolId, UUID itemId, String cursor, Integer limit) {
		Ctx c = context(user, schoolId, itemId);
		if (!readable(c.relation(), c.item(), this.settings.effective(c.item().visibility(), schoolId))) {
			throw ApiException.forbidden("portfolio.feedback_not_allowed");
		}
		int size = Cursors.clampLimit(limit);
		UUID after = (cursor == null) ? null : parse(cursor);
		List<Row> rows = this.jdbc.sql("""
				select id, author_id, body, rubric_id, rubric_title, score, max_score, status, created_at, edited_at from portfolio_feedback
				where item_id = :item and status = 'PUBLISHED' and (cast(:after as uuid) is null or id > cast(:after as uuid))
				order by id limit :limit""")
			.param("item", itemId)
			.param("after", after)
			.param("limit", size + 1)
			.query(PortfolioFeedbackService::row)
			.list();
		CursorPage<Row> page = CursorPage.fromOverfetch(rows, size, (r) -> Cursors.encode(r.id().toString()));
		return new CursorPage<>(toViews(user, c, page.items()), page.nextCursor());
	}

	/** How many PUBLISHED feedbacks each of the items has (the caller applies {@link #readable}). */
	Map<UUID, Integer> counts(List<UUID> itemIds) {
		Map<UUID, Integer> counts = new HashMap<>();
		if (itemIds.isEmpty()) {
			return counts;
		}
		record Count(UUID item, int n) {
		}
		this.jdbc.sql("select item_id, count(*) as n from portfolio_feedback where item_id in (:ids) and status = 'PUBLISHED' group by item_id")
			.param("ids", itemIds)
			.query((rs, i) -> new Count(Rows.uuid(rs, "item_id"), rs.getInt("n")))
			.list()
			.forEach((n) -> counts.put(n.item(), n.n()));
		return counts;
	}

	// --- helpers -------------------------------------------------------------------------------------

	private void requireWriter(Ctx c) {
		if (!c.relation().reviewer()) {
			throw ApiException.forbidden("portfolio.review_not_allowed");
		}
		if (c.item().hidden()) {
			throw ApiException.conflict("moderation.content_held");
		}
		if (!writable(c.item())) {
			throw ApiException.conflict("portfolio.feedback_not_available");
		}
	}

	private void requireAuthor(CurrentUser user, Ctx c, Row row) {
		if (!c.relation().reviewer()) {
			throw ApiException.forbidden("portfolio.review_not_allowed");
		}
		if (!row.authorId().equals(user.userId())) {
			throw ApiException.forbidden("portfolio.feedback_edit_not_allowed");
		}
	}

	/** One chosen level of a criterion, as it will be stored. */
	private record Line(CriterionSnapshot criterion, LevelSnapshot level, String comment, int order) {
	}

	/** The cleaned and checked content of a feedback. */
	private record Content(String body, UUID rubricId, String rubricTitle, BigDecimal score, BigDecimal max, List<Line> lines) {
	}

	private Content content(CurrentUser user, UUID schoolId, PortfolioFeedbackRequest req) {
		String body = PortfolioText.optional(req.body(), FEEDBACK_MAX, "feedback");
		List<PortfolioRubricScoreRequest> scores = (req.scores() != null) ? req.scores() : List.of();
		if (req.rubricId() == null) {
			if (!scores.isEmpty()) {
				throw ApiException.badRequest("portfolio.feedback_scores_invalid");
			}
			if (body == null) {
				throw ApiException.badRequest("portfolio.feedback_required");
			}
			return new Content(body, null, null, null, null, List.of());
		}
		RubricSnapshot rubric = this.rubrics.usable(user, schoolId, req.rubricId())
			.orElseThrow(() -> ApiException.badRequest("portfolio.rubric_invalid"));
		if (rubric.criteria().isEmpty() || scores.size() != rubric.criteria().size()) {
			throw ApiException.badRequest("portfolio.feedback_scores_invalid");
		}
		Map<UUID, PortfolioRubricScoreRequest> byCriterion = new LinkedHashMap<>();
		for (PortfolioRubricScoreRequest s : scores) {
			if (byCriterion.put(s.criterionId(), s) != null) {
				throw ApiException.badRequest("portfolio.feedback_scores_invalid");
			}
		}
		List<Line> lines = new ArrayList<>();
		BigDecimal total = BigDecimal.ZERO;
		int order = 1;
		for (CriterionSnapshot criterion : rubric.criteria()) {
			PortfolioRubricScoreRequest chosen = byCriterion.get(criterion.id());
			LevelSnapshot level = (chosen == null) ? null
					: criterion.levels().stream().filter((l) -> l.id().equals(chosen.levelId())).findFirst().orElse(null);
			if (level == null) {
				throw ApiException.badRequest("portfolio.feedback_scores_invalid");
			}
			String comment = PortfolioText.optional(chosen.comment(), SCORE_COMMENT_MAX, "feedback_comment");
			lines.add(new Line(criterion, level, comment, order++));
			total = total.add(level.points().multiply(criterion.weight()));
		}
		return new Content(body, rubric.id(), rubric.title(), total.setScale(2, RoundingMode.HALF_UP),
				rubric.maxScore().setScale(2, RoundingMode.HALF_UP), lines);
	}

	private void insertScores(UUID feedbackId, List<Line> lines) {
		for (Line line : lines) {
			this.jdbc.sql("""
					insert into portfolio_feedback_scores (feedback_id, criterion_id, level_id, criterion_title, level_label, weight, points,
					  max_points, comment, sort_order)
					values (:feedback, :criterion, :level, :criterionTitle, :levelLabel, :weight, :points, :maxPoints, :comment, :order)""")
				.param("feedback", feedbackId)
				.param("criterion", line.criterion().id())
				.param("level", line.level().id())
				.param("criterionTitle", line.criterion().title())
				.param("levelLabel", line.level().label())
				.param("weight", line.criterion().weight())
				.param("points", line.level().points())
				.param("maxPoints", line.criterion().maxPoints())
				.param("comment", line.comment())
				.param("order", line.order())
				.update();
		}
	}

	private record Row(UUID id, UUID authorId, String body, UUID rubricId, String rubricTitle, BigDecimal score, BigDecimal max,
			String status, Instant createdAt, Instant editedAt) {
	}

	private static Row row(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		return new Row(Rows.uuid(rs, "id"), Rows.uuid(rs, "author_id"), rs.getString("body"), Rows.uuid(rs, "rubric_id"),
				rs.getString("rubric_title"), rs.getBigDecimal("score"), rs.getBigDecimal("max_score"), rs.getString("status"),
				Rows.instant(rs, "created_at"), Rows.instant(rs, "edited_at"));
	}

	private Row find(UUID itemId, UUID feedbackId) {
		return this.jdbc.sql("""
				select id, author_id, body, rubric_id, rubric_title, score, max_score, status, created_at, edited_at from portfolio_feedback
				where id = :id and item_id = :item and status = 'PUBLISHED'""")
			.param("id", feedbackId)
			.param("item", itemId)
			.query(PortfolioFeedbackService::row)
			.optional()
			.orElseThrow(() -> ApiException.notFound("portfolio.feedback_not_found"));
	}

	private PortfolioFeedbackView one(CurrentUser user, Ctx c, UUID feedbackId) {
		Row r = find(c.item().id(), feedbackId);
		return toViews(user, c, List.of(r)).getFirst();
	}

	private List<PortfolioFeedbackView> toViews(CurrentUser user, Ctx c, List<Row> rows) {
		if (rows.isEmpty()) {
			return List.of();
		}
		Map<UUID, PersonCard> cards = this.access.people().cards(rows.stream().map(Row::authorId).distinct().toList());
		Map<UUID, List<PortfolioRubricScoreView>> scores = new HashMap<>();
		this.jdbc.sql("""
				select feedback_id, criterion_id, level_id, criterion_title, level_label, weight, points, max_points, comment
				from portfolio_feedback_scores where feedback_id in (:ids) order by feedback_id, sort_order""")
			.param("ids", rows.stream().map(Row::id).toList())
			.query((rs, i) -> {
				scores.computeIfAbsent(Rows.uuid(rs, "feedback_id"), (k) -> new ArrayList<>())
					.add(new PortfolioRubricScoreView(Rows.uuid(rs, "criterion_id"), rs.getString("criterion_title"), Rows.uuid(rs, "level_id"),
							rs.getString("level_label"), rs.getBigDecimal("weight"), rs.getBigDecimal("points"), rs.getBigDecimal("max_points"),
							rs.getString("comment")));
				return 0;
			})
			.list();
		return rows.stream().map((r) -> {
			boolean mine = r.authorId().equals(user.userId());
			boolean mayChange = mine && c.relation().reviewer() && writable(c.item());
			PersonCard card = cards.get(r.authorId());
			return new PortfolioFeedbackView(r.id(), (card != null) ? card.displayName() : null, r.body(), r.rubricId(), r.rubricTitle(), r.score(),
					r.max(), scores.getOrDefault(r.id(), List.of()), r.status(), mine, mayChange, mine && c.relation().reviewer(),
					r.createdAt(), r.editedAt());
		}).toList();
	}

	private static UUID parse(String cursor) {
		try {
			return UUID.fromString(Cursors.decode(cursor, 1).getFirst());
		}
		catch (IllegalArgumentException ex) {
			throw ApiException.badRequest("invalid_cursor");
		}
	}

}
