package com.nemaz.school.grading.application;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.grading.application.BankModels.QuestionStatus;
import com.nemaz.school.grading.application.QuizModels.QuestionType;
import com.nemaz.school.grading.application.QuizModels.QuizAnswerKey;
import com.nemaz.school.grading.application.QuizRows.Stored;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * <b>The one place that reads the solution and the explanation of a bank question</b> (M42), for the staff views of
 * {@link QuestionBankService}, which authorizes through {@link BankAccess} before it calls. No class on a student's path uses it
 * ({@code QuizSecrecyArchitectureTest}).
 */
@Component
class BankKeyedQueries {

	/** A bank question with everything. Never put one in a response of a student-facing endpoint. */
	record BankKeyed(UUID id, UUID bankId, QuestionType type, String prompt, Stored stored, QuizAnswerKey key, BigDecimal points, String explanation,
			Integer difficulty, String language, QuestionStatus status, int questionVersion, UUID createdBy, UUID updatedBy) {
	}

	private final JdbcClient jdbc;

	private final QuizRows rows;

	BankKeyedQueries(JdbcClient jdbc, QuizRows rows) {
		this.jdbc = jdbc;
		this.rows = rows;
	}

	Optional<BankKeyed> question(UUID bankId, UUID questionId, boolean lock) {
		return this.jdbc.sql("""
				select id, bank_id, question_type, prompt, options::text as options, correct_answer::text as correct_answer, points, explanation, difficulty,
				       language, status, question_version, created_by, updated_by
				from bank_questions where id = :id and bank_id = :bank""" + (lock ? " for update" : ""))
			.param("id", questionId)
			.param("bank", bankId)
			.query((rs, i) -> new BankKeyed(Rows.uuid(rs, "id"), Rows.uuid(rs, "bank_id"), QuizRows.type(rs), rs.getString("prompt"),
					this.rows.readOptions(rs.getString("options")), this.rows.readKey(rs.getString("correct_answer")), rs.getBigDecimal("points"),
					rs.getString("explanation"), Rows.integer(rs, "difficulty"), rs.getString("language"), QuestionStatus.valueOf(rs.getString("status")),
					rs.getInt("question_version"), Rows.uuid(rs, "created_by"), Rows.uuid(rs, "updated_by")))
			.optional();
	}

}
