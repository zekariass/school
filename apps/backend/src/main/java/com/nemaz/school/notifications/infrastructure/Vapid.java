package com.nemaz.school.notifications.infrastructure;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Signature;
import java.security.interfaces.ECPrivateKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;

/**
 * VAPID (RFC 8292): the application server identifies itself to the push service with an ES256 JWT over the push
 * service's origin, sent as {@code Authorization: vapid t=<jwt>, k=<public key>}. The private key never leaves this
 * object and is not printed.
 */
public final class Vapid {

	private static final Duration LIFETIME = Duration.ofHours(12);

	private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();

	private final ECPrivateKey privateKey;

	private final String publicKey;

	private final String subject;

	/** @throws IllegalArgumentException when the keys are not a P-256 pair in base64url or the subject is not a contact URL */
	public Vapid(String publicKey, String privateKey, String subject) {
		this.privateKey = WebPushCrypto.decodePrivateKey(Base64.getUrlDecoder().decode(privateKey.strip()));
		byte[] publicBytes = Base64.getUrlDecoder().decode(publicKey.strip());
		WebPushCrypto.decodePublicKey(publicBytes);
		this.publicKey = B64.encodeToString(publicBytes);
		if (subject == null || !(subject.startsWith("mailto:") || subject.startsWith("https://"))) {
			throw new IllegalArgumentException("the VAPID subject must be a mailto: or https: URL");
		}
		this.subject = subject;
		if (!matches(this.privateKey, publicBytes)) {
			throw new IllegalArgumentException("the VAPID public key does not belong to the private key");
		}
	}

	public String publicKey() {
		return this.publicKey;
	}

	/** The value of the {@code Authorization} header for a push service at {@code audience} (scheme and host). */
	public String authorization(String audience, Instant now) {
		String header = B64.encodeToString("{\"typ\":\"JWT\",\"alg\":\"ES256\"}".getBytes(StandardCharsets.UTF_8));
		String claims = B64.encodeToString(("{\"aud\":\"" + audience + "\",\"exp\":" + now.plus(LIFETIME).getEpochSecond()
				+ ",\"sub\":\"" + this.subject.replace("\\", "\\\\").replace("\"", "\\\"") + "\"}")
			.getBytes(StandardCharsets.UTF_8));
		String signingInput = header + "." + claims;
		try {
			Signature signature = Signature.getInstance("SHA256withECDSAinP1363Format");
			signature.initSign(this.privateKey);
			signature.update(signingInput.getBytes(StandardCharsets.US_ASCII));
			return "vapid t=" + signingInput + "." + B64.encodeToString(signature.sign()) + ", k=" + this.publicKey;
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("VAPID signing failed", ex);
		}
	}

	/** Whether {@code publicKey} is the public half of {@code privateKey}: a signature made with one verifies with the other. */
	static boolean matches(ECPrivateKey privateKey, byte[] publicKey) {
		try {
			byte[] probe = "vapid-key-check".getBytes(StandardCharsets.US_ASCII);
			Signature signer = Signature.getInstance("SHA256withECDSAinP1363Format");
			signer.initSign(privateKey);
			signer.update(probe);
			byte[] signed = signer.sign();
			Signature verifier = Signature.getInstance("SHA256withECDSAinP1363Format");
			verifier.initVerify(WebPushCrypto.decodePublicKey(publicKey));
			verifier.update(probe);
			return verifier.verify(signed);
		}
		catch (GeneralSecurityException ex) {
			return false;
		}
	}

	@Override
	public String toString() {
		return "Vapid[keys redacted]";
	}

}
