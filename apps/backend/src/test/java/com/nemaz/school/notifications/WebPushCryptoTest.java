package com.nemaz.school.notifications;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import com.nemaz.school.notifications.infrastructure.Vapid;
import com.nemaz.school.notifications.infrastructure.WebPushCrypto;
import com.nemaz.school.notifications.infrastructure.WebPushCrypto.Derived;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Web Push cryptography pinned to the RFC 8291 appendix A test vector, and VAPID (RFC 8292) signatures. */
class WebPushCryptoTest {

	private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();

	private static final Base64.Decoder UNB64 = Base64.getUrlDecoder();

	// RFC 8291 appendix A
	private static final String AS_PRIVATE = "yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw";

	private static final String AS_PUBLIC = "BP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8";

	private static final String UA_PUBLIC = "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4";

	private static final String UA_PRIVATE = "q1dXpw3UpT5VOmu_cf_v6ih07Aems3njxI-JWgLcM94";

	private static final String AUTH_SECRET = "BTBZMqHH6r4Tts7J_aSIgg";

	private static final String SALT = "DGv6ra1nlYgDCS1FRnbzlw";

	private static final String PLAINTEXT = "When I grow up, I want to be a watermelon";

	/** Section 5 of the RFC: the complete message the example produces. */
	private static final String ENCRYPTED = "DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A_yl95bQpu6cVPTpK4Mqgkf1CXztLVBSt2Ks3oZwbuwXPXLWyouBWLVWGNWQexSgSxsj_Qulcy4a-fN";

	private static KeyPair pair(String publicKey, String privateKey) {
		return new KeyPair(WebPushCrypto.decodePublicKey(UNB64.decode(publicKey)),
				WebPushCrypto.decodePrivateKey(UNB64.decode(privateKey)));
	}

	@Test
	void derivesTheIntermediateValuesOfTheRfcExample() {
		Derived d = WebPushCrypto.derive(pair(AS_PUBLIC, AS_PRIVATE), UNB64.decode(UA_PUBLIC), UNB64.decode(AUTH_SECRET),
				UNB64.decode(SALT));

		assertThat(B64.encodeToString(d.ecdhSecret())).isEqualTo("kyrL1jIIOHEzg3sM2ZWRHDRB62YACZhhSlknJ672kSs");
		assertThat(B64.encodeToString(d.prkKey())).isEqualTo("Snr3JMxaHVDXHWJn5wdC52WjpCtd2EIEGBykDcZW32k");
		assertThat(B64.encodeToString(d.ikm())).isEqualTo("S4lYMb_L0FxCeq0WhDx813KgSYqU26kOyzWUdsXYyrg");
		assertThat(B64.encodeToString(d.prk())).isEqualTo("09_eUZGrsvxChDCGRCdkLiDXrReGOEVeSCdCcPBSJSc");
		assertThat(B64.encodeToString(d.cek())).isEqualTo("oIhVW04MRdy2XN9CiKLxTg");
		assertThat(B64.encodeToString(d.nonce())).isEqualTo("4h_95klXJ5E_qnoN");
	}

	@Test
	void producesTheExactMessageOfTheRfcExample() {
		byte[] message = WebPushCrypto.encrypt(PLAINTEXT.getBytes(StandardCharsets.UTF_8), UNB64.decode(UA_PUBLIC),
				UNB64.decode(AUTH_SECRET), pair(AS_PUBLIC, AS_PRIVATE), UNB64.decode(SALT));

		assertThat(B64.encodeToString(message)).isEqualTo(ENCRYPTED);
	}

	@Test
	void theBrowserCanDecryptWhatWeSend() throws Exception {
		KeyPair browser = WebPushCrypto.generateKeyPair();
		byte[] browserPublic = WebPushCrypto.encodePublicKey((ECPublicKey) browser.getPublic());
		byte[] auth = new byte[16];
		new java.security.SecureRandom().nextBytes(auth);
		byte[] text = "{\"title\":\"Nuovo\",\"body\":\"Hello\"}".getBytes(StandardCharsets.UTF_8);

		byte[] message = WebPushCrypto.encrypt(text, browserPublic, auth);

		assertThat(decrypt(message, browser, browserPublic, auth)).isEqualTo(text);
		// every message uses a fresh salt and sender key
		assertThat(WebPushCrypto.encrypt(text, browserPublic, auth)).isNotEqualTo(message);
	}

	@Test
	void theRfcMessageDecryptsWithTheBrowsersPrivateKey() throws Exception {
		byte[] plain = decrypt(UNB64.decode(ENCRYPTED), pair(UA_PUBLIC, UA_PRIVATE), UNB64.decode(UA_PUBLIC),
				UNB64.decode(AUTH_SECRET));
		assertThat(new String(plain, StandardCharsets.UTF_8)).isEqualTo(PLAINTEXT);
	}

