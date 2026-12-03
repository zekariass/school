package com.nemaz.school.grading.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.curriculum.ObjectiveTag;
import com.nemaz.school.grading.application.BankModels.ApproveRequest;
import com.nemaz.school.grading.application.BankModels.Approved;
import com.nemaz.school.grading.application.BankModels.Bank;
import com.nemaz.school.grading.application.BankModels.BankCopyRequest;
import com.nemaz.school.grading.application.BankModels.BankRequest;
import com.nemaz.school.grading.application.BankModels.BankUpdateRequest;
import com.nemaz.school.grading.application.BankModels.ImportRequest;
import com.nemaz.school.grading.application.BankModels.ImportResult;
import com.nemaz.school.grading.application.BankModels.QuestionDetail;
import com.nemaz.school.grading.application.BankModels.QuestionRef;
import com.nemaz.school.grading.application.BankModels.QuestionRequest;
import com.nemaz.school.grading.application.BankModels.QuestionStatus;
import com.nemaz.school.grading.application.BankModels.QuestionSummary;
import com.nemaz.school.grading.application.BankModels.QuestionUpdateRequest;
import com.nemaz.school.grading.application.BankTags;
import com.nemaz.school.grading.application.GradingModels.ObjectivesRequest;
import com.nemaz.school.grading.application.QuestionBankService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The question banks of a school (M42): for its teachers and holders of {@code school.exams.manage}, never students or guardians
 * (403 {@code exam.not_allowed} for members, 404 for strangers). A bank the caller may not read is 404
 * {@code exam.bank_not_found}; platform banks are read only here. <b>Staff only:</b> a single question carries its solution.
 */
@RestController
@RequestMapping("/api/v1/schools/{schoolId}/question-banks")
@Tag(name = "question-banks")
public class QuestionBankController {

	private final QuestionBankService banks;

	private final BankTags tags;

	QuestionBankController(QuestionBankService banks, BankTags tags) {
		this.banks = banks;
		this.tags = tags;
	}

	@GetMapping
	@Operation(operationId = "listQuestionBanks", summary = "The banks the caller may read, newest first. 403 exam.not_allowed / exam.feature_disabled")
	public CursorPage<Bank> list(@PathVariable UUID schoolId, @RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.banks.list(CurrentUser.require(), schoolId, cursor, limit);
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createQuestionBank", summary = "A new bank owned by the caller. 400 exam.subject_required / grading.subject_invalid / exam.grade_invalid")
	public Bank create(@PathVariable UUID schoolId, @Valid @RequestBody BankRequest r) {
		return this.banks.create(CurrentUser.require(), schoolId, r);
	}

	@GetMapping("/{bankId}")
	@Operation(operationId = "getQuestionBank", summary = "404 exam.bank_not_found")
	public Bank get(@PathVariable UUID schoolId, @PathVariable UUID bankId) {
		return this.banks.get(CurrentUser.require(), schoolId, bankId);
	}

	@PatchMapping("/{bankId}")
	@Operation(operationId = "updateQuestionBank", summary = "Name, visibility, status. 403 exam.not_allowed / exam.bank_read_only")
	public Bank update(@PathVariable UUID schoolId, @PathVariable UUID bankId, @Valid @RequestBody BankUpdateRequest r) {
		return this.banks.update(CurrentUser.require(), schoolId, bankId, r);
	}

	@PostMapping("/{bankId}/copy")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "copyPlatformQuestionBank", summary = "A private copy of a platform bank in the school, its questions as drafts. 409 exam.copy_platform_only")
	public Bank copy(@PathVariable UUID schoolId, @PathVariable UUID bankId, @Valid @RequestBody BankCopyRequest r) {
		return this.banks.copy(CurrentUser.require(), schoolId, bankId, r);
	}

