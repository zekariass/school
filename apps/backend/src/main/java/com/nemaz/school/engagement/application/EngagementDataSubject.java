package com.nemaz.school.engagement.application;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportRows;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The engagement module's data-subject hook (M21b). The module holds the append-only points ledger of a student (one row per
 * award or undo, with the awarder's role and the note), the balances projected from it, the badges a student earned, and the
 * routines and checklists a teacher keeps.
 * <ul>
 * <li><b>Export</b>, the person's own rows: a student's school points and home points <b>in separate sections</b> (never summed:
 * a home point is a guardian's, D2) with the note and the awarder's <i>role</i> (never a name), the balances and the badges
 * earned; as an awarder, only counts of what they gave (the children are not named); as a teacher, the activity templates they
 * own (title, type, instructions, items).</li>
 * <li><b>Erasure of a student:</b> the whole ledger of their points, their balances and their badges are deleted (the ledger
 * through the database purge function that {@link EngagementLedgerErasure} calls); rows of a school under a legal hold stay
 * ({@code LEGAL_HOLD}). The class totals recompute from the ledger, so a deleted child leaves the totals.</li>
 * <li><b>Erasure of an awarder or author:</b> the points they gave stay in the child's ledger with an awarder id whose account is
 * anonymized (the ledger is the child's: {@link RetainedReason#LEGAL_RECORD}); their private templates are deleted, templates
 * they shared with a class or the school stay (the school's content). Idempotent.</li>
 * </ul>
 */
@Component
class EngagementDataSubject implements PersonalDataHook {

	private final JdbcClient jdbc;

	private final EngagementLedgerErasure ledger;

	EngagementDataSubject(JdbcClient jdbc, EngagementLedgerErasure ledger) {
		this.jdbc = jdbc;
		this.ledger = ledger;
	}

	@Override
	public String module() {
		return "engagement";
	}

	@Override
	public ExportSection export(DataSubject subject) {
		UUID u = subject.userId();
		Map<String, Object> data = new LinkedHashMap<>();
		String select = """
				select t.created_at, t.school_id, t.class_id, t.polarity, t.points, t.transaction_type, t.reason, t.awarder_role,
				       c.name_i18n::text as category
				from point_transactions t join point_categories c on c.id = t.category_id and c.school_id is not distinct from t.school_id
				""";
		ExportRows.putIfAny(data, "schoolPoints", ExportRows.list(this.jdbc,
				select + " where t.student_id = :u and t.context in ('CLASS', 'SCHOOL') order by t.created_at, t.id", "u", u));
		ExportRows.putIfAny(data, "homePoints", ExportRows.list(this.jdbc,
				select + " where t.student_id = :u and t.context = 'HOME' order by t.created_at, t.id", "u", u));
		ExportRows.putIfAny(data, "balances", ExportRows.list(this.jdbc, """
				select school_id, academic_year_id, context, class_id, positive_total, needs_work_total, last_transaction_at
				from point_balances where student_id = :u order by academic_year_id, context, class_id""", "u", u));
		ExportRows.putIfAny(data, "badges", ExportRows.list(this.jdbc, """
				select b.school_id, b.badge_id, d.code, d.name_i18n::text as name, b.awarded_at, b.revoked_at
				from student_badges b join badges d on d.id = b.badge_id
				where b.student_id = :u order by b.awarded_at, b.id""", "u", u));
		Map<String, Object> given = new LinkedHashMap<>();
		Long awards = this.jdbc.sql("select count(*) from point_transactions where awarded_by = :u").param("u", u).query(Long.class).single();
		Long badges = this.jdbc.sql("select count(*) from student_badges where awarded_by = :u").param("u", u).query(Long.class).single();
		if (awards > 0) {
			given.put("pointTransactions", awards);
		}
		if (badges > 0) {
			given.put("badgeAwards", badges);
		}
		if (!given.isEmpty()) {
			data.put("awardsGiven", given);
		}
		ExportRows.putIfAny(data, "activityTemplates", ExportRows.list(this.jdbc, """
				select id, school_id, class_id, template_type, title, instructions, items::text as items, visibility, created_at
				from classroom_activity_templates where owner_id = :u order by created_at, id""", "u", u));
		return ExportRows.section(module(), data);
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		UUID u = context.subjectUserId();
		UUID[] held = context.heldSchools().toArray(UUID[]::new);
		Set<RetainedReason> kept = EnumSet.noneOf(RetainedReason.class);
		boolean any = this.ledger.deleteStudentTransactions(u, held) > 0;
		any |= this.jdbc.sql("delete from point_balances where student_id = :u and not (school_id = any(:held))")
			.param("u", u)
			.param("held", held)
			.update() > 0;
		any |= this.jdbc.sql("delete from student_badges where student_id = :u and not (school_id = any(:held))")
			.param("u", u)
			.param("held", held)
			.update() > 0;
		any |= this.jdbc.sql("""
				delete from classroom_activity_templates where owner_id = :u and visibility = 'PRIVATE'
				  and (school_id is null or not (school_id = any(:held)))""")
			.param("u", u)
			.param("held", held)
			.update() > 0;
		if (this.jdbc.sql("""
				select exists (select 1 from point_transactions where awarded_by = :u)
				    or exists (select 1 from student_badges where awarded_by = :u or revoked_by = :u)
				    or exists (select 1 from classroom_activity_templates where owner_id = :u)""")
			.param("u", u)
			.query(Boolean.class)
			.single()) {
			kept.add(RetainedReason.LEGAL_RECORD);
		}
		if (held.length > 0 && this.jdbc.sql("""
				select exists (select 1 from point_transactions where student_id = :u and school_id = any(:held))
				    or exists (select 1 from point_balances where student_id = :u and school_id = any(:held))
				    or exists (select 1 from student_badges where student_id = :u and school_id = any(:held))""")
			.param("u", u)
			.param("held", held)
			.query(Boolean.class)
			.single()) {
			kept.add(RetainedReason.LEGAL_HOLD);
		}
		if (!any && !kept.isEmpty()) {
			return ErasureResult.retained(kept);
		}
		return ErasureResult.of(any, kept);
	}

}
