package com.nemaz.school.identity.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.common.security.RequiresStepUp;
import com.nemaz.school.identity.application.AccountLockService;
import com.nemaz.school.identity.application.AccountLockService.LockAction;
import com.nemaz.school.identity.application.AccountLockService.LockHistoryEntry;
import com.nemaz.school.identity.application.AccountLockService.LockReason;
import com.nemaz.school.identity.application.AccountLockService.LockReasonCode;
import com.nemaz.school.identity.application.MfaService;
import com.nemaz.school.identity.application.MfaService.ResetReason;
import com.nemaz.school.identity.application.PlatformUserSearch;
import com.nemaz.school.identity.application.PlatformUserSearch.UserSummary;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Platform administration of accounts (M13d, docs/Safeguarding_Rules.md S7.1): exact search, lock, unlock and the lock history.
 * Every permission is checked at PLATFORM scope only (a school, organization or country role never reaches these endpoints).
 * Lock and unlock are deliberately not {@code @Idempotent}: repeating one is harmless, the second answers 409.
 */
@RestController
@RequestMapping("/api/v1/platform/users")
@Tag(name = "platform-users")
public class PlatformUserController {

	private final PlatformUserSearch search;

	private final AccountLockService locks;

	private final MfaService mfa;

	PlatformUserController(PlatformUserSearch search, AccountLockService locks, MfaService mfa) {
		this.search = search;
		this.locks = locks;
		this.mfa = mfa;
	}

	@PostMapping("/search")
	@PreAuthorize("@authz.platform('" + Permissions.PLATFORM_USERS_SEARCH + "')")
	@Operation(operationId = "searchPlatformUser", summary = """
			Find one account by EXACTLY ONE of an exact phone (read in country, else the platform default), email or id \
			(platform.users.search). The criterion travels in the body, never in the URL (proxies and access logs keep URLs). \
			No partial match, no listing: one masked summary or 404 user.not_found; never cached (Cache-Control: no-store). \
			Rate limited per caller (429 with Retry-After); every search is audited with the criterion kind and the result, \
			never the value""")
	public ResponseEntity<PlatformUserSummary> search(@Valid @RequestBody UserSearchRequest request) {
		PlatformUserSummary found = PlatformUserSummary.from(this.search.search(CurrentUser.require(), request.phone(),
				request.email(), request.id(), request.country()));
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(found);
	}

	@PostMapping("/{userId}/lock")
	@PreAuthorize("@authz.platform('" + Permissions.PLATFORM_USERS_LOCK + "')")
	@RequiresStepUp
	@Operation(operationId = "lockUserAccount", summary = """
			Lock an account platform-wide (platform.users.lock: platform moderators and administrators). Every session is revoked \
			at once (sockets and push devices close); nothing is deleted. A reason code is required, the optional note (at most \
			500 characters) is kept only in the lock history, never in the audit log. Nobody locks themself (409 \
			user.cannot_lock_self); only a platform administrator locks platform staff (403 user.lock_not_allowed); 409 \
			user.already_locked, user.not_lockable""")
	public AccountLockState lock(@PathVariable UUID userId, @Valid @RequestBody LockRequest request) {
		return AccountLockState.from(this.locks.lock(CurrentUser.require(), userId, request.reasonCode(), request.note()));
	}

	@PostMapping("/{userId}/unlock")
	@PreAuthorize("@authz.platform('" + Permissions.PLATFORM_USERS_LOCK + "')")
	@RequiresStepUp
	@Operation(operationId = "unlockUserAccount", summary = """
			Unlock a LOCKED account (platform.users.lock); the person signs in again. Also lifts a lock that a moderation case \
			applied (the case history is not rewritten). Same reason and note rules as the lock; 409 user.not_locked""")
	public AccountLockState unlock(@PathVariable UUID userId, @Valid @RequestBody LockRequest request) {
		return AccountLockState.from(this.locks.unlock(CurrentUser.require(), userId, request.reasonCode(), request.note()));
	}

