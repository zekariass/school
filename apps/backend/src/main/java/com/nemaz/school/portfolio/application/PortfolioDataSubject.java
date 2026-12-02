package com.nemaz.school.portfolio.application;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The portfolio module's data-subject hook (M21a, U-26; docs/Portfolio_Rules.md).
 * <p>
 * <b>Export</b>, the person's own work only: the items of their own portfolio that are not deleted (texts, type, dates, status,
 * audience, the ids of their own files), each item's history as actions and times (no review notes), and the comments the person
 * wrote. Never the children tagged in an item, never anybody else's comment, never a moderation state.
 * <p>
 * <b>Erasure:</b> every item of the person's portfolio is removed with its history, comments, tags and files
 * ({@link PortfolioRetention#remove}); an item a moderation case holds is only taken out of every read
 * ({@code PortfolioItemService.erase}: its text and files stay as evidence until the case's retention releases it); the person's
 * tags on other children's items go; the person's comments on other items lose their text (on held items they stay). Nothing of
 * a school under a legal hold is touched.
 */
@Component
class PortfolioDataSubject implements PersonalDataHook {

	private final JdbcClient jdbc;

	private final PortfolioItemService items;

	private final PortfolioAudience audience;

	private final PortfolioRetention retention;

	PortfolioDataSubject(JdbcClient jdbc, PortfolioItemService items, PortfolioAudience audience, PortfolioRetention retention) {
		this.jdbc = jdbc;
		this.items = items;
		this.audience = audience;
		this.retention = retention;
	}

	@Override
	public String module() {
		return "portfolio";
	}

	@Override
	public ExportSection export(DataSubject subject) {
		UUID id = subject.userId();
		List<Map<String, Object>> own = this.jdbc.sql("""
				select i.id, i.school_id, i.item_type, i.title, i.description, i.reflection, i.text_content, i.work_date, i.status,
				       i.visibility, i.is_featured, i.created_by = i.student_id as own_capture, i.created_at, i.submitted_at, i.reviewed_at,
				       i.archived_at,
				       coalesce((select array_agg(a.media_id::text order by a.sort_order) from portfolio_attachments a where a.item_id = i.id),
				                '{}') as files
				from portfolio_items i where i.student_id = :id and i.deleted_at is null order by i.created_at""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("id", rs.getObject("id").toString());
				row.put("schoolId", rs.getObject("school_id").toString());
				row.put("type", rs.getString("item_type"));
				put(row, "title", rs.getString("title"));
				put(row, "description", rs.getString("description"));
				put(row, "reflection", rs.getString("reflection"));
				put(row, "text", rs.getString("text_content"));
				put(row, "workDate", (rs.getDate("work_date") != null) ? rs.getDate("work_date").toLocalDate().toString() : null);
				row.put("status", rs.getString("status"));
				row.put("audience", rs.getString("visibility"));
				row.put("featured", rs.getBoolean("is_featured"));
				row.put("addedBy", rs.getBoolean("own_capture") ? "STUDENT" : "TEACHER");
				row.put("createdAt", rs.getTimestamp("created_at").toInstant().toString());
				put(row, "submittedAt", instant(rs.getTimestamp("submitted_at")));
				put(row, "reviewedAt", instant(rs.getTimestamp("reviewed_at")));
				put(row, "archivedAt", instant(rs.getTimestamp("archived_at")));
				row.put("fileIds", List.of((String[]) rs.getArray("files").getArray()));
				return row;
			})
			.list();
		for (Map<String, Object> item : own) {
			item.put("history", this.jdbc.sql("""
					select action, to_status, created_at from portfolio_approvals where item_id = :item order by created_at, id""")
				.param("item", UUID.fromString((String) item.get("id")))
				.query((rs, i) -> {
					Map<String, Object> row = new LinkedHashMap<>();
					row.put("action", rs.getString("action"));
					put(row, "status", rs.getString("to_status"));
					row.put("at", rs.getTimestamp("created_at").toInstant().toString());
					return row;
				})
				.list());
		}
		List<Map<String, Object>> comments = this.jdbc.sql("""
				select c.item_id, c.body, c.created_at from portfolio_comments c
				where c.author_id = :id and c.body is not null and c.status <> 'DELETED' order by c.created_at""")
			.param("id", id)
			.query((rs, i) -> Map.<String, Object>of("itemId", rs.getObject("item_id").toString(), "text", rs.getString("body"),
					"createdAt", rs.getTimestamp("created_at").toInstant().toString()))
			.list();
		if (own.isEmpty() && comments.isEmpty()) {
			return ExportSection.empty(module());
		}
		Map<String, Object> data = new LinkedHashMap<>();
		data.put("items", own);
		data.put("commentsWritten", comments);
		return new ExportSection(module(), data);
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		UUID id = context.subjectUserId();
		Set<RetainedReason> kept = EnumSet.noneOf(RetainedReason.class);
		boolean any = false;
		record Item(UUID id, UUID schoolId, boolean held, boolean deleted) {
		}
		List<Item> own = this.jdbc.sql("""
				select id, school_id, moderation_case_id is not null as held, deleted_at is not null as deleted
				from portfolio_items where student_id = :id order by id for update""")
			.param("id", id)
			.query((rs, i) -> new Item(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getBoolean(3), rs.getBoolean(4)))
			.list();
		for (Item item : own) {
			if (context.schoolHeld(item.schoolId())) {
				kept.add(RetainedReason.LEGAL_HOLD);
				continue;
			}
			any = true;
			if (item.held()) {
				// evidence hold: out of every read, the text and files stay until the case's retention ends (U-27)
				if (!item.deleted()) {
					this.audience.raw(item.id()).ifPresent((row) -> this.items.erase(row, context.requestedBy()));
				}
				kept.add(RetainedReason.MODERATION_EVIDENCE);
				continue;
			}
			this.retention.remove(item.id());
		}
		any |= this.jdbc.sql("""
				delete from portfolios p where p.student_id = :id and not exists (select 1 from portfolio_items i where i.portfolio_id = p.id)""")
			.param("id", id)
			.update() > 0;
		// the person's tags on other children's items (not on held items: tags are evidence there)
		int tags = this.jdbc.sql("""
				delete from portfolio_item_tags t using portfolio_items i
				where t.item_id = i.id and t.student_id = :id and i.moderation_case_id is null and not (i.school_id = any(:held))""")
			.param("id", id)
			.param("held", context.heldSchools().toArray(UUID[]::new))
			.update();
		// the person's comments on other people's items lose their text
		int comments = this.jdbc.sql("""
				update portfolio_comments c set body = null, hide_reason = null, status = 'DELETED'
				from portfolio_items i
				where c.item_id = i.id and c.author_id = :id and c.body is not null and i.moderation_case_id is null
				  and not (i.school_id = any(:held))""")
			.param("id", id)
			.param("held", context.heldSchools().toArray(UUID[]::new))
			.update();
		record Left(boolean evidence, boolean legal) {
		}
		Left left = this.jdbc.sql("""
				with mine as (
				  select i.moderation_case_id is not null as held, i.school_id = any(:held) as legal
				  from portfolio_item_tags t join portfolio_items i on i.id = t.item_id where t.student_id = :id
				  union all
				  select i.moderation_case_id is not null, i.school_id = any(:held)
				  from portfolio_comments c join portfolio_items i on i.id = c.item_id where c.author_id = :id and c.body is not null)
				select coalesce(bool_or(held), false), coalesce(bool_or(legal), false) from mine""")
			.param("id", id)
			.param("held", context.heldSchools().toArray(UUID[]::new))
			.query((rs, i) -> new Left(rs.getBoolean(1), rs.getBoolean(2)))
			.single();
		if (left.evidence()) {
			kept.add(RetainedReason.MODERATION_EVIDENCE);
		}
		if (left.legal()) {
			kept.add(RetainedReason.LEGAL_HOLD);
		}
		return ErasureResult.of(any || tags + comments > 0, kept);
	}

	private static void put(Map<String, Object> row, String key, Object value) {
		if (value != null) {
			row.put(key, value);
		}
	}

	private static String instant(java.sql.Timestamp ts) {
		return (ts != null) ? ts.toInstant().toString() : null;
	}

}
