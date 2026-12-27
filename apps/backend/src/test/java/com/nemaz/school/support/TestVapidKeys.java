package com.nemaz.school.support;

import java.security.KeyPair;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.util.Arrays;
import java.util.Base64;

import com.nemaz.school.notifications.infrastructure.WebPushCrypto;

/** A VAPID key pair made once per test run, so that no private key lives in the test sources. */
public final class TestVapidKeys {

	private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();

	private static final KeyPair PAIR = WebPushCrypto.generateKeyPair();

	public static final String PUBLIC = B64
		.encodeToString(WebPushCrypto.encodePublicKey((ECPublicKey) PAIR.getPublic()));

	public static final String PRIVATE = B64.encodeToString(scalar());

	private TestVapidKeys() {
	}

	/** The private scalar as exactly 32 bytes (BigInteger may add a sign byte or drop leading zeroes). */
	private static byte[] scalar() {
		byte[] s = ((ECPrivateKey) PAIR.getPrivate()).getS().toByteArray();
		if (s.length >= 32) {
			return Arrays.copyOfRange(s, s.length - 32, s.length);
		}
		byte[] out = new byte[32];
		System.arraycopy(s, 0, out, 32 - s.length, s.length);
		return out;
	}

}
