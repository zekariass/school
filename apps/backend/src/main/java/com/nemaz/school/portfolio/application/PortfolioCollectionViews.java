package com.nemaz.school.portfolio.application;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.academic.SchoolPeople.PersonCard;
import com.nemaz.school.academic.SqlFragment;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.portfolio.application.PortfolioModels.CollectionRow;
import com.nemaz.school.portfolio.application.PortfolioModels.ItemRow;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioCollectionCapabilities;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioCollectionView;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioItemView;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioStatus;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioStudentView;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioVisibility;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Builds what a viewer is shown of collections (rule book P10). The viewer's relation to each collection (the student, a reviewer,
 * the student's own guardian) decides the review note and the controls. The items inside are never decided here: a collection lists
 * only the items the viewer may see through {@link PortfolioAudience#viewable} (the item's own rule, so a collection can never show
 * more than the item would) and shows them through {@link PortfolioViews} (consent withholding included). Students appear with BASIC
 * data only.
 */
@Component
@Transactional(readOnly = true)
public class PortfolioCollectionViews {

	private final PortfolioAudience audience;

	private final PortfolioAccess access;

	private final PortfolioViews itemViews;

	private final PortfolioSettings settings;

	private final JdbcClient jdbc;

	PortfolioCollectionViews(PortfolioAudience audience, PortfolioAccess access, PortfolioViews itemViews, PortfolioSettings settings,
			JdbcClient jdbc) {
		this.audience = audience;
		this.access = access;
		this.itemViews = itemViews;
		this.settings = settings;
		this.jdbc = jdbc;
	}

	/** The viewer's relation to a collection. */
	record Relation(boolean self, boolean reviewer, boolean ownGuardian) {
	}

	List<Relation> relations(CurrentUser user, List<CollectionRow> rows) {
		Set<UUID> reviewed = new LinkedHashSet<>();
		if (!rows.isEmpty()) {
			SqlFragment reviewers = this.audience.reviewers(user, "c");
			reviewed.addAll(this.jdbc.sql("select c.id from portfolio_collections c where c.id in (:pa_ids) and (" + reviewers.sql() + ")")
				.param("pa_ids", rows.stream().map(CollectionRow::id).toList())
				.params(reviewers.params())
				.query(UUID.class)
				.list());
		}
		Set<UUID> guarded = this.access.guardedStudents(user);
		List<Relation> result = new ArrayList<>();
		for (CollectionRow row : rows) {
			result.add(new Relation(row.studentId().equals(user.userId()), reviewed.contains(row.id()), guarded.contains(row.studentId())));
		}
		return result;
	}

	/** One collection with its visible items. */
	PortfolioCollectionView view(CurrentUser user, CollectionRow row) {
		return views(user, List.of(row), true).getFirst();
	}

	/** Collections as the viewer may see them; {@code withItems} adds the visible items (the single read), a list only counts them. */
	List<PortfolioCollectionView> views(CurrentUser user, List<CollectionRow> rows, boolean withItems) {
		if (rows.isEmpty()) {
			return List.of();
		}
		List<UUID> ids = rows.stream().map(CollectionRow::id).toList();
		List<Relation> relations = relations(user, rows);
		Set<UUID> peopleIds = new LinkedHashSet<>();
		rows.forEach((r) -> peopleIds.add(r.studentId()));
		Map<UUID, PersonCard> cards = this.access.people().cards(peopleIds);
		Map<UUID, String> notes = latestNotes(ids);
		Map<UUID, Integer> counts = visibleItemCounts(user, rows);
		List<PortfolioCollectionView> views = new ArrayList<>();
		for (int n = 0; n < rows.size(); n++) {
			CollectionRow row = rows.get(n);
			Relation rel = relations.get(n);
			PersonCard card = cards.get(row.studentId());
			PortfolioStudentView student = new PortfolioStudentView(row.studentId(), (card != null) ? card.displayName() : null,
					(card != null) ? card.avatar() : null, (card != null) ? card.avatarConfig() : null);
			List<PortfolioItemView> items = null;
			if (withItems) {
				items = this.itemViews.views(user, visibleItems(user, row));
			}
			boolean staffSide = rel.self() || rel.reviewer();
			views.add(new PortfolioCollectionView(row.id(), row.schoolId(), student, row.classId(), row.subjectId(), row.type(),
					row.title(), row.description(), row.status(), row.visibility(), this.settings.effective(row.visibility(), row.schoolId()),
					row.createdAt(), row.submittedAt(), row.reviewedAt(), staffSide ? notes.get(row.id()) : null,
					(items != null) ? items.size() : counts.getOrDefault(row.id(), 0), items, capabilities(row, rel)));
		}
		return views;
	}

