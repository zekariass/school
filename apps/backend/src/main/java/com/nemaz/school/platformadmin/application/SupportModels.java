package com.nemaz.school.platformadmin.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Requests and answers of the support view (M13d). {@link SupportAccountView} and everything it contains is an ALLOWLIST: a new
 * field must be added to {@code SupportAccountSchemaTest} on purpose, after checking it is neither content, a child's data
 * other than the account's own, nor a secret.
 */
public final class SupportModels {

	private SupportModels() {
	}

	public enum SupportReasonCode {

		SIGN_IN_PROBLEM, NOTIFICATIONS, SCHOOL_REQUEST, ACCOUNT_STATUS, OTHER

	}

	/** {@code reason}: mandatory plain text of 10 to 500 characters (after cleaning), kept only in the session row. */
	@Schema(name = "SupportSessionOpenRequest")
	public record OpenRequest(@NotNull(message = "validation.required") UUID userId,
			@NotNull(message = "validation.required") SupportReasonCode reasonCode,
			@NotNull(message = "validation.required") @Size(max = 2000, message = "validation.tooLong") String reason) {

		/** The reason is text a person wrote about somebody: never in a log. */
		@Override
		public String toString() {
			return "OpenRequest[userId=" + this.userId + ", reasonCode=" + this.reasonCode + ", reason=redacted]";
		}

	}

	@Schema(name = "SupportSession", description = "A support agent's open window on one account")
	public record SessionView(@NotNull UUID id, @NotNull UUID targetUserId, @NotNull SupportReasonCode reasonCode,
			@NotNull Instant openedAt, @NotNull Instant expiresAt) {
	}

	@Schema(name = "SupportSessionOversight", description = """
			One support session for platform administrators (audit.read): who looked at whom, why (the reason text), when and how \
			often""")
	public record OversightRow(@NotNull UUID id, @NotNull UUID agentId, String agentDisplayName, @NotNull UUID targetUserId,
			@NotNull SupportReasonCode reasonCode, @NotNull String reason, @NotNull Instant openedAt, @NotNull Instant expiresAt,
			Instant closedAt, @NotNull @Schema(allowableValues = { "OPEN", "CLOSED", "EXPIRED" }) String state,
			@NotNull int readCount, Instant lastReadAt) {

		@Override
		public String toString() {
			return "OversightRow[id=" + this.id + ", reasonCode=" + this.reasonCode + "]";
		}

	}

	// --- the support account view (allowlist) ----------------------------------------------------------------------------

	@Schema(name = "SupportAccountView", description = """
			A read-only view of one account for support (allowlist). Never content (messages, posts, portfolio, announcements), \
			incidents or cases, children's names other than the account's own, tokens, addresses or secrets.""")
	public record SupportAccountView(@NotNull SupportSessionWindow session, @NotNull SupportAccount account,
			@NotNull List<SupportSchoolMembership> memberships, @NotNull List<SupportOtherRole> otherRoles,
			@NotNull List<SupportDevice> devices, @NotNull List<SupportAuditEvent> recentActivity,
			@NotNull List<SupportDelivery> notificationDeliveries, @NotNull SupportLockState lock) {
	}

	@Schema(name = "SupportSessionWindow")
	public record SupportSessionWindow(@NotNull UUID id, @NotNull Instant expiresAt) {
	}

	@Schema(name = "SupportAccount", description = "The account itself; phone and email are masked")
	public record SupportAccount(@NotNull UUID id, @NotNull String displayName,
			@NotNull @Schema(allowableValues = { "PENDING", "ACTIVE", "LOCKED", "SUSPENDED", "DEACTIVATED" }) String status,
			@NotNull @Schema(allowableValues = { "STANDARD", "MANAGED" }) String accountType, @NotNull Instant createdAt,
			Instant lastSignInAt, String maskedPhone, String maskedEmail, String preferredLanguage, String homeCountry) {
	}

	@Schema(name = "SupportSchoolMembership", description = """
			What the account is at one school: role codes held there, a staff or student record, and as a guardian only the \
			number of linked children and the count of links per status (never the children)""")
	public record SupportSchoolMembership(UUID schoolId, String schoolName, @NotNull List<String> roleCodes,
			SupportStaffMembership staff, SupportStudentMembership student, SupportGuardianMembership guardian) {
	}

	@Schema(name = "SupportStaffMembership")
	public record SupportStaffMembership(
			@NotNull @Schema(allowableValues = { "TEACHER", "ADMINISTRATOR", "SUPPORT_STAFF" }) String staffType,
			@NotNull String status) {
	}

	@Schema(name = "SupportStudentMembership")
	public record SupportStudentMembership(@NotNull String status) {
	}

	@Schema(name = "SupportGuardianMembership", description = "Counts only: never a child's name or id")
	public record SupportGuardianMembership(@NotNull int linkedChildren, @NotNull List<SupportLinkCount> links) {
	}

	@Schema(name = "SupportLinkCount")
	public record SupportLinkCount(
			@NotNull @Schema(allowableValues = { "PENDING", "ACTIVE", "REJECTED", "REVOKED" }) String status,
			@NotNull int count) {
	}

	@Schema(name = "SupportOtherRole", description = "A role held above a school (an organization), as a code and its level")
	public record SupportOtherRole(@NotNull String roleCode, @NotNull String scopeLevel) {
	}

	@Schema(name = "SupportDevice", description = """
			A signed-in session or a registered push device: never a token, an address, a user agent or an id""")
	public record SupportDevice(@NotNull boolean sessionActive, Instant startedAt, Instant lastSeenAt, Instant sessionExpiresAt,
			@Schema(allowableValues = { "PASSWORD", "OTP", "FEDERATED", "LOGIN_CODE" }) String signInMethod,
			@Schema(allowableValues = { "IOS", "ANDROID", "WEB" }) String platform, String appVersion,
			@NotNull boolean pushRegistered) {
	}

	@Schema(name = "SupportAuditEvent", description = """
			One recent audit row where the account acted or was the target: the action code, outcome and school only (no \
			address, user agent, changes or metadata). Safeguarding and support actions are left out.""")
	public record SupportAuditEvent(@NotNull Instant occurredAt, @NotNull String action,
			@NotNull @Schema(allowableValues = { "SUCCESS", "DENIED", "FAILURE" }) String outcome, UUID schoolId,
			@NotNull @Schema(allowableValues = { "ACTOR", "TARGET" }) String relation) {
	}

	@Schema(name = "SupportDelivery", description = """
			One notification delivery to the account: type, channel and status only, never the title, body or data""")
	public record SupportDelivery(@NotNull String notificationType,
			@NotNull @Schema(allowableValues = { "PUSH", "EMAIL", "SMS", "VOICE" }) String channel,
			@NotNull @Schema(allowableValues = { "QUEUED", "SENT", "DELIVERED", "FAILED", "SUPPRESSED" }) String status,
			@NotNull Instant createdAt, Instant sentAt,
			@Schema(description = "A short code (provider error kind or suppression reason), never a provider message") String failureCode) {
	}

	@Schema(name = "SupportLockState", description = "Whether the account is locked and the latest lock action's reason code (never its note)")
	public record SupportLockState(@NotNull boolean locked,
			@Schema(allowableValues = { "LOCK", "UNLOCK" }) String latestAction, String latestReasonCode,
			Instant latestActionAt) {
	}

}
