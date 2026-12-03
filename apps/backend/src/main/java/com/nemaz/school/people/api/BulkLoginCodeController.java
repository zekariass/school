package com.nemaz.school.people.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.people.application.LoginCodeService;
import com.nemaz.school.people.application.LoginCodeService.BulkIssueRequest;
import com.nemaz.school.people.application.LoginCodeService.ClassSheet;
import com.nemaz.school.people.application.LoginCodeService.CodeType;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Login-code sheets for several classes in one call (the start of a school year). Like the per-class call it carries no
 * {@code Idempotency-Key} (the codes would be kept in the replay store) and answers {@code Cache-Control: no-store}.
 */
@RestController
@RequestMapping("/api/v1/schools/{schoolId}/login-codes")
@Tag(name = "student-login-codes")
public class BulkLoginCodeController {

	private final LoginCodeService codes;

	BulkLoginCodeController(LoginCodeService codes) {
		this.codes = codes;
	}

	@PostMapping("/bulk")
	@Operation(operationId = "issueLoginCodesForClasses",
			summary = "Issue new login codes for every ACTIVE student of several classes (all-or-none; a student in more than one class gets one code, on the first class that names them); their previous live codes are revoked. The plaintext codes are in this response only, with Cache-Control: no-store")
	public ResponseEntity<List<ClassSheet>> issue(@PathVariable UUID schoolId, @Valid @RequestBody BulkCodesRequest r) {
		List<ClassSheet> sheets = this.codes.issueForClasses(CurrentUser.require(), schoolId,
				new BulkIssueRequest(r.classIds(), r.type(), r.ttlDays()));
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("Pragma", "no-cache").body(sheets);
	}

	public record BulkCodesRequest(
			@NotEmpty(message = "validation.required") @Size(max = 40, message = "validation.tooLong") List<@NotNull UUID> classIds,
			@Schema(description = "QR, TEXT or BOTH (default TEXT)") CodeType type,
			@Min(value = 1, message = "validation.invalid") @Max(value = 730, message = "validation.invalid") @Schema(description = "Days the codes stay valid (1-730); default setting students.login_code.ttl_days") Integer ttlDays) {
	}

}
