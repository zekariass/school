package com.nemaz.school.curriculum.application;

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
 * The curriculum module's data-subject hook (M21b item of the pending list, done in M16b because the module now holds mastery
 * records).
 * <p>
 * <b>Export</b>, the person's own record as a student only: the pieces of learning evidence (which objective, what kind of
 * source, the score, the time) and the mastery decisions (objective, level, time). <b>Never the teacher's basis note</b> (a
 * teacher's reasoning about a child, like a review note elsewhere), never who decided, never another child's data. What a person
 * did as a teacher (a decision about a student) belongs to the student's record and is not part of the teacher's export.
 * <p>
 * <b>Erasure:</b> the person's evidence and mastery decisions go (nothing in a school under a legal hold, which is reported as
 * {@link RetainedReason#LEGAL_HOLD}); the person's name is removed from the rows they appear on as somebody else's teacher:
 * {@code curriculum_mappings.tagged_by} and {@code learning_evidence.recorded_by} become null. A mastery decision a teacher made
 * about a student stays (it is the student's school record and the account row is anonymized, not deleted).
 */
@Component
class CurriculumDataSubject implements PersonalDataHook {

	private final JdbcClient jdbc;

	CurriculumDataSubject(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public String module() {
		return "curriculum";
	}

	@Override
	public ExportSection export(DataSubject subject) {
		UUID id = subject.userId();
		List<Map<String, Object>> evidence = this.jdbc.sql("""
				select e.school_id, e.learning_objective_id, o.code, e.source_type, e.source_id, e.score_normalized, e.observed_at
				from learning_evidence e join learning_objectives o on o.id = e.learning_objective_id
				where e.student_id = :id order by e.observed_at, e.id""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("schoolId", rs.getObject("school_id").toString());
				row.put("objectiveId", rs.getObject("learning_objective_id").toString());
				put(row, "objectiveCode", rs.getString("code"));
				row.put("source", rs.getString("source_type"));
				row.put("sourceId", rs.getObject("source_id").toString());
				put(row, "score", (rs.getBigDecimal("score_normalized") != null) ? rs.getBigDecimal("score_normalized").toPlainString() : null);
				row.put("observedAt", rs.getTimestamp("observed_at").toInstant().toString());
				return row;
			})
			.list();
		List<Map<String, Object>> mastery = this.jdbc.sql("""
				select m.school_id, m.learning_objective_id, o.code, m.level, m.decided_at
				from mastery_records m join learning_objectives o on o.id = m.learning_objective_id
				where m.student_id = :id order by m.decided_at, m.id""")
			.param("id", id)
			.query((rs, i) -> {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("schoolId", rs.getObject("school_id").toString());
				row.put("objectiveId", rs.getObject("learning_objective_id").toString());
				put(row, "objectiveCode", rs.getString("code"));
				row.put("level", rs.getString("level"));
				row.put("decidedAt", rs.getTimestamp("decided_at").toInstant().toString());
				return row;
			})
			.list();
		if (evidence.isEmpty() && mastery.isEmpty()) {
			return ExportSection.empty(module());
		}
		Map<String, Object> data = new LinkedHashMap<>();
		data.put("evidence", evidence);
		data.put("mastery", mastery);
		return new ExportSection(module(), data);
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		UUID id = context.subjectUserId();
		UUID[] held = context.heldSchools().toArray(UUID[]::new);
		int evidence = this.jdbc.sql("delete from learning_evidence where student_id = :id and not (school_id = any(:held))")
			.param("id", id)
			.param("held", held)
			.update();
		int mastery = this.jdbc.sql("delete from mastery_records where student_id = :id and not (school_id = any(:held))")
			.param("id", id)
			.param("held", held)
			.update();
		int tags = this.jdbc.sql("update curriculum_mappings set tagged_by = null where tagged_by = :id").param("id", id).update();
		int recorded = this.jdbc.sql("update learning_evidence set recorded_by = null where recorded_by = :id and not (school_id = any(:held))")
			.param("id", id)
			.param("held", held)
			.update();
		Set<RetainedReason> kept = EnumSet.noneOf(RetainedReason.class);
		boolean leftInHeldSchool = this.jdbc.sql("""
				select exists (select 1 from learning_evidence where student_id = :id and school_id = any(:held))
				    or exists (select 1 from mastery_records where student_id = :id and school_id = any(:held))""")
			.param("id", id)
			.param("held", held)
			.query(Boolean.class)
			.single();
		if (leftInHeldSchool) {
			kept.add(RetainedReason.LEGAL_HOLD);
		}
		boolean erased = evidence + mastery + tags + recorded > 0;
		return (!erased && !kept.isEmpty()) ? ErasureResult.retained(kept) : ErasureResult.of(erased, kept);
	}

	private static void put(Map<String, Object> row, String key, Object value) {
		if (value != null) {
			row.put(key, value);
		}
	}

}