	@PostMapping("/{userId}/mfa/reset")
	@PreAuthorize("@authz.platform('" + Permissions.PLATFORM_USERS_MFA_RESET + "')")
	@RequiresStepUp
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "resetUserSecondFactor", summary = """
			Remove the second factor of another account, e.g. a lost phone (U-51; platform.users.mfa_reset: platform administrators). \
			Every session of the account ends at once and its owner is told; with a reason code, audited (never a note). Needs a \
			fresh second factor of the administrator (403 mfa.step_up_required). 404 user.not_found, 409 mfa.cannot_reset_self (switch \
			your own off in your account), mfa.not_enrolled""")
	public void resetSecondFactor(@PathVariable UUID userId, @Valid @RequestBody SecondFactorResetRequest request) {
		this.mfa.resetByAdmin(CurrentUser.require(), userId, request.reasonCode());
	}

	@GetMapping("/{userId}/lock-history")
	@PreAuthorize("@authz.platform('" + Permissions.PLATFORM_USERS_LOCK + "')")
	@Operation(operationId = "listUserLockHistory",
			summary = "The account's locks and unlocks, newest first, with reason codes and notes (platform.users.lock)")
	public CursorPage<LockHistoryItem> history(@PathVariable UUID userId, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return this.locks.history(userId, cursor, limit).map(LockHistoryItem::from);
	}

	/**
	 * Exactly one of {@code phone}, {@code email} or {@code id} (checked by the search); {@code country} only reads a national
	 * phone number. The values are personal data: never logged ({@link #toString()} names only which are present).
	 */
	@Schema(name = "PlatformUserSearchRequest")
	public record UserSearchRequest(@Size(max = 32, message = "validation.tooLong") String phone,
			@Size(max = 254, message = "validation.tooLong") String email,
			@Size(max = 64, message = "validation.tooLong") String id,
			@Pattern(regexp = "^[A-Z]{2}$", message = "validation.invalid") String country) {

		@Override
		public String toString() {
			return "UserSearchRequest[phone=" + (this.phone != null ? "redacted" : "null") + ", email="
					+ (this.email != null ? "redacted" : "null") + ", id=" + (this.id != null ? "redacted" : "null")
					+ ", country=" + this.country + "]";
		}

	}

	/** {@code note}: optional plain text of at most 500 characters, stored only in the lock history. */
	@Schema(name = "AccountLockRequest")
	public record LockRequest(@NotNull(message = "validation.required") LockReason reasonCode,
			@Size(max = 2000, message = "validation.tooLong") String note) {

		@Override
		public String toString() {
			return "LockRequest[reasonCode=" + this.reasonCode + ", note=redacted]";
		}

	}

	@Schema(name = "SecondFactorResetRequest")
	public record SecondFactorResetRequest(@NotNull(message = "validation.required") ResetReason reasonCode) {
	}

	@Schema(name = "AccountLockState")
	public record AccountLockState(@NotNull UUID userId,
			@NotNull @Schema(allowableValues = { "LOCKED", "ACTIVE" }) String status) {

		static AccountLockState from(AccountLockService.LockState s) {
			return new AccountLockState(s.userId(), s.status());
		}

	}

	@Schema(name = "PlatformUserSummary", description = "One account, masked: never the full phone or email")
	public record PlatformUserSummary(@NotNull UUID id, @NotNull String displayName, String maskedPhone, String maskedEmail,
			@NotNull @Schema(allowableValues = { "PENDING", "ACTIVE", "LOCKED", "SUSPENDED", "DEACTIVATED" }) String status,
			@NotNull @Schema(allowableValues = { "STANDARD", "MANAGED" }) String accountType, @NotNull Instant createdAt,
			@NotNull @Schema(description = "Role codes held at PLATFORM or COUNTRY scope (platform staff); empty for everybody else") List<String> platformRoles,
			@NotNull @Schema(description = "U-51: the account has a second factor (on, or waiting for its first code) that a platform administrator could reset") boolean secondFactor) {

		static PlatformUserSummary from(UserSummary s) {
			return new PlatformUserSummary(s.id(), s.displayName(), s.maskedPhone(), s.maskedEmail(), s.status(),
					s.accountType(), s.createdAt(), s.platformRoles(), s.secondFactor());
		}

	}

	@Schema(name = "AccountLockHistoryItem")
	public record LockHistoryItem(@NotNull UUID id, @NotNull LockAction action, @NotNull LockReasonCode reasonCode,
			String note, @NotNull UUID actorId, String actorDisplayName,
			@Schema(description = "The moderation case whose decision locked or unlocked the account") UUID moderationCaseId,
			@NotNull Instant occurredAt) {

		static LockHistoryItem from(LockHistoryEntry e) {
			return new LockHistoryItem(e.id(), e.action(), e.reasonCode(), e.note(), e.actorId(), e.actorDisplayName(),
					e.moderationCaseId(), e.occurredAt());
		}

		@Override
		public String toString() {
			return "LockHistoryItem[id=" + this.id + ", action=" + this.action + "]";
		}

	}

}
