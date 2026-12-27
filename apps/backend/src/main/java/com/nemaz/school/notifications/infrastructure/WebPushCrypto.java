package com.nemaz.school.notifications.infrastructure;

import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPrivateKeySpec;
import java.security.spec.ECPublicKeySpec;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * The cryptography of Web Push, with the JDK's own providers: the {@code aes128gcm} message encryption of RFC 8291 (one
 * record, ECDH on P-256, HKDF-SHA-256, AES-128-GCM) and the P-256 key encodings both it and VAPID (RFC 8292) use. Pure
 * functions; the tests pin them to the RFC 8291 appendix A test vector.
 */
public final class WebPushCrypto {

	/** The record size announced in the header (RFC 8188); one record holds the whole message. */
	static final int RECORD_SIZE = 4096;

	/** The largest plaintext of a single record: the size, less the delimiter byte and the 16 byte tag. */
	public static final int MAX_PLAINTEXT = RECORD_SIZE - 17;

	private static final SecureRandom RANDOM = new SecureRandom();

	private static final ECParameterSpec P256 = p256();

	private WebPushCrypto() {
	}

	/** The values RFC 8291 section 3.4 derives, kept apart for the test vector. */
	public record Derived(byte[] ecdhSecret, byte[] prkKey, byte[] ikm, byte[] prk, byte[] cek, byte[] nonce) {
	}

	/** Encrypts {@code plaintext} for a browser subscription with fresh randomness. */
	public static byte[] encrypt(byte[] plaintext, byte[] uaPublic, byte[] authSecret) {
		return encrypt(plaintext, uaPublic, authSecret, generateKeyPair(), randomBytes(16));
	}

