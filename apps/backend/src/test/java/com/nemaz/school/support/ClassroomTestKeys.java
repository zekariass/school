package com.nemaz.school.support;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.util.Base64;

/**
 * The RSA key pair of the video provider's webhook signatures in the tests: generated once per test run (never a committed key).
 * The integration context pins its public key ({@link ClassroomTestConfiguration}); tests sign bodies with {@link #sign}.
 */
public final class ClassroomTestKeys {

	private static final KeyPair PAIR = generate();

	private ClassroomTestKeys() {
	}

	public static KeyPair generate() {
		try {
			KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
			generator.initialize(2048);
			return generator.generateKeyPair();
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException(ex);
		}
	}

	public static PublicKey publicKey() {
		return PAIR.getPublic();
	}

	public static String publicPem() {
		return pem(PAIR.getPublic());
	}

	public static String pem(PublicKey key) {
		return "-----BEGIN PUBLIC KEY-----\n" + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(key.getEncoded())
				+ "\n-----END PUBLIC KEY-----\n";
	}

	/** Base64 RSASSA-PKCS1-v1_5 SHA-256 over {@code body}, as the provider's {@code rtk-signature}. */
	public static String sign(byte[] body) {
		return sign(PAIR.getPrivate(), body);
	}

	public static String sign(PrivateKey key, byte[] body) {
		try {
			Signature signature = Signature.getInstance("SHA256withRSA");
			signature.initSign(key);
			signature.update(body);
			return Base64.getEncoder().encodeToString(signature.sign());
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException(ex);
		}
	}

}