	PortfolioCollectionCapabilities capabilities(CollectionRow row, Relation rel) {
		PortfolioStatus s = row.status();
		boolean studentWrites = rel.self() && row.createdBy().equals(row.studentId()) && this.settings.fullEnabled(row.schoolId())
				&& this.settings.studentCreate(row.schoolId());
		boolean editable = studentWrites && (s == PortfolioStatus.DRAFT || s == PortfolioStatus.CHANGES_REQUESTED);
		boolean delete = (studentWrites && (s == PortfolioStatus.DRAFT || s == PortfolioStatus.SUBMITTED
				|| s == PortfolioStatus.CHANGES_REQUESTED)) || (rel.reviewer() && s != PortfolioStatus.DRAFT);
		return new PortfolioCollectionCapabilities(editable, editable, delete, rel.reviewer() && s == PortfolioStatus.SUBMITTED,
				(studentWrites || rel.reviewer()) && s == PortfolioStatus.APPROVED, rel.reviewer() && s == PortfolioStatus.ARCHIVED,
				studentWrites && s == PortfolioStatus.APPROVED);
	}

	/** The items of the collection the user may see, in the collection's order (the item's own rule decides). */
	List<ItemRow> visibleItems(CurrentUser user, CollectionRow row) {
		SqlFragment visible = this.audience.viewable(user, "i", List.of(row.schoolId()));
		return this.jdbc.sql("select " + PortfolioRows.ITEM_COLUMNS + " from portfolio_collection_items ci join portfolio_items i"
				+ " on i.id = ci.item_id and i.school_id = ci.school_id where ci.collection_id = :pc_collection and (" + visible.sql()
				+ ") order by ci.sort_order, i.id")
			.param("pc_collection", row.id())
			.params(visible.params())
			.query(PortfolioRows::item)
			.list();
	}

	private Map<UUID, Integer> visibleItemCounts(CurrentUser user, Collection<CollectionRow> rows) {
		Map<UUID, Integer> counts = new HashMap<>();
		List<UUID> schools = rows.stream().map(CollectionRow::schoolId).distinct().toList();
		SqlFragment visible = this.audience.viewable(user, "i", schools);
		record Count(UUID collection, int n) {
		}
		this.jdbc.sql("select ci.collection_id, count(*) as n from portfolio_collection_items ci join portfolio_items i"
				+ " on i.id = ci.item_id and i.school_id = ci.school_id where ci.collection_id in (:pc_ids) and (" + visible.sql()
				+ ") group by ci.collection_id")
			.param("pc_ids", rows.stream().map(CollectionRow::id).toList())
			.params(visible.params())
			.query((rs, i) -> new Count(Rows.uuid(rs, "collection_id"), rs.getInt("n")))
			.list()
			.forEach((c) -> counts.put(c.collection(), c.n()));
		return counts;
	}

	private Map<UUID, String> latestNotes(Collection<UUID> ids) {
		Map<UUID, String> notes = new HashMap<>();
		record Note(UUID collection, String note) {
		}
		this.jdbc.sql("""
				select distinct on (collection_id) collection_id, note from portfolio_collection_approvals
				where collection_id in (:ids) and action in ('APPROVED', 'CHANGES_REQUESTED', 'REJECTED') and note is not null
				order by collection_id, id desc""")
			.param("ids", ids)
			.query((rs, i) -> new Note(Rows.uuid(rs, "collection_id"), rs.getString("note")))
			.list()
			.forEach((n) -> notes.put(n.collection(), n.note()));
		return notes;
	}

	/** The effective audience rank of a collection (used by the lists). */
	PortfolioVisibility effective(CollectionRow row) {
		return this.settings.effective(row.visibility(), row.schoolId());
	}

}