	/** As {@link #encrypt(byte[], byte[], byte[])} with the sender's key pair and the salt given (tests). */
	public static byte[] encrypt(byte[] plaintext, byte[] uaPublic, byte[] authSecret, KeyPair as, byte[] salt) {
		if (plaintext.length > MAX_PLAINTEXT) {
			throw new IllegalArgumentException("web push payload too large");
		}
		byte[] asPublic = encodePublicKey((ECPublicKey) as.getPublic());
		Derived keys = derive(as, uaPublic, authSecret, salt);
		byte[] padded = Arrays.copyOf(plaintext, plaintext.length + 1);
		padded[plaintext.length] = 0x02; // the last record's delimiter (RFC 8188)
		byte[] cipherText;
		try {
			Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
			cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(keys.cek(), "AES"), new GCMParameterSpec(128, keys.nonce()));
			cipherText = cipher.doFinal(padded);
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("web push encryption failed", ex);
		}
		ByteBuffer out = ByteBuffer.allocate(16 + 4 + 1 + asPublic.length + cipherText.length);
		out.put(salt).putInt(RECORD_SIZE).put((byte) asPublic.length).put(asPublic).put(cipherText);
		return out.array();
	}

	/** RFC 8291 section 3.4: the key and nonce of the message, as the sender computes them. */
	public static Derived derive(KeyPair as, byte[] uaPublic, byte[] authSecret, byte[] salt) {
		return derive((ECPrivateKey) as.getPrivate(), uaPublic, encodePublicKey((ECPublicKey) as.getPublic()), uaPublic,
				authSecret, salt);
	}

	/**
	 * The same derivation from either side: {@code own} is the private key of one party, {@code peerPublic} the public key
	 * of the other, while {@code uaPublic} and {@code asPublic} are always the browser's and the sender's public keys.
	 */
	public static Derived derive(ECPrivateKey own, byte[] peerPublic, byte[] asPublic, byte[] uaPublic, byte[] authSecret,
			byte[] salt) {
		byte[] ecdh = agree(own, decodePublicKey(peerPublic));
		byte[] prkKey = hmac(authSecret, ecdh);
		byte[] keyInfo = concat("WebPush: info\0".getBytes(StandardCharsets.US_ASCII), uaPublic, asPublic);
		byte[] ikm = expand(prkKey, keyInfo, 32);
		byte[] prk = hmac(salt, ikm);
		byte[] cek = expand(prk, "Content-Encoding: aes128gcm\0".getBytes(StandardCharsets.US_ASCII), 16);
		byte[] nonce = expand(prk, "Content-Encoding: nonce\0".getBytes(StandardCharsets.US_ASCII), 12);
		return new Derived(ecdh, prkKey, ikm, prk, cek, nonce);
	}

	public static KeyPair generateKeyPair() {
		try {
			KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
			generator.initialize(new ECGenParameterSpec("secp256r1"), RANDOM);
			return generator.generateKeyPair();
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("no P-256 support", ex);
		}
	}

	/** The 65 byte uncompressed point, {@code 0x04 || X || Y}. */
	public static byte[] encodePublicKey(ECPublicKey key) {
		byte[] out = new byte[65];
		out[0] = 0x04;
		System.arraycopy(fixed(key.getW().getAffineX(), 32), 0, out, 1, 32);
		System.arraycopy(fixed(key.getW().getAffineY(), 32), 0, out, 33, 32);
		return out;
	}

	/** Decodes an uncompressed point and checks that it lies on the curve (an invalid point is refused). */
	public static ECPublicKey decodePublicKey(byte[] encoded) {
		if (encoded == null || encoded.length != 65 || encoded[0] != 0x04) {
			throw new IllegalArgumentException("not an uncompressed P-256 point");
		}
		BigInteger x = new BigInteger(1, Arrays.copyOfRange(encoded, 1, 33));
		BigInteger y = new BigInteger(1, Arrays.copyOfRange(encoded, 33, 65));
		BigInteger p = ((java.security.spec.ECFieldFp) P256.getCurve().getField()).getP();
		if (x.compareTo(p) >= 0 || y.compareTo(p) >= 0) {
			throw new IllegalArgumentException("point outside the field");
		}
		BigInteger left = y.multiply(y).mod(p);
		BigInteger right = x.pow(3).add(P256.getCurve().getA().multiply(x)).add(P256.getCurve().getB()).mod(p);
		if (!left.equals(right)) {
			throw new IllegalArgumentException("point not on the curve");
		}
		try {
			return (ECPublicKey) KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(new ECPoint(x, y), P256));
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalArgumentException("not a P-256 public key", ex);
		}
	}

	/** The private key of a 32 byte scalar. */
	public static ECPrivateKey decodePrivateKey(byte[] scalar) {
		if (scalar == null || scalar.length != 32) {
			throw new IllegalArgumentException("not a P-256 private scalar");
		}
		try {
			return (ECPrivateKey) KeyFactory.getInstance("EC")
				.generatePrivate(new ECPrivateKeySpec(new BigInteger(1, scalar), P256));
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalArgumentException("not a P-256 private key", ex);
		}
	}

	static byte[] hmac(byte[] key, byte[] data) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec((key.length == 0) ? new byte[32] : key, "HmacSHA256"));
			return mac.doFinal(data);
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("HMAC-SHA-256 unavailable", ex);
		}
	}

	/** HKDF-Expand (RFC 5869) for at most one block of output. */
	static byte[] expand(byte[] prk, byte[] info, int length) {
		byte[] block = hmac(prk, concat(info, new byte[] { 0x01 }));
		return Arrays.copyOf(block, length);
	}

	private static byte[] agree(ECPrivateKey own, ECPublicKey peer) {
		try {
			KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
			agreement.init(own);
			agreement.doPhase(peer, true);
			return agreement.generateSecret();
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalArgumentException("key agreement failed", ex);
		}
	}

	private static byte[] fixed(BigInteger value, int length) {
		byte[] raw = value.toByteArray();
		byte[] out = new byte[length];
		int copy = Math.min(raw.length, length);
		System.arraycopy(raw, raw.length - copy, out, length - copy, copy);
		return out;
	}

	static byte[] concat(byte[]... parts) {
		int length = 0;
		for (byte[] part : parts) {
			length += part.length;
		}
		byte[] out = new byte[length];
		int at = 0;
		for (byte[] part : parts) {
			System.arraycopy(part, 0, out, at, part.length);
			at += part.length;
		}
		return out;
	}

	private static byte[] randomBytes(int n) {
		byte[] bytes = new byte[n];
		RANDOM.nextBytes(bytes);
		return bytes;
	}

	private static ECParameterSpec p256() {
		try {
			AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
			parameters.init(new ECGenParameterSpec("secp256r1"));
			return parameters.getParameterSpec(ECParameterSpec.class);
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("no P-256 support", ex);
		}
	}

}
