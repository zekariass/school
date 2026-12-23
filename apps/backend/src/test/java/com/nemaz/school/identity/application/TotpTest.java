package com.nemaz.school.identity.application;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** U-51: RFC 6238 codes, the window of one step either side, replay refusal and the base32 and otpauth forms. */
class TotpTest {

	/** The SHA-1 secret of RFC 6238, Appendix B. */
	private static final byte[] RFC_SECRET = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);

	@Test
	void codesAreTheLastSixDigitsOfTheRfc6238TestVectors() {
		// RFC 6238 Appendix B (SHA-1, 8 digits): 94287082, 07081804, 14050471, 89005924, 69279037, 65353130
		assertThat(code(59)).isEqualTo("287082");
		assertThat(code(1111111109)).isEqualTo("081804");
		assertThat(code(1111111111)).isEqualTo("050471");
		assertThat(code(1234567890)).isEqualTo("005924");
		assertThat(code(2000000000)).isEqualTo("279037");
		assertThat(code(20000000000L)).isEqualTo("353130");
	}

	@Test
	void aCodeIsAcceptedForTheCurrentStepAndOneEitherSideOnly() {
		Instant now = Instant.ofEpochSecond(1_700_000_010L);
		long step = Totp.stepAt(now);
		for (long offset = -1; offset <= 1; offset++) {
			assertThat(Totp.match(RFC_SECRET, Totp.codeAt(RFC_SECRET, step + offset), now, null)).isEqualTo(step + offset);
		}
		assertThat(Totp.match(RFC_SECRET, Totp.codeAt(RFC_SECRET, step - 2), now, null)).isEqualTo(-1);
		assertThat(Totp.match(RFC_SECRET, Totp.codeAt(RFC_SECRET, step + 2), now, null)).isEqualTo(-1);
	}

	@Test
	void aStepIsNeverAcceptedTwiceNorAnOlderOne() {
		Instant now = Instant.ofEpochSecond(1_700_000_010L);
		long step = Totp.stepAt(now);
		String current = Totp.codeAt(RFC_SECRET, step);
		assertThat(Totp.match(RFC_SECRET, current, now, step)).isEqualTo(-1);
		assertThat(Totp.match(RFC_SECRET, Totp.codeAt(RFC_SECRET, step - 1), now, step)).isEqualTo(-1);
		assertThat(Totp.match(RFC_SECRET, Totp.codeAt(RFC_SECRET, step + 1), now, step)).isEqualTo(step + 1);
		assertThat(Totp.match(RFC_SECRET, current, now, step - 1)).isEqualTo(step);
	}

	@Test
	void onlySixDigitsLookLikeACode() {
		Instant now = Instant.ofEpochSecond(59);
		assertThat(Totp.match(RFC_SECRET, "28708", now, null)).isEqualTo(-1);
		assertThat(Totp.match(RFC_SECRET, "2870820", now, null)).isEqualTo(-1);
		assertThat(Totp.match(RFC_SECRET, "28708a", now, null)).isEqualTo(-1);
		assertThat(Totp.match(RFC_SECRET, null, now, null)).isEqualTo(-1);
		assertThat(Totp.looksLikeCode("012345")).isTrue();
		assertThat(Totp.looksLikeCode("abcde-fghjk")).isFalse();
	}

	@Test
	void base32RoundTripsAndMatchesRfc4648() {
		assertThat(Totp.base32("foobar".getBytes(StandardCharsets.US_ASCII))).isEqualTo("MZXW6YTBOI");
		assertThat(Totp.base32(RFC_SECRET)).isEqualTo("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ");
		assertThat(Totp.fromBase32("gezd gnbv gy3t qojq gezd gnbv gy3t qojq")).isEqualTo(RFC_SECRET);
		byte[] secret = Totp.newSecret();
		assertThat(secret).hasSize(20);
		assertThat(Totp.fromBase32(Totp.base32(secret))).isEqualTo(secret);
		assertThatThrownBy(() -> Totp.fromBase32("not base32!")).isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void newSecretsAreRandom() {
		Set<String> seen = new HashSet<>();
		for (int i = 0; i < 50; i++) {
			assertThat(seen.add(Totp.base32(Totp.newSecret()))).isTrue();
		}
	}

	@Test
	void theUriIsWhatAuthenticatorAppsRead() {
		assertThat(Totp.uri("School", "Abebe Kebede", "GEZDGNBVGY3TQOJQ")).isEqualTo(
				"otpauth://totp/School:Abebe%20Kebede?secret=GEZDGNBVGY3TQOJQ&issuer=School&algorithm=SHA1&digits=6&period=30");
		assertThat(Totp.uri("My School & Co", "a/b", "AB")).startsWith("otpauth://totp/My%20School%20%26%20Co:a%2Fb?secret=AB&issuer=My%20School%20%26%20Co");
	}

	private static String code(long epochSeconds) {
		return Totp.codeAt(RFC_SECRET, Totp.stepAt(Instant.ofEpochSecond(epochSeconds)));
	}

}
