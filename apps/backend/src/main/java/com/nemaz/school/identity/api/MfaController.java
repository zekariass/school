package com.nemaz.school.identity.api;

import java.time.Instant;
import java.util.List;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.identity.application.MfaService;
import com.nemaz.school.identity.application.MfaService.Enrolment;
import com.nemaz.school.identity.application.MfaService.State;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The caller's own second factor (U-51): its state, enrolment with a first code, step-up, switching off and new recovery codes. Every
 * endpoint acts only on the caller's own account (no id in the path). Secrets and recovery codes are returned once, with
 * {@code Cache-Control: no-store}; codes are never logged ({@code toString} is redacted). The enrolment and step-up endpoints stay
 * reachable while a privileged account without a second factor is restricted to enrolling.
 */
@RestController
@RequestMapping("/api/v1/me/mfa")
@Tag(name = "me")
public class MfaController {

	private final MfaService mfa;

	MfaController(MfaService mfa) {
		this.mfa = mfa;
	}

	@GetMapping
	@Operation(operationId = "getMySecondFactor", summary = """
			My second factor: whether it is on, whether my roles require it, and whether this session proved it (and until when a \
			sensitive action needs no new code)""")
	public SecondFactorState state() {
		return SecondFactorState.from(this.mfa.state(CurrentUser.require()));
	}

	@PostMapping("/totp")
	@Operation(operationId = "startSecondFactorEnrolment", summary = """
			Start switching the second factor on: a new secret, shown once, as base32 and as an otpauth:// URI for a QR code the \
			client draws itself (never send it to another service). Confirm it with a first code within expiresIn seconds. 409 \
			mfa.already_enrolled, 403 mfa.not_available (an account managed by a school), 503 mfa.encryption_unavailable""")
	public ResponseEntity<SecondFactorEnrolment> start() {
		Enrolment enrolment = this.mfa.startEnrolment(CurrentUser.require());
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore())
			.body(new SecondFactorEnrolment(enrolment.secret(), enrolment.otpauthUri(), enrolment.expiresIn()));
	}

	@PostMapping("/totp/confirm")
	@Operation(operationId = "confirmSecondFactorEnrolment", summary = """
			Switch the second factor on with the first code of the authenticator app. Returns the recovery codes once; this session \
			counts as verified and every other session of the account ends. 400 mfa.invalid_code, 409 mfa.not_pending, \
			mfa.enrolment_expired""")
	public ResponseEntity<RecoveryCodesResponse> confirm(@Valid @RequestBody SecondFactorCodeRequest r) {
		return recoveryCodes(this.mfa.confirmEnrolment(CurrentUser.require(), r.code()));
	}

	@PostMapping("/verify")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "verifySecondFactorForSession", summary = """
			Prove the second factor for this session (a code of the app or a recovery code): needed after a sign-in that did not ask \
			for it (403 mfa.verification_required) and before a sensitive action (403 mfa.step_up_required); then send the refused \
			request again. 400 mfa.invalid_code, 409 mfa.not_enrolled""")
	public void verify(@Valid @RequestBody SecondFactorCodeRequest r) {
		this.mfa.verify(CurrentUser.require(), r.code());
	}

	@PostMapping("/disable")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "disableSecondFactor", summary = """
			Switch the second factor off with a fresh code; the recovery codes are deleted and the other sessions end. When the \
			account's roles require a second factor, it can then only enrol again. 400 mfa.invalid_code, 409 mfa.not_enrolled""")
	public void disable(@Valid @RequestBody SecondFactorCodeRequest r) {
		this.mfa.disable(CurrentUser.require(), r.code());
	}

	@PostMapping("/recovery-codes")
	@Operation(operationId = "replaceRecoveryCodes", summary = """
			New recovery codes after a fresh code, returned once; the old ones stop working. 400 mfa.invalid_code, 409 \
			mfa.not_enrolled""")
	public ResponseEntity<RecoveryCodesResponse> replaceRecoveryCodes(@Valid @RequestBody SecondFactorCodeRequest r) {
		return recoveryCodes(this.mfa.replaceRecoveryCodes(CurrentUser.require(), r.code()));
	}

	private static ResponseEntity<RecoveryCodesResponse> recoveryCodes(List<String> codes) {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("Pragma", "no-cache").body(new RecoveryCodesResponse(codes));
	}

	public record SecondFactorState(@NotNull @Schema(description = "An authenticator app is set up and on") boolean enrolled,
			@NotNull @Schema(description = "A secret was shown and waits for its first code") boolean pending,
			@NotNull @Schema(description = "The account's roles require a second factor (and the platform enforces it)") boolean required,
			@NotNull @Schema(description = "This session proved the second factor") boolean sessionVerified,
			@Schema(description = "Until when a sensitive action needs no new code; absent when one is needed now") Instant stepUpValidUntil,
			@NotNull int recoveryCodesLeft, Instant enrolledAt) {

		static SecondFactorState from(State s) {
			return new SecondFactorState(s.enrolled(), s.pending(), s.required(), s.sessionVerified(), s.stepUpValidUntil(),
					s.recoveryCodesLeft(), s.enrolledAt());
		}

	}

	@Schema(description = "Shown once: never store it, log it or send it to another service; draw the QR code on the device")
	public record SecondFactorEnrolment(@NotNull @Schema(description = "The secret in base32, to type into an app") String secret,
			@NotNull @Schema(description = "otpauth://totp/... for the QR code") String otpauthUri,
			@NotNull @Schema(description = "Seconds left to confirm it with a first code") long expiresIn) {

		@Override
		public String toString() {
			return "SecondFactorEnrolment[redacted]";
		}

	}

	@Schema(description = "Shown once: each code works once instead of the app's code")
	public record RecoveryCodesResponse(@NotNull List<String> recoveryCodes) {

		@Override
		public String toString() {
			return "RecoveryCodesResponse[redacted]";
		}

	}

	public record SecondFactorCodeRequest(@NotBlank(message = "validation.required") @Size(max = 32,
			message = "validation.tooLong") @Schema(description = "6 digits of the authenticator app, or a recovery code") String code) {

		@Override
		public String toString() {
			return "SecondFactorCodeRequest[redacted]";
		}

	}

}