	@GetMapping("/{bankId}/questions")
	@Operation(operationId = "listBankQuestions", summary = "The questions without options or solution")
	public CursorPage<QuestionSummary> questions(@PathVariable UUID schoolId, @PathVariable UUID bankId, @RequestParam(required = false) QuestionStatus status,
			@RequestParam(required = false) Integer difficulty, @RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.banks.questions(CurrentUser.require(), schoolId, bankId, status, difficulty, cursor, limit);
	}

	@PostMapping("/{bankId}/questions")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "addBankQuestion", summary = "A new DRAFT question. 400 quiz.question_invalid / quiz.key_invalid / exam.language_invalid; 409 exam.bank_archived")
	public QuestionRef add(@PathVariable UUID schoolId, @PathVariable UUID bankId, @Valid @RequestBody QuestionRequest r) {
		return this.banks.add(CurrentUser.require(), schoolId, bankId, r);
	}

	@GetMapping("/{bankId}/questions/{questionId}")
	@Operation(operationId = "getBankQuestion", summary = "A question with its solution (staff only). 404 exam.question_not_found")
	public QuestionDetail question(@PathVariable UUID schoolId, @PathVariable UUID bankId, @PathVariable UUID questionId) {
		return this.banks.question(CurrentUser.require(), schoolId, bankId, questionId);
	}

	@PutMapping("/{bankId}/questions/{questionId}")
	@Operation(operationId = "updateBankQuestion", summary = "A new version, back to DRAFT. 409 exam.question_changed / exam.question_retired")
	public QuestionRef change(@PathVariable UUID schoolId, @PathVariable UUID bankId, @PathVariable UUID questionId,
			@Valid @RequestBody QuestionUpdateRequest r) {
		return this.banks.change(CurrentUser.require(), schoolId, bankId, questionId, r);
	}

	@PostMapping("/{bankId}/questions/approve")
	@Operation(operationId = "approveBankQuestions", summary = "Approves questions at the versions read. 403 exam.approver_is_author; 409 exam.question_changed")
	public Approved approve(@PathVariable UUID schoolId, @PathVariable UUID bankId, @Valid @RequestBody ApproveRequest r) {
		return this.banks.approve(CurrentUser.require(), schoolId, bankId, r);
	}

	@PostMapping("/{bankId}/questions/{questionId}/retire")
	@Operation(operationId = "retireBankQuestion", summary = "Never used again; copies already in quizzes stay")
	public QuestionRef retire(@PathVariable UUID schoolId, @PathVariable UUID bankId, @PathVariable UUID questionId) {
		return this.banks.retire(CurrentUser.require(), schoolId, bankId, questionId);
	}

	@PostMapping("/{bankId}/import")
	@Idempotent
	@Operation(operationId = "importBankQuestions", summary = "Imports CSV questions as drafts, all or nothing; problems are line numbers and codes")
	public ImportResult importCsv(@PathVariable UUID schoolId, @PathVariable UUID bankId, @Valid @RequestBody ImportRequest r) {
		return this.banks.importCsv(CurrentUser.require(), schoolId, bankId, r);
	}

	@GetMapping("/{bankId}/questions/{questionId}/objectives")
	@Operation(operationId = "getBankQuestionObjectives", summary = "The learning objectives of a question (empty while curriculum is off)")
	public List<ObjectiveTag> objectives(@PathVariable UUID schoolId, @PathVariable UUID bankId, @PathVariable UUID questionId) {
		return this.tags.get(CurrentUser.require(), schoolId, bankId, questionId);
	}

	@PutMapping("/{bankId}/questions/{questionId}/objectives")
	@Operation(operationId = "putBankQuestionObjectives", summary = "403 curriculum.tag_denied / curriculum.feature_disabled; 422 curriculum.objective_unavailable")
	public List<ObjectiveTag> putObjectives(@PathVariable UUID schoolId, @PathVariable UUID bankId, @PathVariable UUID questionId,
			@Valid @RequestBody ObjectivesRequest r) {
		return this.tags.replace(CurrentUser.require(), schoolId, bankId, questionId, r.objectiveIds());
	}

}
