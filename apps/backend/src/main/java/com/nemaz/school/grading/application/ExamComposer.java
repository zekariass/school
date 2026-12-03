package com.nemaz.school.grading.application;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.curriculum.CurriculumTagging;
import com.nemaz.school.curriculum.CurriculumTargetType;
import com.nemaz.school.grading.application.BankAccess.BankRow;
import com.nemaz.school.grading.application.BankAccess.Caller;
import com.nemaz.school.grading.application.BankModels.BankStatus;
import com.nemaz.school.grading.application.BankModels.ComposeRequest;
import com.nemaz.school.grading.application.BankModels.ComposeResult;
import com.nemaz.school.grading.application.BankModels.Draw;
import com.nemaz.school.grading.application.QuizLocator.Located;
import com.nemaz.school.grading.application.QuizModels.QuestionType;
import com.nemaz.school.grading.application.QuizModels.QuizStatus;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Composes a quiz or exam from question banks (M42): picked and randomly drawn APPROVED questions of banks the caller may read are
 * <b>copied</b> into a DRAFT quiz they may write, with the bank question's id and version, so a later change of the bank never
 * changes an exam. The draw is deterministic: the candidates in id order, shuffled by the seed. The answer names counts and the
 * seed only.
 */
@Service
@Transactional
public class ExamComposer {

	private final JdbcClient jdbc;

	private final AuditLog audit;

	private final QuizLocator locator;

	private final ExamAccess exams;

	private final BankAccess banks;

	private final CurriculumTagging tagging;

	ExamComposer(JdbcClient jdbc, AuditLog audit, QuizLocator locator, ExamAccess exams, BankAccess banks, CurriculumTagging tagging) {
		this.jdbc = jdbc;
		this.audit = audit;
		this.locator = locator;
		this.exams = exams;
		this.banks = banks;
		this.tagging = tagging;
	}

	private record Picked(UUID questionId, BigDecimal points) {
	}

	public ComposeResult compose(CurrentUser user, UUID schoolId, UUID classId, UUID quizId, ComposeRequest request) {
		Located l = this.locator.write(user, schoolId, classId, quizId);
		this.exams.requireEnabled(schoolId);
		if (l.quiz().status() != QuizStatus.DRAFT) {
			throw ApiException.conflict("quiz.not_draft");
		}
		Caller caller = this.banks.school(user, schoolId);
		Set<UUID> present = new HashSet<>(this.jdbc.sql("select bank_question_id from quiz_questions where quiz_id = :quiz and bank_question_id is not null")
			.param("quiz", quizId)
			.query(UUID.class)
			.list());
		int seed = (request.seed() != null) ? request.seed() : ThreadLocalRandom.current().nextInt();
		Map<UUID, BigDecimal> chosen = new LinkedHashMap<>();
		int skipped = 0;
		for (UUID id : (request.questionIds() == null) ? List.<UUID>of() : request.questionIds()) {
			requirePickable(caller, id);
			if (present.contains(id) || chosen.containsKey(id)) {
				skipped++;
			}
			else {
				chosen.put(id, null);
			}
		}
		List<Draw> draws = (request.draws() == null) ? List.of() : request.draws();
		for (int i = 0; i < draws.size(); i++) {
			for (Picked p : draw(user, caller, draws.get(i), present, chosen.keySet(), seed * 31L + i)) {
				chosen.put(p.questionId(), p.points());
			}
		}
		int existing = this.jdbc.sql("select count(*) from quiz_questions where quiz_id = :quiz").param("quiz", quizId).query(Integer.class).single();
		if (existing + chosen.size() > QuizGrader.MAX_QUESTIONS) {
			throw ApiException.conflict("exam.too_many_questions");
		}
		int sort = this.jdbc.sql("select coalesce(max(sort_order), -1) from quiz_questions where quiz_id = :quiz").param("quiz", quizId).query(Integer.class).single();
		for (Map.Entry<UUID, BigDecimal> e : chosen.entrySet()) {
			this.jdbc.sql("""
					insert into quiz_questions (id, quiz_id, school_id, question_type, prompt, options, correct_answer, points, explanation, sort_order,
					                            bank_question_id, bank_question_version)
					select :id, :quiz, :school, question_type, prompt, options, correct_answer, coalesce(cast(:points as numeric), points), explanation, :sort, id,
					       question_version
					from bank_questions where id = :bank""")
				.param("id", Ids.newId())
				.param("quiz", quizId)
				.param("school", schoolId)
				.param("points", e.getValue())
				.param("sort", ++sort)
				.param("bank", e.getKey())
				.update();
		}
		if (!chosen.isEmpty()) {
			this.jdbc.sql("update quizzes set updated_at = now(), version = version + 1 where id = :id").param("id", quizId).update();
			this.audit.record(AuditEntry.of("exam.compose", AuditOutcome.SUCCESS)
				.target("quiz", quizId)
				.school(schoolId)
				.metadata("classId", classId.toString())
				.metadata("added", chosen.size()));
		}
		BigDecimal total = this.jdbc.sql("select coalesce(sum(points), 0) from quiz_questions where quiz_id = :quiz").param("quiz", quizId).query(BigDecimal.class).single();
		return new ComposeResult(quizId, chosen.size(), skipped, seed, existing + chosen.size(), total);
	}

