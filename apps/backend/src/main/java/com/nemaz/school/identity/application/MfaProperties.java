package com.nemaz.school.identity.application;

import java.time.Duration;
import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The second factor ({@code school.auth.mfa.*}, U-51).
 * <ul>
 * <li>{@code enforce} (default <b>true</b>): a privileged account ({@link MfaPolicy#privileged}) must have a second factor; until it
 * has one, its sessions may only enrol (every other request is 403 {@code mfa.enrolment_required}). The local and test profiles
 * switch it off (the demo seed signs administrators in with codes); production refuses to start with it off
 * ({@code DeploymentConfigValidator}), staging may turn it off for a trial.</li>
 * <li>{@code issuer}: the name an authenticator app shows next to the account.</li>
 * <li>{@code stepUpWindow}: how recent a proof of the second factor must be for a protected action (role grants, locks, consent
 * changes by staff, exports, support views).</li>
 * <li>{@code challengeTtl}, {@code challengeMaxAttempts}: the sign-in challenge between the first and the second factor.</li>
 * <li>{@code enrolmentTtl}: how long a secret that was shown waits for its first code.</li>
 * <li>{@code encryption}: the AES-256 keys that seal the TOTP secrets ({@link MfaSecretCipher}); {@code keys} maps a key id to base64
 * of 32 random bytes ({@code SCHOOL_AUTH_MFA_ENCRYPTION_KEYS_K1}), {@code activeKeyId} seals new secrets, every listed key still
 * opens. Required in deployed profiles; the development key lives in {@code application-local.yaml} only.</li>
 * </ul>
 * Never logged ({@link #toString()} is redacted).
 */
@ConfigurationProperties("school.auth.mfa")
public record MfaProperties(@DefaultValue("true") boolean enforce, @DefaultValue("School") String issuer,
		@DefaultValue("PT10M") Duration stepUpWindow, @DefaultValue("PT5M") Duration challengeTtl,
		@DefaultValue("5") int challengeMaxAttempts, @DefaultValue("PT15M") Duration enrolmentTtl,
		@DefaultValue Encryption encryption) {

	@Override
	public String toString() {
		return "MfaProperties[enforce=" + this.enforce + ", keys=redacted]";
	}

	public record Encryption(String activeKeyId, @DefaultValue Map<String, String> keys) {

		@Override
		public String toString() {
			return "Encryption[redacted]";
		}

	}

}
