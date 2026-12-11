package com.nemaz.school.tutoring.application;

import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The sealing of a home tutorial address (M48): AES-GCM, a fresh nonce each time, the key id in the envelope, rotation, tamper evidence and failing closed. */
class HomeAddressCipherTest {

	private static final String K1 = Base64.getEncoder().encodeToString("0123456789abcdefghijklmnopqrstuv".getBytes());

	private static final String K2 = Base64.getEncoder().encodeToString("ZYXWVUTSRQPONMLKJIHGFEDCBA987654".getBytes());

	private static HomeAddressCipher cipher(String active, String... idsAndKeys) {
		Map<String, String> keys = new LinkedHashMap<>();
		for (int i = 0; i < idsAndKeys.length; i += 2) {
			keys.put(idsAndKeys[i], idsAndKeys[i + 1]);
		}
		return new HomeAddressCipher(new HomeAddressProperties(active, keys));
	}

	@Test
	void theEnvelopeHidesTheAddressAndEveryAddressGetsAFreshNonce() {
		HomeAddressCipher cipher = cipher("k1", "k1", K1);
		String context = HomeAddressCipher.contextOf(UUID.randomUUID());
		String a = cipher.encrypt("Bole, house 12, blue gate", context);
		String b = cipher.encrypt("Bole, house 12, blue gate", context);
		assertThat(a).startsWith("v1.k1.").doesNotContain("Bole").doesNotContain("blue");
		assertThat(a).isNotEqualTo(b);
		assertThat(a.split("\\.")[2]).isNotEqualTo(b.split("\\.")[2]);
		assertThat(Base64.getUrlDecoder().decode(a.split("\\.")[2])).hasSize(12);
		assertThat(cipher.decrypt(a, context)).isEqualTo("Bole, house 12, blue gate");
		assertThat(HomeAddressCipher.keyIdOf(a)).isEqualTo("k1");
		assertThat(cipher.decrypt(null, context)).isNull();
	}

	@Test
	void anEnvelopeIsBoundToItsRequestAndNothingCanBeAlteredOrMoved() {
		HomeAddressCipher cipher = cipher("k1", "k1", K1);
		String context = HomeAddressCipher.contextOf(UUID.randomUUID());
		String envelope = cipher.encrypt("a secret place", context);
		// moved to another request
		assertThatThrownBy(() -> cipher.decrypt(envelope, HomeAddressCipher.contextOf(UUID.randomUUID()))).isInstanceOf(IllegalStateException.class)
			.hasMessageNotContaining("secret");
		// a changed byte
		String[] parts = envelope.split("\\.");
		byte[] body = Base64.getUrlDecoder().decode(parts[3]);
		body[0] ^= 1;
		String tampered = parts[0] + "." + parts[1] + "." + parts[2] + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(body);
		assertThatThrownBy(() -> cipher.decrypt(tampered, context)).isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> cipher.decrypt("not an envelope", context)).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void rotationOpensOldAddressesAndSealsNewOnesWithTheActiveKeyAndARetiredKeyCannotBeOpenedWithoutIt() {
		HomeAddressCipher first = cipher("k1", "k1", K1);
		String context = HomeAddressCipher.contextOf(UUID.randomUUID());
		String old = first.encrypt("under the first key", context);
		HomeAddressCipher rotated = cipher("k2", "k1", K1, "k2", K2);
		assertThat(rotated.decrypt(old, context)).isEqualTo("under the first key");
		String fresh = rotated.encrypt("under the second key", context);
		assertThat(HomeAddressCipher.keyIdOf(fresh)).isEqualTo("k2");
		assertThat(rotated.decrypt(fresh, context)).isEqualTo("under the second key");
		HomeAddressCipher onlyNew = cipher("k2", "k2", K2);
		assertThatThrownBy(() -> onlyNew.decrypt(old, context)).isInstanceOf(ApiException.class);
	}

	@Test
	void withoutAnActiveKeyNothingIsSealedAndNothingIsStoredInTheClear() {
		for (HomeAddressCipher none : new HomeAddressCipher[] { cipher(null), cipher("k1"), cipher("k9", "k1", K1), cipher("", "k1", K1) }) {
			assertThat(none.available()).isFalse();
			assertThatThrownBy(() -> none.encrypt("anything", "ctx")).isInstanceOf(ApiException.class).extracting((e) -> ((ApiException) e).code())
				.isEqualTo("tutoring.encryption_unavailable");
		}
		// an unset slot (passed through as blank) is ignored, a malformed key is a startup error that never echoes the value
		assertThat(cipher("k1", "k1", K1, "k2", "").available()).isTrue();
		assertThatThrownBy(() -> cipher("k1", "k1", "not-base64!!")).isInstanceOf(IllegalStateException.class).hasMessageNotContaining("not-base64");
		assertThatThrownBy(() -> cipher("k1", "k1", Base64.getEncoder().encodeToString(new byte[16]))).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void theKeysAreNeverPrinted() {
		assertThat(new HomeAddressProperties("k1", Map.of("k1", K1)).toString()).doesNotContain(K1);
	}

}