	/** A picked question: of a bank the caller may read (else 404, as if unknown), APPROVED, the bank ACTIVE. */
	private void requirePickable(Caller caller, UUID questionId) {
		record Row(UUID bank, String status) {
		}
		Row row = this.jdbc.sql("select bank_id, status from bank_questions where id = :id")
			.param("id", questionId)
			.query((rs, i) -> new Row(Rows.uuid(rs, "bank_id"), rs.getString("status")))
			.optional()
			.orElseThrow(() -> ApiException.notFound("exam.question_not_found"));
		BankRow bank = this.jdbc.sql("select " + BankAccess.COLUMNS + " from question_banks b where b.id = :id")
			.param("id", row.bank())
			.query(BankAccess::row)
			.optional()
			.filter((b) -> this.banks.canRead(caller, b))
			.orElseThrow(() -> ApiException.notFound("exam.question_not_found"));
		if (!row.status().equals("APPROVED")) {
			throw ApiException.conflict("exam.question_not_approved");
		}
		if (bank.status() != BankStatus.ACTIVE) {
			throw ApiException.conflict("exam.bank_archived");
		}
	}

	private List<Picked> draw(CurrentUser user, Caller caller, Draw draw, Set<UUID> present, Set<UUID> taken, long seed) {
		BankRow bank = this.banks.require(caller, draw.bankId(), false);
		if (bank.status() != BankStatus.ACTIVE) {
			throw ApiException.conflict("exam.bank_archived");
		}
		record Candidate(UUID id, Integer difficulty, QuestionType type, String language) {
		}
		List<Candidate> all = this.jdbc.sql("select id, difficulty, question_type, language from bank_questions where bank_id = :bank and status = 'APPROVED' order by id")
			.param("bank", bank.id())
			.query((rs, i) -> new Candidate(Rows.uuid(rs, "id"), Rows.integer(rs, "difficulty"), QuizRows.type(rs), rs.getString("language")))
			.list();
		Set<UUID> tagged = (draw.objectiveId() == null) ? null
				: new HashSet<>(this.tagging.readableTargets(user, CurriculumTargetType.BANK_QUESTION, draw.objectiveId(), 1000));
		List<UUID> candidates = new ArrayList<>();
		for (Candidate c : all) {
			boolean matches = !present.contains(c.id()) && !taken.contains(c.id())
					&& (draw.difficulties() == null || draw.difficulties().isEmpty() || (c.difficulty() != null && draw.difficulties().contains(c.difficulty())))
					&& (draw.types() == null || draw.types().isEmpty() || draw.types().contains(c.type()))
					&& (draw.language() == null || draw.language().equals(c.language())) && (tagged == null || tagged.contains(c.id()));
			if (matches) {
				candidates.add(c.id());
			}
		}
		if (candidates.size() < draw.count()) {
			throw ApiException.conflict("exam.draw_not_enough").with("available", candidates.size());
		}
		Collections.shuffle(candidates, new Random(seed));
		return candidates.subList(0, draw.count()).stream().map((id) -> new Picked(id, draw.points())).toList();
	}

}
