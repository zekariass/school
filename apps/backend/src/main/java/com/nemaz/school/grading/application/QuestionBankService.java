package com.nemaz.school.grading.application;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.pagination.Cursors;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.grading.application.BankAccess.BankRow;
import com.nemaz.school.grading.application.BankAccess.Caller;
import com.nemaz.school.grading.application.BankKeyedQueries.BankKeyed;
import com.nemaz.school.grading.application.BankModels.ApproveItem;
import com.nemaz.school.grading.application.BankModels.ApproveRequest;
import com.nemaz.school.grading.application.BankModels.Approved;
import com.nemaz.school.grading.application.BankModels.Bank;
import com.nemaz.school.grading.application.BankModels.BankCopyRequest;
import com.nemaz.school.grading.application.BankModels.BankRequest;
import com.nemaz.school.grading.application.BankModels.BankStatus;
import com.nemaz.school.grading.application.BankModels.BankUpdateRequest;
import com.nemaz.school.grading.application.BankModels.ImportProblem;
import com.nemaz.school.grading.application.BankModels.ImportRequest;
import com.nemaz.school.grading.application.BankModels.ImportResult;
import com.nemaz.school.grading.application.BankModels.QuestionDetail;
import com.nemaz.school.grading.application.BankModels.QuestionRef;
import com.nemaz.school.grading.application.BankModels.QuestionRequest;
import com.nemaz.school.grading.application.BankModels.QuestionStatus;
import com.nemaz.school.grading.application.BankModels.QuestionSummary;
import com.nemaz.school.grading.application.BankModels.QuestionUpdateRequest;
import com.nemaz.school.grading.application.BankModels.Visibility;
import com.nemaz.school.grading.application.QuizGrader.Normalized;
import com.nemaz.school.grading.application.QuizModels.QuestionType;
import com.nemaz.school.grading.application.QuizModels.QuizQuestionRequest;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Question banks (M42, D23) of a school, and the platform-curated banks that schools may only read. Who may do what is
 * {@link BankAccess}; a school door passes the school id, the platform door none. Questions are validated by the quiz engine's own
 * rules ({@link QuizGrader#normalize}), carry a version that grows with every change, and are APPROVED before they can be used;
 * with the setting {@code quizzes.bank.review_required} the approver is neither the author nor the last editor. <b>Nothing of a
 * question goes into an audit entry</b>: ids and counts only. A list carries no options and no solution.
 */
@Service
@Transactional
public class QuestionBankService {

	static final String REVIEW_REQUIRED = "quizzes.bank.review_required";

	private final JdbcClient jdbc;

	private final AuditLog audit;

	private final BankAccess banks;

	private final BankKeyedQueries keyed;

	private final QuizRows rows;

	private final SettingsService settings;

	QuestionBankService(JdbcClient jdbc, AuditLog audit, BankAccess banks, BankKeyedQueries keyed, QuizRows rows, SettingsService settings) {
		this.jdbc = jdbc;
		this.audit = audit;
		this.banks = banks;
		this.keyed = keyed;
		this.rows = rows;
		this.settings = settings;
	}

	private Caller caller(CurrentUser user, UUID schoolId) {
		return (schoolId == null) ? this.banks.platform(user) : this.banks.school(user, schoolId);
	}

	// --- banks ---------------------------------------------------------------------------------------------------------------

	@Transactional(readOnly = true)
	public CursorPage<Bank> list(CurrentUser user, UUID schoolId, String cursor, Integer limit) {
		Caller caller = caller(user, schoolId);
		int size = Cursors.clampLimit(limit);
		Map<String, Object> params = new HashMap<>();
		String where = caller.platform() ? "b.school_id is null" : this.banks.readableSql(caller, params);
		if (cursor != null) {
			where += " and b.id < :after";
			params.put("after", UUID.fromString(Cursors.decode(cursor, 1).getFirst()));
		}
		params.put("n", size + 1);
		List<BankRow> found = this.jdbc.sql("select " + BankAccess.COLUMNS + " from question_banks b where " + where + " order by b.id desc limit :n")
			.params(params)
			.query(BankAccess::row)
			.list();
		return CursorPage.fromOverfetch(found, size, (b) -> Cursors.encode(b.id().toString())).map((b) -> view(caller, b));
	}

	/** The active education systems a platform bank may name (the picker of the platform console); platform writers only. */
	@Transactional(readOnly = true)
	public List<BankModels.EducationSystemChoice> educationSystems(CurrentUser user) {
		caller(user, null);
		return this.jdbc.sql("select id, code, name, country_code from education_systems where is_active order by country_code nulls last, name, id")
			.query((rs, i) -> new BankModels.EducationSystemChoice(Rows.uuid(rs, "id"), rs.getString("code"), rs.getString("name"), rs.getString("country_code")))
			.list();
	}

	@Transactional(readOnly = true)
	public Bank get(CurrentUser user, UUID schoolId, UUID bankId) {
		Caller caller = caller(user, schoolId);
		return view(caller, this.banks.require(caller, bankId, false));
	}

	public Bank create(CurrentUser user, UUID schoolId, BankRequest r) {
		Caller caller = caller(user, schoolId);
		String name = text(r.name());
		Visibility visibility = caller.platform() ? Visibility.SCHOOL : (r.visibility() == null) ? Visibility.PRIVATE : r.visibility();
		UUID subject = caller.platform() ? null : r.subjectId();
		UUID grade = caller.platform() ? null : r.gradeLevelId();
		if (subject != null && !ofSchool("subjects", subject, schoolId)) {
			throw ApiException.badRequest("grading.subject_invalid");
		}
		if (grade != null && !ofSchool("grade_levels", grade, schoolId)) {
			throw ApiException.badRequest("exam.grade_invalid");
		}
		if (!caller.platform() && visibility == Visibility.SUBJECT_TEAM) {
			requireTeam(caller, subject);
		}
		String country = caller.platform() ? scopeCountry(r.countryCode()) : null;
		UUID system = caller.platform() ? scopeSystem(r.educationSystemId()) : null;
		if (caller.platform()) {
			requireConsistent(country, system);
		}
		UUID id = Ids.newId();
		this.jdbc.sql("""
				insert into question_banks (id, school_id, owner_id, name, subject_id, grade_level_id, visibility, country_code, education_system_id)
				values (:id, :school, :owner, :name, :subject, :grade, :visibility, :country, :system)""")
			.param("id", id)
			.param("school", schoolId)
			.param("owner", user.userId())
			.param("name", name)
			.param("subject", subject)
			.param("grade", grade)
			.param("visibility", visibility.name())
			.param("country", country)
			.param("system", system)
			.update();
		record("exam.bank.create", id, schoolId);
		return view(caller, this.banks.require(caller, id, false));
	}

	public Bank update(CurrentUser user, UUID schoolId, UUID bankId, BankUpdateRequest r) {
		Caller caller = caller(user, schoolId);
		BankRow bank = writable(caller, bankId);
		if (!this.banks.canManage(caller, bank)) {
			throw ApiException.forbidden("exam.not_allowed");
		}
		String name = (r.name() == null) ? bank.name() : text(r.name());
		Visibility visibility = (r.visibility() == null || caller.platform()) ? bank.visibility() : r.visibility();
		if (visibility != bank.visibility()) {
			// only the owner takes a bank out of the others' sight
			if (visibility == Visibility.PRIVATE && !bank.ownerId().equals(caller.userId())) {
				throw ApiException.forbidden("exam.not_allowed");
			}
			if (visibility == Visibility.SUBJECT_TEAM) {
				requireTeam(caller, bank.subjectId());
			}
		}
		BankStatus status = (r.status() == null) ? bank.status() : r.status();
		String country = bank.countryCode();
		UUID system = bank.educationSystemId();
		if (caller.platform()) {
			country = Boolean.TRUE.equals(r.clearCountry()) ? null : (r.countryCode() != null) ? scopeCountry(r.countryCode()) : country;
			system = Boolean.TRUE.equals(r.clearEducationSystem()) ? null : (r.educationSystemId() != null) ? scopeSystem(r.educationSystemId()) : system;
			requireConsistent(country, system);
		}
		this.jdbc.sql("""
				update question_banks set name = :name, visibility = :visibility, status = :status, country_code = :country, education_system_id = :system,
				       updated_at = now(), version = version + 1 where id = :id""")
			.param("name", name)
			.param("visibility", visibility.name())
			.param("status", status.name())
			.param("country", country)
			.param("system", system)
			.param("id", bankId)
			.update();
		record("exam.bank.update", bankId, schoolId);
		BankRow fresh = this.jdbc.sql("select " + BankAccess.COLUMNS + " from question_banks b where b.id = :id").param("id", bankId).query(BankAccess::row).single();
		return view(caller, fresh);
	}

	/** A school's own, private copy of a platform bank: the approved questions, as drafts for the school to look at. */
	public Bank copy(CurrentUser user, UUID schoolId, UUID bankId, BankCopyRequest r) {
		Caller caller = this.banks.school(user, schoolId);
		BankRow source = this.banks.require(caller, bankId, false);
		if (!source.platform()) {
			throw ApiException.conflict("exam.copy_platform_only");
		}
		UUID id = Ids.newId();
		this.jdbc.sql("insert into question_banks (id, school_id, owner_id, name, visibility, copied_from_id) values (:id, :school, :owner, :name, 'PRIVATE', :from)")
			.param("id", id)
			.param("school", schoolId)
			.param("owner", user.userId())
			.param("name", (r.name() == null || PlainText.clean(r.name()).isEmpty()) ? source.name() : text(r.name()))
			.param("from", bankId)
			.update();
		int copied = this.jdbc.sql("""
				insert into bank_questions (bank_id, school_id, question_type, prompt, options, correct_answer, points, explanation, difficulty, language, created_by,
				                            updated_by)
				select :id, :school, question_type, prompt, options, correct_answer, points, explanation, difficulty, language, :by, :by
				from bank_questions where bank_id = :from and status = 'APPROVED' order by id""")
			.param("id", id)
			.param("school", schoolId)
			.param("by", user.userId())
			.param("from", bankId)
			.update();
		this.audit.record(AuditEntry.of("exam.bank.copy", AuditOutcome.SUCCESS)
			.target("question_bank", id)
			.school(schoolId)
			.metadata("sourceBankId", bankId.toString())
			.metadata("questions", copied));
		return view(caller, this.banks.require(caller, id, false));
	}

	// --- questions -----------------------------------------------------------------------------------------------------------

	@Transactional(readOnly = true)
	public CursorPage<QuestionSummary> questions(CurrentUser user, UUID schoolId, UUID bankId, QuestionStatus status, Integer difficulty, String cursor,
			Integer limit) {
		Caller caller = caller(user, schoolId);
		BankRow bank = this.banks.require(caller, bankId, false);
		boolean review = reviewRequired(caller);
		int size = Cursors.clampLimit(limit);
		StringBuilder sql = new StringBuilder("select id, question_type, prompt, difficulty, language, points, status, question_version, created_by, updated_by "
				+ "from bank_questions where bank_id = :bank");
		Map<String, Object> params = new HashMap<>();
		params.put("bank", bankId);
		if (status != null) {
			sql.append(" and status = :status");
			params.put("status", status.name());
		}
		if (difficulty != null) {
			sql.append(" and difficulty = :difficulty");
			params.put("difficulty", difficulty);
		}
		if (cursor != null) {
			sql.append(" and id > :after");
			params.put("after", UUID.fromString(Cursors.decode(cursor, 1).getFirst()));
		}
		sql.append(" order by id limit :n");
		params.put("n", size + 1);
		List<QuestionSummary> out = this.jdbc.sql(sql.toString())
			.params(params)
			.query((rs, i) -> {
				QuestionStatus state = QuestionStatus.valueOf(rs.getString("status"));
				UUID author = Rows.uuid(rs, "created_by");
				return new QuestionSummary(Rows.uuid(rs, "id"), QuizRows.type(rs), rs.getString("prompt"), Rows.integer(rs, "difficulty"), rs.getString("language"),
						rs.getBigDecimal("points"), state, rs.getInt("question_version"), mayEdit(caller, bank, state, author),
						mayApprove(caller, bank, state, author, Rows.uuid(rs, "updated_by"), review));
			})
			.list();
		return CursorPage.fromOverfetch(out, size, (q) -> Cursors.encode(q.id().toString()));
	}

	@Transactional(readOnly = true)
	public QuestionDetail question(CurrentUser user, UUID schoolId, UUID bankId, UUID questionId) {
		Caller caller = caller(user, schoolId);
		BankRow bank = this.banks.require(caller, bankId, false);
		BankKeyed q = require(bankId, questionId, false);
		boolean canEdit = mayEdit(caller, bank, q.status(), q.createdBy());
		boolean canApprove = mayApprove(caller, bank, q.status(), q.createdBy(), q.updatedBy(), reviewRequired(caller));
		return new QuestionDetail(q.id(), bankId, q.type(), q.prompt(), q.stored().options(), q.stored().targets(), q.key(), q.points(), q.explanation(),
				q.difficulty(), q.language(), q.status(), q.questionVersion(), canEdit, canApprove);
	}

	public QuestionRef add(CurrentUser user, UUID schoolId, UUID bankId, QuestionRequest r) {
		Caller caller = caller(user, schoolId);
		BankRow bank = writable(caller, bankId);
		requireContributor(caller, bank);
		UUID id = insert(bank, user.userId(), r, normalize(r));
		record("exam.question.create", id, schoolId);
		return new QuestionRef(id, 1, QuestionStatus.DRAFT);
	}

	public QuestionRef change(CurrentUser user, UUID schoolId, UUID bankId, UUID questionId, QuestionUpdateRequest request) {
		Caller caller = caller(user, schoolId);
		BankRow bank = writable(caller, bankId);
		BankKeyed q = require(bankId, questionId, true);
		requireEditor(caller, bank, q.createdBy());
		if (q.status() == QuestionStatus.RETIRED) {
			throw ApiException.conflict("exam.question_retired");
		}
		if (q.questionVersion() != request.expectedVersion()) {
			throw ApiException.conflict("exam.question_changed");
		}
		QuestionRequest r = request.question();
		Normalized n = normalize(r);
		this.jdbc.sql("""
				update bank_questions set question_type = :type, prompt = :prompt, options = cast(:options as jsonb), correct_answer = cast(:key as jsonb),
				       points = :points, explanation = :explanation, difficulty = :difficulty, language = :language, status = 'DRAFT', approved_by = null,
				       approved_at = null, question_version = question_version + 1, updated_by = :by, updated_at = now(), version = version + 1
				where id = :id""")
			.param("type", r.type().name())
			.param("prompt", PlainText.clean(r.prompt()))
			.param("options", this.rows.storeOptions(n.options(), n.targets()))
			.param("key", this.rows.storeKey(n.key()))
			.param("points", r.points())
			.param("explanation", blankToNull(r.explanation()))
			.param("difficulty", r.difficulty())
			.param("language", language(r.language()))
			.param("by", user.userId())
			.param("id", questionId)
			.update();
		record("exam.question.update", questionId, schoolId);
		return new QuestionRef(questionId, q.questionVersion() + 1, QuestionStatus.DRAFT);
	}

	public Approved approve(CurrentUser user, UUID schoolId, UUID bankId, ApproveRequest request) {
		Caller caller = caller(user, schoolId);
		BankRow bank = writable(caller, bankId);
		requireContributor(caller, bank);
		boolean review = reviewRequired(caller);
		int approved = 0;
		for (ApproveItem item : request.questions()) {
			BankKeyed q = require(bankId, item.questionId(), true);
			if (q.questionVersion() != item.expectedVersion() || q.status() == QuestionStatus.RETIRED) {
				throw ApiException.conflict("exam.question_changed");
			}
			if (q.status() == QuestionStatus.APPROVED) {
				continue;
			}
			if (review && wrote(caller, q.createdBy(), q.updatedBy())) {
				throw ApiException.forbidden("exam.approver_is_author");
			}
			this.jdbc.sql("""
					update bank_questions set status = 'APPROVED', approved_by = :by, approved_at = now(), updated_at = now(), version = version + 1
					where id = :id""")
				.param("by", user.userId())
				.param("id", q.id())
				.update();
			record("exam.question.approve", q.id(), schoolId);
			approved++;
		}
		return new Approved(approved);
	}

	/** A retired question is never used again; quizzes that copied it keep their copy. */
	public QuestionRef retire(CurrentUser user, UUID schoolId, UUID bankId, UUID questionId) {
		Caller caller = caller(user, schoolId);
		BankRow bank = writable(caller, bankId);
		BankKeyed q = require(bankId, questionId, true);
		requireEditor(caller, bank, q.createdBy());
		if (q.status() != QuestionStatus.RETIRED) {
			this.jdbc.sql("update bank_questions set status = 'RETIRED', updated_at = now(), version = version + 1 where id = :id").param("id", questionId).update();
			record("exam.question.retire", questionId, schoolId);
		}
		return new QuestionRef(questionId, q.questionVersion(), QuestionStatus.RETIRED);
	}

	public ImportResult importCsv(CurrentUser user, UUID schoolId, UUID bankId, ImportRequest request) {
		Caller caller = caller(user, schoolId);
		BankRow bank = writable(caller, bankId);
		requireContributor(caller, bank);
		BankImport.Parsed parsed = BankImport.parse(request.csv());
		List<ImportProblem> problems = new ArrayList<>(parsed.problems());
		List<Normalized> normalized = new ArrayList<>();
		for (BankImport.Line line : parsed.questions()) {
			try {
				normalized.add(normalize(line.question()));
			}
			catch (ApiException ex) {
				problems.add(new ImportProblem(line.number(), ex.code().equals("exam.language_invalid") ? "language_invalid" : "question_invalid"));
			}
		}
		if (!problems.isEmpty()) {
			return new ImportResult(0, problems);
		}
		for (int i = 0; i < normalized.size(); i++) {
			insert(bank, user.userId(), parsed.questions().get(i).question(), normalized.get(i));
		}
		this.audit.record(AuditEntry.of("exam.question.import", AuditOutcome.SUCCESS)
			.target("question_bank", bankId)
			.school(schoolId)
			.metadata("questions", normalized.size()));
		return new ImportResult(normalized.size(), List.of());
	}

	// --- internals ----------------------------------------------------------------------------------------------------------

	/** The bank, locked, for a change: a platform bank is read only in a school, an archived bank takes no questions. */
	private BankRow writable(Caller caller, UUID bankId) {
		BankRow bank = this.banks.require(caller, bankId, true);
		if (!caller.platform() && bank.platform()) {
			throw ApiException.forbidden("exam.bank_read_only");
		}
		return bank;
	}

	private void requireContributor(Caller caller, BankRow bank) {
		if (!this.banks.canContribute(caller, bank)) {
			throw ApiException.forbidden("exam.not_allowed");
		}
		requireOpen(bank);
	}

	/** Changing or retiring a question: the editor's right, in a bank that is still open (see {@link #mayEdit}). */
	private void requireEditor(Caller caller, BankRow bank, UUID author) {
		if (!this.banks.canEdit(caller, bank, author)) {
			throw ApiException.forbidden("exam.not_allowed");
		}
		requireOpen(bank);
	}

	private static boolean open(BankRow bank) {
		return bank.status() == BankStatus.ACTIVE;
	}

	private static void requireOpen(BankRow bank) {
		if (!open(bank)) {
			throw ApiException.conflict("exam.bank_archived");
		}
	}

	private static void requireTeam(Caller caller, UUID subjectId) {
		if (subjectId == null) {
			throw ApiException.badRequest("exam.subject_required");
		}
		if (!caller.manager() && !caller.subjects().contains(subjectId)) {
			throw ApiException.forbidden("exam.not_allowed");
		}
	}

	private BankKeyed require(UUID bankId, UUID questionId, boolean lock) {
		return this.keyed.question(bankId, questionId, lock).orElseThrow(() -> ApiException.notFound("exam.question_not_found"));
	}

	private boolean reviewRequired(Caller caller) {
		return !caller.platform() && this.settings.getBoolean(REVIEW_REQUIRED, SettingScope.school(caller.schoolId()));
	}

	private static boolean wrote(Caller caller, UUID createdBy, UUID updatedBy) {
		return createdBy.equals(caller.userId()) || updatedBy.equals(caller.userId());
	}

	/** The one answer for "may change this question", in the list and in the single read. */
	private boolean mayEdit(Caller caller, BankRow bank, QuestionStatus status, UUID author) {
		return open(bank) && status != QuestionStatus.RETIRED && this.banks.canEdit(caller, bank, author);
	}

	/** The one answer for "may approve this version": what {@link #approve} accepts for a draft. */
	private boolean mayApprove(Caller caller, BankRow bank, QuestionStatus status, UUID author, UUID lastEditor, boolean review) {
		return bank.status() == BankStatus.ACTIVE && status == QuestionStatus.DRAFT && this.banks.canContribute(caller, bank)
				&& !(review && wrote(caller, author, lastEditor));
	}

	private Normalized normalize(QuestionRequest r) {
		if (PlainText.clean(r.prompt()).isEmpty()) {
			throw ApiException.badRequest("quiz.question_invalid");
		}
		language(r.language());
		return QuizGrader.normalize(new QuizQuestionRequest(null, r.type(), r.prompt(), r.options(), r.targets(), r.key(), r.points(), r.explanation()));
	}

	/** The language code, or null; one the platform does not have is refused. */
	private String language(String code) {
		if (code == null || code.isBlank()) {
			return null;
		}
		if (!this.jdbc.sql("select exists (select 1 from languages where code = :code)").param("code", code).query(Boolean.class).single()) {
			throw ApiException.badRequest("exam.language_invalid");
		}
		return code;
	}

	private UUID insert(BankRow bank, UUID by, QuestionRequest r, Normalized n) {
		UUID id = Ids.newId();
		QuestionType type = r.type();
		this.jdbc.sql("""
				insert into bank_questions (id, bank_id, school_id, question_type, prompt, options, correct_answer, points, explanation, difficulty, language,
				                            created_by, updated_by)
				values (:id, :bank, :school, :type, :prompt, cast(:options as jsonb), cast(:key as jsonb), :points, :explanation, :difficulty, :language, :by, :by)""")
			.param("id", id)
			.param("bank", bank.id())
			.param("school", bank.schoolId())
			.param("type", type.name())
			.param("prompt", PlainText.clean(r.prompt()))
			.param("options", this.rows.storeOptions(n.options(), n.targets()))
			.param("key", this.rows.storeKey(n.key()))
			.param("points", r.points())
			.param("explanation", blankToNull(r.explanation()))
			.param("difficulty", r.difficulty())
			.param("language", language(r.language()))
			.param("by", by)
			.update();
		return id;
	}

	private boolean ofSchool(String table, UUID id, UUID schoolId) {
		return this.jdbc.sql("select exists (select 1 from " + table + " where id = :id and school_id = :school)")
			.param("id", id)
			.param("school", schoolId)
			.query(Boolean.class)
			.single();
	}

	private Bank view(Caller caller, BankRow b) {
		int[] counts = this.jdbc.sql("""
				select count(*) filter (where status <> 'RETIRED') as total, count(*) filter (where status = 'APPROVED') as approved
				from bank_questions where bank_id = :id""")
			.param("id", b.id())
			.query((rs, i) -> new int[] { rs.getInt("total"), rs.getInt("approved") })
			.single();
		return new Bank(b.id(), b.platform(), b.name(), b.subjectId(), b.gradeLevelId(), b.visibility(), b.status(), b.ownerId().equals(caller.userId()),
				this.banks.canContribute(caller, b), this.banks.canManage(caller, b), counts[0], counts[1], b.createdAt(), b.countryCode(), b.educationSystemId());
	}

	/** The country a platform bank is meant for: one the platform has (never a literal), or the bank's scope is refused. */
	private String scopeCountry(String code) {
		if (code == null) {
			return null;
		}
		if (!this.jdbc.sql("select exists (select 1 from countries where code = :code)").param("code", code).query(Boolean.class).single()) {
			throw ApiException.badRequest("exam.bank_scope_invalid");
		}
		return code;
	}

	private UUID scopeSystem(UUID id) {
		if (id == null) {
			return null;
		}
		if (!this.jdbc.sql("select exists (select 1 from education_systems where id = :id)").param("id", id).query(Boolean.class).single()) {
			throw ApiException.badRequest("exam.bank_scope_invalid");
		}
		return id;
	}

	/** An education system of one country cannot be offered in another country. */
	private void requireConsistent(String country, UUID system) {
		if (country == null || system == null) {
			return;
		}
		String of = this.jdbc.sql("select country_code from education_systems where id = :id").param("id", system).query(String.class).optional().orElse(null);
		if (of != null && !of.equals(country)) {
			throw ApiException.badRequest("exam.bank_scope_invalid");
		}
	}

	private static String text(String raw) {
		String clean = PlainText.clean(raw);
		if (clean.isEmpty()) {
			throw ApiException.badRequest("grading.text_required");
		}
		return clean;
	}

	private static String blankToNull(String raw) {
		if (raw == null) {
			return null;
		}
		String clean = PlainText.clean(raw);
		return clean.isEmpty() ? null : clean;
	}

	private void record(String action, UUID targetId, UUID schoolId) {
		this.audit.record(AuditEntry.of(action, AuditOutcome.SUCCESS).target(action.contains(".bank.") ? "question_bank" : "bank_question", targetId).school(schoolId));
	}

}