	@Test
	void refusesPointsOffTheCurveAndOversizedPayloads() {
		byte[] bad = UNB64.decode(UA_PUBLIC);
		bad[40] ^= 0x01;
		assertThatThrownBy(() -> WebPushCrypto.decodePublicKey(bad)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> WebPushCrypto.decodePublicKey(new byte[65])).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> WebPushCrypto.decodePublicKey(new byte[10])).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> WebPushCrypto.encrypt(new byte[WebPushCrypto.MAX_PLAINTEXT + 1], UNB64.decode(UA_PUBLIC),
				UNB64.decode(AUTH_SECRET))).isInstanceOf(IllegalArgumentException.class);
		assertThat(WebPushCrypto.encrypt(new byte[WebPushCrypto.MAX_PLAINTEXT], UNB64.decode(UA_PUBLIC),
				UNB64.decode(AUTH_SECRET))).hasSize(16 + 4 + 1 + 65 + 4096);
	}

	@Test
	void vapidSignsAnEs256TokenForThePushServiceOrigin() throws Exception {
		KeyPair keys = WebPushCrypto.generateKeyPair();
		String publicKey = B64.encodeToString(WebPushCrypto.encodePublicKey((ECPublicKey) keys.getPublic()));
		byte[] scalar = ((ECPrivateKey) keys.getPrivate()).getS().toByteArray();
		byte[] fixed = new byte[32];
		System.arraycopy(scalar, Math.max(0, scalar.length - 32), fixed, 32 - Math.min(32, scalar.length), Math.min(32, scalar.length));
		Vapid vapid = new Vapid(publicKey, B64.encodeToString(fixed), "mailto:ops@school.example");

		String header = vapid.authorization("https://push.example", Instant.parse("2026-12-23T10:00:00Z"));

		assertThat(header).startsWith("vapid t=").endsWith(", k=" + publicKey);
		String jwt = header.substring("vapid t=".length(), header.indexOf(", k="));
		String[] parts = jwt.split("\\.");
		assertThat(new String(UNB64.decode(parts[0]), StandardCharsets.UTF_8)).isEqualTo("{\"typ\":\"JWT\",\"alg\":\"ES256\"}");
		String claims = new String(UNB64.decode(parts[1]), StandardCharsets.UTF_8);
		assertThat(claims).contains("\"aud\":\"https://push.example\"").contains("\"sub\":\"mailto:ops@school.example\"")
			.contains("\"exp\":" + Instant.parse("2026-12-23T22:00:00Z").getEpochSecond());
		java.security.Signature verifier = java.security.Signature.getInstance("SHA256withECDSAinP1363Format");
		verifier.initVerify(keys.getPublic());
		verifier.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
		assertThat(UNB64.decode(parts[2])).hasSize(64);
		assertThat(verifier.verify(UNB64.decode(parts[2]))).isTrue();
		assertThat(vapid.toString()).doesNotContain(publicKey);
	}

	@Test
	void vapidRefusesAMismatchedPairAndABadSubject() {
		KeyPair a = WebPushCrypto.generateKeyPair();
		KeyPair b = WebPushCrypto.generateKeyPair();
		String publicOfA = B64.encodeToString(WebPushCrypto.encodePublicKey((ECPublicKey) a.getPublic()));
		byte[] scalarOfB = ((ECPrivateKey) b.getPrivate()).getS().toByteArray();
		byte[] fixed = Arrays.copyOfRange(scalarOfB.length >= 32 ? scalarOfB : new byte[32], Math.max(0, scalarOfB.length - 32),
				Math.max(0, scalarOfB.length - 32) + 32);
		assertThatThrownBy(() -> new Vapid(publicOfA, B64.encodeToString(fixed), "mailto:a@b.example"))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new Vapid(publicOfA, B64.encodeToString(fixed), "ops@school.example"))
			.isInstanceOf(IllegalArgumentException.class);
	}

	/** What a browser does with the message (RFC 8291 section 4): the receiving half of the scheme. */
	static byte[] decrypt(byte[] message, KeyPair browser, byte[] browserPublic, byte[] auth) throws Exception {
		ByteBuffer in = ByteBuffer.wrap(message);
		byte[] salt = new byte[16];
		in.get(salt);
		int recordSize = in.getInt();
		assertThat(recordSize).isEqualTo(4096);
		byte[] senderPublic = new byte[in.get() & 0xff];
		in.get(senderPublic);
		byte[] cipherText = new byte[in.remaining()];
		in.get(cipherText);
		// the browser plays the "application server" role of the derivation with the roles of the keys swapped
		Derived d = WebPushCrypto.derive((ECPrivateKey) browser.getPrivate(), senderPublic, senderPublic, browserPublic, auth,
				salt);
		Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
		cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(d.cek(), "AES"), new GCMParameterSpec(128, d.nonce()));
		byte[] padded = cipher.doFinal(cipherText);
		int end = padded.length;
		while (padded[end - 1] == 0) {
			end--;
		}
		assertThat(padded[end - 1]).isEqualTo((byte) 0x02);
		return Arrays.copyOf(padded, end - 1);
	}

}
