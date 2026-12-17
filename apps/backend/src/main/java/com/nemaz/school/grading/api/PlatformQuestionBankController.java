package com.nemaz.school.grading.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.curriculum.ObjectiveTag;
import com.nemaz.school.grading.application.BankModels;
import com.nemaz.school.grading.application.BankModels.ApproveRequest;
import com.nemaz.school.grading.application.BankModels.Approved;
import com.nemaz.school.grading.application.BankModels.Bank;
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
import org.springframework.security.access.prepost.PreAuthorize;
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
 * The platform-curated question banks (M42): written by holders of {@code platform.questionbank.manage}, read (never changed) by
 * schools with online exams through their own bank endpoints.
 */
@RestController
@RequestMapping("/api/v1/platform/question-banks")
@Tag(name = "question-banks")
@PreAuthorize("@authz.platform('" + Permissions.PLATFORM_QUESTIONBANK_MANAGE + "')")
public class PlatformQuestionBankController {

	private final QuestionBankService banks;

	private final BankTags tags;

	PlatformQuestionBankController(QuestionBankService banks, BankTags tags) {
		this.banks = banks;
		this.tags = tags;
	}

	@GetMapping
	@Operation(operationId = "listPlatformQuestionBanks")
	public CursorPage<Bank> list(@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.banks.list(CurrentUser.require(), null, cursor, limit);
	}

	@GetMapping("/education-systems")
	@Operation(operationId = "listPlatformQuestionBankEducationSystems",
			summary = "The active education systems a platform bank may be meant for (with the countries from /reference/countries, the picker of the console)")
	public List<BankModels.EducationSystemChoice> educationSystems() {
		return this.banks.educationSystems(CurrentUser.require());
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createPlatformQuestionBank")
	public Bank create(@Valid @RequestBody BankRequest r) {
		return this.banks.create(CurrentUser.require(), null, r);
	}

	@GetMapping("/{bankId}")
	@Operation(operationId = "getPlatformQuestionBank")
	public Bank get(@PathVariable UUID bankId) {
		return this.banks.get(CurrentUser.require(), null, bankId);
	}

	@PatchMapping("/{bankId}")
	@Operation(operationId = "updatePlatformQuestionBank", summary = "Name and status (an ARCHIVED platform bank is not offered to schools)")
	public Bank update(@PathVariable UUID bankId, @Valid @RequestBody BankUpdateRequest r) {
		return this.banks.update(CurrentUser.require(), null, bankId, r);
	}

	@GetMapping("/{bankId}/questions")
	@Operation(operationId = "listPlatformBankQuestions")
	public CursorPage<QuestionSummary> questions(@PathVariable UUID bankId, @RequestParam(required = false) QuestionStatus status,
			@RequestParam(required = false) Integer difficulty, @RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.banks.questions(CurrentUser.require(), null, bankId, status, difficulty, cursor, limit);
	}

	@PostMapping("/{bankId}/questions")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "addPlatformBankQuestion")
	public QuestionRef add(@PathVariable UUID bankId, @Valid @RequestBody QuestionRequest r) {
		return this.banks.add(CurrentUser.require(), null, bankId, r);
	}

	@GetMapping("/{bankId}/questions/{questionId}")
	@Operation(operationId = "getPlatformBankQuestion")
	public QuestionDetail question(@PathVariable UUID bankId, @PathVariable UUID questionId) {
		return this.banks.question(CurrentUser.require(), null, bankId, questionId);
	}

	@PutMapping("/{bankId}/questions/{questionId}")
	@Operation(operationId = "updatePlatformBankQuestion")
	public QuestionRef change(@PathVariable UUID bankId, @PathVariable UUID questionId, @Valid @RequestBody QuestionUpdateRequest r) {
		return this.banks.change(CurrentUser.require(), null, bankId, questionId, r);
	}

	@PostMapping("/{bankId}/questions/approve")
	@Operation(operationId = "approvePlatformBankQuestions")
	public Approved approve(@PathVariable UUID bankId, @Valid @RequestBody ApproveRequest r) {
		return this.banks.approve(CurrentUser.require(), null, bankId, r);
	}

	@PostMapping("/{bankId}/questions/{questionId}/retire")
	@Operation(operationId = "retirePlatformBankQuestion")
	public QuestionRef retire(@PathVariable UUID bankId, @PathVariable UUID questionId) {
		return this.banks.retire(CurrentUser.require(), null, bankId, questionId);
	}

	@PostMapping("/{bankId}/import")
	@Idempotent
	@Operation(operationId = "importPlatformBankQuestions")
	public ImportResult importCsv(@PathVariable UUID bankId, @Valid @RequestBody ImportRequest r) {
		return this.banks.importCsv(CurrentUser.require(), null, bankId, r);
	}

	@GetMapping("/{bankId}/questions/{questionId}/objectives")
	@Operation(operationId = "getPlatformBankQuestionObjectives")
	public List<ObjectiveTag> objectives(@PathVariable UUID bankId, @PathVariable UUID questionId) {
		return this.tags.get(CurrentUser.require(), null, bankId, questionId);
	}

	@PutMapping("/{bankId}/questions/{questionId}/objectives")
	@Operation(operationId = "putPlatformBankQuestionObjectives")
	public List<ObjectiveTag> putObjectives(@PathVariable UUID bankId, @PathVariable UUID questionId, @Valid @RequestBody ObjectivesRequest r) {
		return this.tags.replace(CurrentUser.require(), null, bankId, questionId, r.objectiveIds());
	}

}
