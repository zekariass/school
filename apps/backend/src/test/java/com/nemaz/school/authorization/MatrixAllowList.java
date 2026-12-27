package com.nemaz.school.authorization;

import java.util.Map;
import java.util.TreeMap;

/**
 * Endpoints that have no case in {@link AuthorizationMatrixTest}, each with the reason. The coverage guard
 * ({@code AuthorizationMatrixTest#everyEndpointHasAMatrixCaseOrAJustifiedException}) fails for an endpoint that is neither covered
 * nor listed here, and for a listed endpoint that does not exist or that has a case after all.
 *
 * <p>
 * An entry is justified only when the endpoint is public by design ({@code SecurityConfig}: there is no persona to allow or deny)
 * or acts only on the caller's own session, and is tested by its own class, which the reason names. Every other endpoint gets a
 * case in the matrix. Keys are {@code METHOD path-pattern}.
 */
final class MatrixAllowList {

	static final Map<String, String> ENTRIES = new TreeMap<>();

	static {
		String signIn = "public by design (SecurityConfig.PUBLIC_AUTH_ENDPOINTS): it is how a person gets a token, so there is no persona to deny; "
				+ "refused input, lockout and rate limits are tested in ";
		publicEndpoint("GET /api/v1/meta", "public by design (SecurityConfig): the platform's default country and enabled countries for the sign-in "
				+ "screens before anyone has an account; tested in ApiBehaviourTest and CountryConfigTest");
		publicEndpoint("POST /api/v1/auth/otp/request", signIn + "OtpSignInTest");
		publicEndpoint("POST /api/v1/auth/otp/verify", signIn + "OtpSignInTest");
		publicEndpoint("POST /api/v1/auth/password", signIn + "PasswordSignInTest");
		publicEndpoint("POST /api/v1/auth/login-code", signIn + "LoginCodeSignInTest");
		// u51 second factor
		publicEndpoint("POST /api/v1/auth/mfa/verify", signIn + "SecondFactorTest (the challenge token of the first step is the "
				+ "credential: single use, five answers, five minutes; replay, limits) and SecondFactorNoSecretLeakTest");
		String ownFactor = "needs a sign-in but acts only on the caller's own second factor (no id in the path), and would switch the shared "
				+ "personas' second factor on or off for the other cases: tested by ";
		publicEndpoint("POST /api/v1/me/mfa/totp", ownFactor + "SecondFactorTest#enrolmentShowsTheSecretOnceAndNeedsAFirstCode and "
				+ "#anAccountManagedByASchoolCannotEnrol");
		publicEndpoint("POST /api/v1/me/mfa/totp/confirm", ownFactor + "SecondFactorTest#enrolmentShowsTheSecretOnceAndNeedsAFirstCode and "
				+ "#aShownSecretWaitsFifteenMinutesForItsFirstCode");
		publicEndpoint("POST /api/v1/me/mfa/verify", ownFactor + "SecondFactorTest#everySessionOfAnEnrolledAccountMustProveTheFactor, "
				+ "#aCodeIsNeverAcceptedTwice and #codeChecksAreLimitedPerAccount");
		publicEndpoint("POST /api/v1/me/mfa/disable", ownFactor + "SecondFactorTest#switchingOffNeedsAFreshCodeAndEndsTheOtherSessions");
		publicEndpoint("POST /api/v1/me/mfa/recovery-codes", ownFactor + "SecondFactorTest#recoveryCodesWorkOnceAndCanBeReplaced");
		publicEndpoint("POST /api/v1/auth/refresh", signIn + "TokenLifecycleTest (the refresh token is the credential, not a bearer token)");
		publicEndpoint("POST /api/v1/auth/logout", signIn + "TokenLifecycleTest (the refresh token is the credential, not a bearer token)");
		publicEndpoint("POST /api/v1/invitations/otp", "public by design (SecurityConfig): a guardian invited by a school proves a phone or "
				+ "e-mail before having an account; the invitation token is the credential; tested in GuardianInvitationFlowTest and "
				+ "InvitationAccountSafetyTest");
		publicEndpoint("POST /api/v1/invitations/accept", "public by design (SecurityConfig): accepts an invitation with its token and a "
				+ "one-time code; tested in GuardianInvitationFlowTest and InvitationAccountSafetyTest");
		// t3 payments (M22a)
		publicEndpoint("POST /api/v1/payments/webhooks/{provider}", "public by design (SecurityConfig.PUBLIC_WEBHOOK_ENDPOINTS): a payment "
				+ "provider calls it server to server and its signature is the credential (bearer headers are ignored), so there is no persona "
				+ "to allow or deny; forged, replayed, stale, oversized and unknown-provider webhooks, the rate limit and a provider outage "
				+ "are tested in PaymentWebhookTest, leaks in PaymentNoSecretLeakTest");
		// sms production delivery
		publicEndpoint("POST /api/v1/sms/receipts/{providerId}", "public by design (SecurityConfig.PUBLIC_WEBHOOK_ENDPOINTS): an SMS provider "
				+ "calls it server to server and its HMAC signature or shared token is the credential (bearer headers are ignored), so there "
				+ "is no persona to allow or deny; forged, replayed, oversized, unknown-provider and unsigned receipts and the rate limit are "
				+ "tested in SmsReceiptTest");
		// e-mail through ZeptoMail (docs/as-built/email-zeptomail.md)
		publicEndpoint("POST /api/v1/email/webhooks/zeptomail", "public by design (SecurityConfig.PUBLIC_WEBHOOK_ENDPOINTS): the e-mail "
				+ "provider calls it server to server and its HMAC-SHA256 signature over the raw body is the credential (bearer headers are "
				+ "ignored), so there is no persona to allow or deny; forged, tampered, stale, wrong-algorithm, unsigned and oversized notices, "
				+ "the bearer-less access and the fail-closed rate limit are tested in ZeptoMailWebhookTest, leaks in EmailNoSecretLeakTest");
		// M45 online classroom
		publicEndpoint("POST /api/v1/classroom/webhooks/realtimekit", "public by design (SecurityConfig.PUBLIC_WEBHOOK_ENDPOINTS): the video "
				+ "provider calls it server to server and its RSA signature over the raw body is the credential (bearer headers are ignored), "
				+ "so there is no persona to allow or deny; forged, tampered, re-serialized, unsigned, replayed, oversized and unknown-meeting "
				+ "notices and the fail-closed rate limit are tested in ClassroomWebhookTest, leaks in ClassroomNoSecretLeakTest");
		publicEndpoint("POST /api/v1/auth/logout-all", "needs a sign-in but acts only on the caller's own sessions and revokes them, which "
				+ "would invalidate the shared persona tokens for the other cases: tested separately by "
				+ "AuthorizationMatrixTest#logoutAllNeedsASignInAndEndsOnlyTheCallersSessions and TokenLifecycleTest");
	}

	private MatrixAllowList() {
	}

	private static void publicEndpoint(String key, String reason) {
		ENTRIES.put(key, reason);
	}

}
