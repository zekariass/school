/**
 * Identity (Implementation Plan M1 steps 4-5): users, sign-in and sessions.
 * <ul>
 * <li>Sign-in by one-time code (phone first, or email) or by password (argon2id, lockout).</li>
 * <li>ES256 access tokens (15 minutes; {@code sub}, {@code sid}, no roles) and rotating refresh
 * tokens stored as SHA-256 hashes in {@code auth_sessions}, with reuse detection per token
 * family and a Redis deny-list that stops access tokens of revoked families at once.</li>
 * <li>The bearer-token principal ({@code common.security.CurrentUser}) with the user's role
 * grants from the authorization module; inactive accounts are rejected.</li>
 * <li>{@code /api/v1/me} and the bootstrap platform administrator.</li>
 * <li><b>Second factor (U-51):</b> a TOTP authenticator per account with single-use recovery codes ({@code MfaService},
 * {@code /api/v1/me/mfa/*}); the secret is sealed with {@code school.auth.mfa.encryption.*} ({@code MfaSecretCipher}). An account with
 * one gets a challenge instead of tokens after its code or password ({@code POST /api/v1/auth/mfa/verify}). Privileged accounts
 * ({@code MfaPolicy}: platform or country roles, {@code platform.*}, {@code school.safeguarding.*}, {@code school.messaging.review},
 * {@code school.settings.manage}) must have one while {@code school.auth.mfa.enforce} is on (default; production refuses it off):
 * until then their sessions may only enrol ({@code MfaEnforcement}, 403 {@code mfa.enrolment_required}). Endpoints marked
 * {@code common.security.RequiresStepUp} need a proof within {@code school.auth.mfa.step-up-window} (403
 * {@code mfa.step_up_required}); a session of an account with a factor that never proved it gets 403
 * {@code mfa.verification_required}. A platform administrator resets another account's factor
 * ({@code platform.users.mfa_reset}). Changes of the factor and sign-ins on a new device ({@code SignInDevices}, a hashed client
 * device id) notify the owner ({@code SignInMethodChanged}, {@code NewDeviceSignIn}). Secrets, codes and challenge tokens are never
 * logged, audited or put in an event ({@code SecondFactorNoSecretLeakTest}).</li>
 * </ul>
 * Federated sign-in (Google, Apple) is deferred; {@code federated_identities} exists.
 */
@ApplicationModule(displayName = "Identity")
package com.nemaz.school.identity;

import org.springframework.modulith.ApplicationModule;
