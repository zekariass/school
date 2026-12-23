package com.nemaz.school.identity.application;

import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.AccessScope;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.common.security.RoleGrant;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** U-51: recovery codes, who must have a second factor, and the sealing of the secret. */
class SecondFactorUnitTest {

	private static final String KEY_A = Base64.getEncoder().encodeToString("a-32-byte-test-key-for-mfa-0001!".getBytes());

	private static final String KEY_B = Base64.getEncoder().encodeToString("another-32-byte-test-key-mfa-02!".getBytes());

	// ---- recovery codes

	@Test
	void recoveryCodesAreTenDistinctReadableCodes() {
		List<String> codes = RecoveryCodes.newSet();
		assertThat(codes).hasSize(RecoveryCodes.COUNT).doesNotHaveDuplicates();
		for (String code : codes) {
			assertThat(code).matches("^[" + RecoveryCodes.ALPHABET + "]{5}-[" + RecoveryCodes.ALPHABET + "]{5}$");
			assertThat(code).doesNotContain("0", "1", "o", "l", "i");
		}
		assertThat(RecoveryCodes.newSet()).doesNotContainAnyElementsOf(codes);
	}

	@Test
	void typedRecoveryCodesAreForgiving() {
		assertThat(RecoveryCodes.normalize("ABCDE-FGHJK")).contains("abcdefghjk");
		assertThat(RecoveryCodes.normalize(" abcde fghjk ")).contains("abcdefghjk");
		assertThat(RecoveryCodes.normalize("abcdefghjk")).contains("abcdefghjk");
		assertThat(RecoveryCodes.normalize("abcde-fghj")).isEmpty();
		assertThat(RecoveryCodes.normalize("abcde-fghj1")).isEmpty();
		assertThat(RecoveryCodes.normalize("123456")).isEmpty();
		assertThat(RecoveryCodes.normalize(null)).isEmpty();
		assertThat(RecoveryCodes.normalize("x".repeat(40))).isEmpty();
	}

	// ---- who must have one

	@Test
	void platformAndCountryRolesPlatformPermissionsSafeguardingReviewAndSchoolAdministrationArePrivileged() {
		UUID school = UUID.randomUUID();
		assertThat(MfaPolicy.privileged(List.of(grant(AccessScope.platform(), "platform.health.read")))).isTrue();
		assertThat(MfaPolicy.privileged(List.of(grant(AccessScope.platform())))).as("any role at platform scope").isTrue();
		assertThat(MfaPolicy.privileged(List.of(grant(AccessScope.country("ET"), "school.read")))).isTrue();
		assertThat(MfaPolicy.privileged(List.of(grant(AccessScope.organization(UUID.randomUUID()), Permissions.PLATFORM_SCHOOLS_MANAGE))))
			.as("organization administrators hold platform.* permissions").isTrue();
		for (String permission : List.of(Permissions.SCHOOL_SAFEGUARDING_READ, Permissions.SCHOOL_SAFEGUARDING_MANAGE,
				Permissions.SCHOOL_MESSAGING_REVIEW, Permissions.SCHOOL_SETTINGS_MANAGE)) {
			assertThat(MfaPolicy.privileged(List.of(grant(AccessScope.school(school), "school.read", permission)))).as(permission).isTrue();
		}
	}

	@Test
	void campusAdministratorsFinanceRolesStaffAndPeopleWithoutRolesAreNot() {
		UUID school = UUID.randomUUID();
		assertThat(MfaPolicy.privileged(List.of())).isFalse();
		assertThat(MfaPolicy.privileged(List.of(grant(AccessScope.campus(school, UUID.randomUUID()), "school.read", "class.manage",
				"school.fees.report")))).isFalse();
		assertThat(MfaPolicy.privileged(List.of(grant(AccessScope.school(school), "school.fees.read", "school.fees.manage",
				"school.fees.verify")))).isFalse();
		assertThat(MfaPolicy.privileged(List.of(grant(AccessScope.school(school), "school.read")))).isFalse();
	}

	// ---- the sealed secret

	@Test
	void aSealedSecretOpensOnlyForItsOwnAccountAndAfterARotation() {
		MfaSecretCipher one = cipher("k1", Map.of("k1", KEY_A));
		UUID user = UUID.randomUUID();
		byte[] secret = Totp.newSecret();
		String envelope = one.seal(secret, user);
		assertThat(envelope).startsWith("v1.k1.").doesNotContain(Totp.base32(secret));
		assertThat(one.open(envelope, user)).isEqualTo(secret);
		assertThat(one.seal(secret, user)).as("a fresh nonce each time").isNotEqualTo(envelope);
		assertThatThrownBy(() -> one.open(envelope, UUID.randomUUID())).as("bound to the account").isInstanceOf(IllegalStateException.class);
		String tampered = envelope.substring(0, envelope.length() - 2) + (envelope.endsWith("A") ? "BB" : "AA");
		assertThatThrownBy(() -> one.open(tampered, user)).isInstanceOf(IllegalStateException.class);
		// rotation: a new active key seals, the old one still opens
		MfaSecretCipher two = cipher("k2", Map.of("k1", KEY_A, "k2", KEY_B));
		assertThat(two.open(envelope, user)).isEqualTo(secret);
		assertThat(MfaSecretCipher.keyIdOf(two.seal(secret, user))).isEqualTo("k2");
	}

	@Test
	void withoutAnActiveKeyNothingIsSealedOrOpened() {
		MfaSecretCipher none = cipher(null, Map.of());
		assertThat(none.available()).isFalse();
		assertThatThrownBy(() -> none.seal(new byte[20], UUID.randomUUID())).isInstanceOfSatisfying(ApiException.class,
				(ex) -> assertThat(ex.code()).isEqualTo("mfa.encryption_unavailable"));
		String envelope = cipher("k1", Map.of("k1", KEY_A)).seal(new byte[20], UUID.randomUUID());
		assertThatThrownBy(() -> none.open(envelope, UUID.randomUUID())).isInstanceOf(ApiException.class);
		assertThatThrownBy(() -> cipher("k1", Map.of("k1", "c2hvcnQ="))).isInstanceOf(IllegalStateException.class);
		assertThat(none.toString()).doesNotContain(KEY_A);
		assertThat(new MfaProperties(true, "School", null, null, 5, null, new MfaProperties.Encryption("k1", Map.of("k1", KEY_A)))
			.toString()).doesNotContain(KEY_A);
	}

	private static MfaSecretCipher cipher(String active, Map<String, String> keys) {
		return new MfaSecretCipher(new MfaProperties(true, "School", null, null, 5, null, new MfaProperties.Encryption(active, keys)));
	}

	private static RoleGrant grant(AccessScope scope, String... permissions) {
		return new RoleGrant("TEST", scope, Set.of(permissions));
	}

}
