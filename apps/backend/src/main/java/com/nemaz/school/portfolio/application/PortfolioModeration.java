package com.nemaz.school.portfolio.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.AccessControl;
import com.nemaz.school.common.security.AccessScope;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.moderation.ModerationTarget;
import com.nemaz.school.moderation.ReportTarget;
import com.nemaz.school.moderation.ReviewContent;
import com.nemaz.school.moderation.ReviewContent.Item;
import com.nemaz.school.moderation.TargetRef;
import com.nemaz.school.moderation.TargetTypes;
import com.nemaz.school.portfolio.application.PortfolioModels.ItemRow;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The portfolio's side of the moderation SPIs (docs/Safeguarding_Rules.md S1.1, S2.4, S3; docs/Portfolio_Rules.md, U-27).
 * <ul>
 * <li><b>May this reporter see it?</b> The one portfolio predicate, {@link PortfolioAudience#find} (the same SQL as the single read,
 * every list and gallery and the media policy: status, effective visibility, live guardian links), plus the feature switch. What a
 * person cannot see they cannot report, and a report of something unseen (a draft, a custody-restricted or revoked guardian, another
 * school, an item that was taken down, a deleted or unknown id) answers the same generic 404 as the content itself. The
 * <em>subject</em> of the case is the item's creator (the student, or the teacher who captured it), so a creator cannot report their
 * own item (409 {@code moderation.cannot_report_own}, like every target) while the student, a guardian or a classmate can report an
 * item a teacher captured.</li>
 * <li><b>Hide and remove never destroy anything.</b> They set {@code moderation_hidden_at} (and {@code moderation_case_id}); the
 * single predicate then lets only the item's creator read it, in lists, the single read, comments and the media policy alike, so
 * they cannot disagree. The status and the append-only history are not touched, so nobody can un-hide it by moving the workflow,
 * and the creator can neither change, send nor discuss it (409 {@code moderation.content_held}). A delete by the creator, or a
 * reviewer, of an item a case concerns keeps its text, comments and files (evidence hold).</li>
 * <li><b>The reviewer path</b> returns the reported item with its comments, in any state (hidden and deleted included); the
 * moderation module audits the read, and the school's moderators can read the files of an item a case concerns through the media
 * policy.</li>
 * </ul>
 * No text, name or id of the item travels anywhere but into the reviewer path's answer.
 */
@Component
class PortfolioModeration implements ReportTarget, ModerationTarget {

	private static final Set<String> TYPES = Set.of(TargetTypes.PORTFOLIO_ITEM);

	private final JdbcClient jdbc;

	private final PortfolioAudience audience;

	private final PortfolioSettings settings;

	private final AccessControl access;

	private final Clock clock;

	private final PortfolioStoryShares shares;

	PortfolioModeration(JdbcClient jdbc, PortfolioAudience audience, PortfolioSettings settings, AccessControl access, Clock clock,
			PortfolioStoryShares shares) {
		this.shares = shares;
		this.jdbc = jdbc;
		this.audience = audience;
		this.settings = settings;
		this.access = access;
		this.clock = clock;
	}

	@Override
	public Set<String> targetTypes() {
		return TYPES;
	}

	// ---------------------------------------------------------------------------------------------------------------
	// ReportTarget

	@Override
	@Transactional(readOnly = true)
	public Optional<TargetRef> resolveFor(CurrentUser reporter, String type, UUID id) {
		if (!TYPES.contains(type)) {
			return Optional.empty();
		}
		return this.audience.find(reporter, id)
			.filter((item) -> this.settings.featureEnabled(item.schoolId()))
			.filter((item) -> !item.hidden())
			.map(PortfolioModeration::ref);
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<TargetRef> describe(String type, UUID id) {
		return TYPES.contains(type) ? this.audience.raw(id).map(PortfolioModeration::ref) : Optional.empty();
	}

	private static TargetRef ref(ItemRow item) {
		return new TargetRef(TargetTypes.PORTFOLIO_ITEM, item.id(), item.schoolId(), item.createdBy());
	}

	/**
	 * A moderator of the item's school (school.moderation.manage) may read the files of an item a moderation case concerns, also
	 * while it is taken down or after its creator deleted it (the evidence hold keeps them); nobody else gets anything from here.
	 */
	boolean readsHeld(CurrentUser user, UUID itemId) {
		UUID schoolId = this.jdbc.sql("select school_id from portfolio_items where id = :id and moderation_case_id is not null")
			.param("id", itemId)
			.query(UUID.class)
			.optional()
			.orElse(null);
		return schoolId != null && this.access.can(user, Permissions.SCHOOL_MODERATION_MANAGE, AccessScope.school(schoolId));
	}

	// ---------------------------------------------------------------------------------------------------------------
	// ModerationTarget

	@Override
	@Transactional
	public void hold(String type, UUID id, UUID caseId) {
		this.jdbc.sql("update portfolio_items set moderation_case_id = :c where id = :id and moderation_case_id is null")
			.param("c", caseId)
			.param("id", id)
			.update();
	}

	@Override
	@Transactional
	public void takeDown(String type, UUID id, UUID caseId, UUID actorId, boolean removal) {
		// HIDE and REMOVE both set the moderation state; the case decides what it may restore. Already unavailable stays so.
		Timestamp now = Timestamp.from(this.clock.instant());
		this.jdbc.sql("""
				update portfolio_items set moderation_case_id = :c, moderation_hidden_at = coalesce(moderation_hidden_at, :now),
				       is_featured = false, updated_at = :now
				where id = :id""")
			.param("c", caseId)
			.param("now", now)
			.param("id", id)
			.update();
		// a hidden or removed item must not stay on the class story (rule book P6); a restore does not bring the post back, the item is shared again
		this.shares.withdraw(id, "MODERATION");
	}

	@Override
	@Transactional
	public void restore(String type, UUID id, UUID caseId, UUID actorId) {
		this.jdbc.sql("""
				update portfolio_items set moderation_hidden_at = null, updated_at = :now
				where id = :id and moderation_case_id = :c and moderation_hidden_at is not null""")
			.param("now", Timestamp.from(this.clock.instant()))
			.param("c", caseId)
			.param("id", id)
			.update();
	}

	@Override
	@Transactional(readOnly = true)
	public ReviewContent read(String type, UUID id) {
		List<Item> items = new ArrayList<>();
		this.jdbc.sql("""
				select created_by, student_id, title, description, reflection, text_content, status, deleted_at, created_at
				from portfolio_items where id = :id""")
			.param("id", id)
			.query((rs, i) -> {
				List<String> parts = new ArrayList<>();
				for (String column : List.of("title", "description", "reflection", "text_content")) {
					String text = rs.getString(column);
					if (text != null && !text.isBlank()) {
						parts.add(text);
					}
				}
				UUID creator = Rows.uuid(rs, "created_by");
				boolean student = creator.equals(Rows.uuid(rs, "student_id"));
				String status = (rs.getObject("deleted_at") != null) ? "DELETED" : rs.getString("status");
				return items.add(new Item("PORTFOLIO_ITEM", id, creator, student ? "STUDENT" : "TEACHER", String.join("\n\n", parts),
						status, mediaOf(id), Rows.instant(rs, "created_at"), true));
			})
			.list();
		if (!items.isEmpty()) {
			items.addAll(this.jdbc.sql("""
					select id, author_id, author_role, body, status, created_at from portfolio_comments
					where item_id = :i order by created_at, id limit 200""")
				.param("i", id)
				.query((rs, i) -> new Item("COMMENT", Rows.uuid(rs, "id"), Rows.uuid(rs, "author_id"), rs.getString("author_role"),
						rs.getString("body"), rs.getString("status"), List.of(), Rows.instant(rs, "created_at"), false))
				.list());
		}
		return ReviewContent.text(items);
	}

	private List<UUID> mediaOf(UUID itemId) {
		return this.jdbc.sql("select media_id from portfolio_attachments where item_id = :i order by sort_order, media_id")
			.param("i", itemId)
			.query(UUID.class)
			.list();
	}

}
