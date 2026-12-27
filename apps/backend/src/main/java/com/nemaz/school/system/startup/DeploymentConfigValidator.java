package com.nemaz.school.system.startup;

import java.net.URI;
import java.net.URISyntaxException;
import java.text.ParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;

import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

/**
 * Pre-flight check of the configuration of a deployed environment. It reads the fully resolved
 * {@link Environment} before any bean exists and returns <em>every</em> problem at once, so one
 * failed start tells the operator everything to fix. Values of secrets are never part of a message:
 * only the setting (and its environment variable) and what is wrong with it.
 *
 * <ul>
 * <li>{@code local} and {@code test} profiles: no checks (development secrets are expected there).</li>
 * <li>{@code staging} and {@code prod}: the full rule set (database, Redis, CORS, keys, pepper,
 * providers, storage, no development credentials). {@code prod} is stricter where noted.</li>
 * <li>Any other profile (for example none, as in a bare {@code docker run}): only the
 * connection settings that would otherwise silently fall back to localhost (database, Redis), and that the simulated payment
 * provider is off.</li>
 * </ul>
 */
public final class DeploymentConfigValidator {

	/** What kind of environment the active profiles describe. */
	public enum Mode {

		/** {@code local} or {@code test}: nothing is checked. */
		DEVELOPMENT,
		/** No deployed profile: only the localhost-fallback settings are checked. */
		OTHER,
		/** {@code staging}. */
		STAGING,
		/** {@code prod}. */
		PRODUCTION

	}

	static final int MIN_PEPPER_LENGTH = 32;

	static final int MIN_DB_PASSWORD_LENGTH = 12;

	static final int MIN_FORWARDED_IP_SECRET_LENGTH = 32;

	/** t3 payments (M22b): the shortest webhook key of a payment provider adapter. */
	static final int MIN_WEBHOOK_SECRET_LENGTH = 32;

	/** Documented sample and development values that must never run in a deployed environment. */
	private static final Set<String> KNOWN_PEPPERS = Set.of("local-development-pepper-not-a-secret-0123456789",
			"test-pepper-not-a-secret-0123456789abcdef", "change-me-to-a-long-random-secret-0123456789");

	private static final List<String> PLACEHOLDER_MARKERS = List.of("change-me", "changeme", "not-a-secret",
			"replace-me", "replaceme", "placeholder", "your-secret", "example", "xxxxxxxx", "local-development",
			"0123456789abcdef");

	/** The development and test encryption keys of safeguarding incidents (they are in the repository): never deployed. */
	private static final Set<String> KNOWN_SAFEGUARDING_KEYS = Set.of("ZpMvTuBbu45fW1DPsfAjLbkM70qGZACjbSFvt31V1WE=",
			"3XW2ygDFVBin17tAEfBguxoWYqoElaHNMzBdJ/X10Lc=");

	// t1 report cards (M41)
	/** The development and test keys of document verification (they are in the repository): never deployed. */
	private static final Set<String> KNOWN_DOCUMENT_KEYS = Set.of("x1l1x5VjNm5oXdT6PVQFGnla71+NwAxCmhWTj99XH+A=",
			"RW7BKlaJTn9pwXpGtPjKlxFpM9j80jHrNfJRvPtUyFw=", "Y2RCKlWItVa8zFy8QRdfHOc6mCiKu6YU8UEe1uJXjXU=");

	/** The development and test keys of the attendance QR check-in (they are in the repository): never deployed. */
	private static final Set<String> KNOWN_ATTENDANCE_KEYS = Set.of("Hf9wPtZqZ8P5OV7B9Mok7tIpN72WnK1OVDcjtLwgMRA=",
			"6hFNRriTkGy3V2iYiHYqwAjOttPd7WiG+Iymfduxxlg=", "7e+HlmBvZ51mlWtawaTop83ghsWRxYWjkpvTtcRRrFQ=",
			"sF1u6bCobKoRwn+Cf5LRZeF8EBa49p72ig4TlQ1M81k=", "FeQupzK7Ifab2dnmv6jYZGFQ+zM9miuCaTETqNihN0I=");

	private static final Pattern SAFEGUARDING_KEY_ID = Pattern.compile("^[A-Za-z0-9_-]{1,32}$");

	private static final Set<String> WEAK_DB_PASSWORDS = Set.of("school", "postgres", "password", "changeme",
			"admin", "root", "secret", "123456", "12345678", "qwerty");

	private static final Set<String> LOOPBACK_HOSTS = Set.of("localhost", "127.0.0.1", "[::1]", "::1", "0.0.0.0",
			"host.docker.internal");

	private static final Pattern JDBC_HOSTS = Pattern.compile("^jdbc:postgresql://([^/?]+)");

	private final Environment env;

	private final Mode mode;

	private final List<String> problems = new ArrayList<>();

	private DeploymentConfigValidator(Environment env, Mode mode) {
		this.env = env;
		this.mode = mode;
	}

	/** Decides the mode from the active profiles. */
	public static Mode modeOf(Environment env) {
		if (env.acceptsProfiles(Profiles.of("staging", "prod"))) {
			return env.acceptsProfiles(Profiles.of("prod")) ? Mode.PRODUCTION : Mode.STAGING;
		}
		if (env.acceptsProfiles(Profiles.of("local", "test"))) {
			return Mode.DEVELOPMENT;
		}
		return Mode.OTHER;
	}

	/** All problems of {@code env} for the mode its profiles imply; empty when it is acceptable. */
	public static List<String> validate(Environment env) {
		return validate(env, modeOf(env));
	}

	static List<String> validate(Environment env, Mode mode) {
		DeploymentConfigValidator validator = new DeploymentConfigValidator(env, mode);
		validator.run();
		return List.copyOf(validator.problems);
	}

	private void run() {
		switch (this.mode) {
			case DEVELOPMENT -> {
			}
			case OTHER -> {
				database();
				redis();
				// t3 payments (M22a)
				payments();
				// M45 online classroom
				classroom();
			}
			case STAGING, PRODUCTION -> {
				profiles();
				database();
				redis();
				cors();
				jwt();
				pepper();
				webForwardedIpSecret();
				safeguardingKeys();
				// u51 second factor
				secondFactor();
				attendanceSecrets();
				// t1 report cards (M41)
				documentSecrets();
				// t4 tutors (M27a)
				tutorBanMarkerKeys();
				// M48 home tutorials
				tutoringEncryptionKeys();
				// d46 school payouts
				settlementEncryptionKeys();
				providers();
				webPush();
				// e-mail through ZeptoMail (docs/as-built/email-zeptomail.md)
				mail();
				invitations();
				storage();
				malwareScanner();
				bootstrapAdmin();
				exposure();
				// t3 payments (M22a)
				payments();
				// t3 payments (M22b)
				paymentProviders();
				// M45 online classroom
				classroom();
				classroomRealtimeKit();
				// translation (docs/as-built/translation.md)
				translation();
			}
		}
	}

	private boolean production() {
		return this.mode == Mode.PRODUCTION;
	}

	// ------------------------------------------------------------------ rules

	private void profiles() {
		if (this.env.acceptsProfiles(Profiles.of("local", "test"))) {
			problem("spring.profiles.active", "must not include 'local' or 'test' together with 'staging' or "
					+ "'prod' (they carry development credentials)");
		}
	}

	private void database() {
		String url = text("spring.datasource.url");
		String user = text("spring.datasource.username");
		String password = text("spring.datasource.password");
		if (url == null) {
			problem("DB_URL", "is not set (JDBC URL, e.g. jdbc:postgresql://<host>:5432/<database>)");
		}
		else if (!url.startsWith("jdbc:postgresql://")) {
			problem("DB_URL", "must be a PostgreSQL JDBC URL starting with jdbc:postgresql://");
		}
		else if (this.mode != Mode.OTHER && hasLoopbackHost(hostsOfJdbc(url))) {
			problem("DB_URL", "points at localhost; use the database host reachable from the container");
		}
		if (user == null) {
			problem("DB_USERNAME", "is not set");
		}
		if (password == null) {
			problem("DB_PASSWORD", "is not set");
		}
		if (this.mode == Mode.OTHER || password == null) {
			return;
		}
		if (WEAK_DB_PASSWORDS.contains(password.toLowerCase(Locale.ROOT)) || password.equals(user)) {
			problem("DB_PASSWORD", "is a default or development credential (as in infra/docker-compose.yml)");
		}
		else if (password.length() < MIN_DB_PASSWORD_LENGTH) {
			problem("DB_PASSWORD", "is too short (minimum " + MIN_DB_PASSWORD_LENGTH + " characters)");
		}
	}

	private void redis() {
		String url = text("spring.data.redis.url");
		if (url == null) {
			problem("REDIS_URL", "is not set; without it Spring would silently use localhost:6379 "
					+ "(e.g. redis://<host>:6379 or rediss://<user>:<password>@<host>:6379)");
			return;
		}
		if (!(url.startsWith("redis://") || url.startsWith("rediss://"))) {
			problem("REDIS_URL", "must start with redis:// or rediss://");
			return;
		}
		String host = hostOf(url);
		if (host != null && this.mode != Mode.OTHER && isLoopback(host)) {
			problem("REDIS_URL", "points at localhost; use the Redis host reachable from the container");
		}
	}

	private void cors() {
		List<String> origins = list("school.cors.allowed-origins");
		if (origins.isEmpty()) {
			problem("CORS_ALLOWED_ORIGINS", "is empty; list the web app origin(s), comma-separated, "
					+ "e.g. https://app.example.org");
			return;
		}
		for (String origin : origins) {
			if (origin.contains("*")) {
				problem("CORS_ALLOWED_ORIGINS", "must not contain a wildcard (*); list exact origins");
			}
			else if (!origin.startsWith("https://")) {
				problem("CORS_ALLOWED_ORIGINS", "every origin must use https:// (found: " + origin + ")");
			}
			else if (!isBareOrigin(origin)) {
				problem("CORS_ALLOWED_ORIGINS", "origins must be scheme and host only, without a path or "
						+ "trailing slash (found: " + origin + ")");
			}
		}
	}

	private void jwt() {
		String keys = text("school.auth.jwt.keys");
		if (bool("school.auth.jwt.allow-ephemeral-key")) {
			problem("school.auth.jwt.allow-ephemeral-key", "must be false (an ephemeral key invalidates every "
					+ "token on restart and breaks multiple instances)");
		}
		if (keys == null) {
			problem("SCHOOL_AUTH_JWT_KEYS", "is not set (JWK Set with an EC P-256 private key; "
					+ "npm run jwk:generate -w school-backend)");
			return;
		}
		JWKSet set;
		try {
			set = JWKSet.parse(keys);
		}
		catch (ParseException | RuntimeException ex) {
			problem("SCHOOL_AUTH_JWT_KEYS", "is not a valid JWK Set document ({\"keys\":[...]})");
			return;
		}
		if (set.getKeys().isEmpty()) {
			problem("SCHOOL_AUTH_JWT_KEYS", "contains no keys");
			return;
		}
		int index = 0;
		for (JWK jwk : set.getKeys()) {
			index++;
			if (!(jwk instanceof ECKey ec) || !Curve.P_256.equals(ec.getCurve())) {
				problem("SCHOOL_AUTH_JWT_KEYS", "key " + index + " is not an EC P-256 key");
				continue;
			}
			if (ec.getKeyID() == null || ec.getKeyID().isBlank()) {
				problem("SCHOOL_AUTH_JWT_KEYS", "key " + index + " has no \"kid\"");
			}
			if (ec.getAlgorithm() != null && !JWSAlgorithm.ES256.equals(ec.getAlgorithm())) {
				problem("SCHOOL_AUTH_JWT_KEYS", "key " + index + " must have alg ES256");
			}
		}
		if (set.getKeys().getFirst() instanceof ECKey first && !first.isPrivate()) {
			problem("SCHOOL_AUTH_JWT_KEYS", "the first key signs tokens and needs its private part (\"d\")");
		}
	}

	private void pepper() {
		String pepper = text("school.auth.otp.pepper");
		if (pepper == null) {
			problem("SCHOOL_AUTH_OTP_PEPPER", "is not set (at least " + MIN_PEPPER_LENGTH + " random characters)");
			return;
		}
		if (pepper.length() < MIN_PEPPER_LENGTH) {
			problem("SCHOOL_AUTH_OTP_PEPPER", "is too short (minimum " + MIN_PEPPER_LENGTH + " characters)");
		}
		if (KNOWN_PEPPERS.contains(pepper) || containsMarker(pepper)) {
			problem("SCHOOL_AUTH_OTP_PEPPER", "is a documented sample or development value; generate a random one");
		}
		else if (pepper.chars().distinct().count() < 8) {
			problem("SCHOOL_AUTH_OTP_PEPPER", "has too little variety to be random; generate a random one");
		}
	}

	/**
	 * The secret the web server proves itself to the API with, to name the real client address of a browser (U-40,
	 * {@code WebForwardedIpFilter}), so per-address limits count each browser rather than the web server. Required: in
	 * production always, in staging unless {@code SCHOOL_WEB_FORWARDED_IP_ALLOW_UNSET=true} (a staging without real users).
	 * It must be long enough to be unguessable and not a sample value; the value is never echoed.
	 */
	private void webForwardedIpSecret() {
		String secret = text("school.web.forwarded-ip.secret");
		if (secret == null) {
			if (production()) {
				problem("SCHOOL_WEB_FORWARDED_IP_SECRET", "is not set: every web sign-in would share the web server's "
						+ "rate-limit bucket; set the same random value (at least " + MIN_FORWARDED_IP_SECRET_LENGTH
						+ " characters) in the backend and the web service");
			}
			else if (!bool("school.web.forwarded-ip.allow-unset")) {
				problem("SCHOOL_WEB_FORWARDED_IP_SECRET", "is not set: every web sign-in would share the web server's "
						+ "rate-limit bucket; set it (at least " + MIN_FORWARDED_IP_SECRET_LENGTH + " characters, the same "
						+ "value in the web service), or for a staging without real users "
						+ "SCHOOL_WEB_FORWARDED_IP_ALLOW_UNSET=true");
			}
			return;
		}
		if (secret.length() < MIN_FORWARDED_IP_SECRET_LENGTH) {
			problem("SCHOOL_WEB_FORWARDED_IP_SECRET", "is too short (minimum " + MIN_FORWARDED_IP_SECRET_LENGTH
					+ " characters)");
		}
		else if (containsMarker(secret)) {
			problem("SCHOOL_WEB_FORWARDED_IP_SECRET", "is a documented sample or development value; generate a random one");
		}
		else if (secret.chars().distinct().count() < 8) {
			problem("SCHOOL_WEB_FORWARDED_IP_SECRET", "has too little variety to be random; generate a random one");
		}
	}

	/**
	 * The AES-256 keys of safeguarding incidents (docs/Safeguarding_Rules.md S4.4): at least one valid key, the active one among
	 * them, none of the keys that ship in the repository. Values are never echoed.
	 */
	private void safeguardingKeys() {
		String active = text("school.safeguarding.encryption.active-key-id");
		Map<String, String> keys = safeguardingKeyMap();
		if (keys.isEmpty()) {
			problem("SCHOOL_SAFEGUARDING_ENCRYPTION_KEYS_K1", "is not set (base64 of 32 random bytes: "
					+ "openssl rand -base64 32; incidents of children cannot be stored without a key)");
		}
		if (active == null) {
			problem("SCHOOL_SAFEGUARDING_ENCRYPTION_ACTIVE_KEY_ID", "is not set (the id of the key new text is encrypted with, "
					+ "e.g. k1)");
		}
		else if (!keys.isEmpty() && !keys.containsKey(active)) {
			problem("SCHOOL_SAFEGUARDING_ENCRYPTION_ACTIVE_KEY_ID", "names a key that is not configured");
		}
		for (Map.Entry<String, String> entry : keys.entrySet()) {
			String id = entry.getKey();
			if (!SAFEGUARDING_KEY_ID.matcher(id).matches()) {
				problem("SCHOOL_SAFEGUARDING_ENCRYPTION_KEYS", "has a key id that is not valid (letters, digits, _ and -)");
				continue;
			}
			String name = "SCHOOL_SAFEGUARDING_ENCRYPTION_KEYS_" + id.toUpperCase(Locale.ROOT);
			byte[] raw;
			try {
				raw = Base64.getDecoder().decode(entry.getValue());
			}
			catch (IllegalArgumentException ex) {
				problem(name, "is not valid base64");
				continue;
			}
			if (raw.length != 32) {
				problem(name, "must be 32 bytes (AES-256): openssl rand -base64 32");
			}
			else if (KNOWN_SAFEGUARDING_KEYS.contains(entry.getValue())) {
				problem(name, "is a development or test key that ships in the repository; generate a random one");
			}
			else {
				Set<Byte> distinct = new HashSet<>();
				for (byte b : raw) {
					distinct.add(b);
				}
				if (distinct.size() < 8) {
					problem(name, "has too little variety to be random; generate a random one");
				}
			}
		}
	}

	/**
	 * The secrets of the attendance QR check-in (M7e): at least one valid credential pepper key with the active one among
	 * them, and the server key of the rotating codes; every key is base64 of 32 random bytes and none ships in the
	 * repository. Values are never echoed.
	 */
	private void attendanceSecrets() {
		String active = text("school.attendance.secrets.active-key-id");
		Map<String, String> keys = keyMap("school.attendance.secrets.keys");
		if (keys.isEmpty()) {
			problem("SCHOOL_ATTENDANCE_SECRETS_KEYS_K1", "is not set (base64 of 32 random bytes: openssl rand -base64 32; "
					+ "attendance QR credentials cannot be issued without a key)");
		}
		if (active == null) {
			problem("SCHOOL_ATTENDANCE_SECRETS_ACTIVE_KEY_ID", "is not set (the id of the key new credentials are hashed with, "
					+ "e.g. k1)");
		}
		else if (!keys.isEmpty() && !keys.containsKey(active)) {
			problem("SCHOOL_ATTENDANCE_SECRETS_ACTIVE_KEY_ID", "names a key that is not configured");
		}
		for (Map.Entry<String, String> entry : keys.entrySet()) {
			String id = entry.getKey();
			if (!SAFEGUARDING_KEY_ID.matcher(id).matches()) {
				problem("SCHOOL_ATTENDANCE_SECRETS_KEYS", "has a key id that is not valid (letters, digits, _ and -)");
				continue;
			}
			randomKey("SCHOOL_ATTENDANCE_SECRETS_KEYS_" + id.toUpperCase(Locale.ROOT), entry.getValue());
		}
		String qr = text("school.attendance.secrets.qr-key");
		if (qr == null) {
			problem("SCHOOL_ATTENDANCE_SECRETS_QR_KEY", "is not set (base64 of 32 random bytes: openssl rand -base64 32)");
		}
		else {
			randomKey("SCHOOL_ATTENDANCE_SECRETS_QR_KEY", qr);
		}
	}

	// t1 report cards (M41)
	/**
	 * The keys of document verification (M41). The module ships switched off, so none is required; but a configured key must be
	 * random, 32 bytes and not one from the repository, the active one among them, and the address printed in the QR codes an
	 * https one that is not this machine. Values are never echoed.
	 */
	private void documentSecrets() {
		String active = text("school.documents.secrets.active-key-id");
		Map<String, String> keys = keyMap("school.documents.secrets.keys");
		if (active == null && keys.isEmpty()) {
			return;
		}
		if (active == null || !keys.containsKey(active)) {
			problem("SCHOOL_DOCUMENTS_SECRETS_ACTIVE_KEY_ID", "must name one of the configured SCHOOL_DOCUMENTS_SECRETS_KEYS_*");
		}
		for (Map.Entry<String, String> entry : keys.entrySet()) {
			String name = "SCHOOL_DOCUMENTS_SECRETS_KEYS_" + entry.getKey().toUpperCase(Locale.ROOT);
			if (!SAFEGUARDING_KEY_ID.matcher(entry.getKey()).matches()) {
				problem("SCHOOL_DOCUMENTS_SECRETS_KEYS", "has a key id that is not valid (letters, digits, _ and -)");
			}
			else if (KNOWN_DOCUMENT_KEYS.contains(entry.getValue())) {
				problem(name, "is a development or test key that ships in the repository; generate a random one");
			}
			else {
				randomKey(name, entry.getValue());
			}
		}
		String base = text("school.documents.verify-base-url");
		if (base == null || !base.startsWith("https://") || hasLoopbackHost(List.of(nullToEmpty(hostOf(base))))) {
			problem("SCHOOL_DOCUMENTS_VERIFY_BASE_URL", "must be the public https:// address of the web application");
		}
	}

	// t4 tutors (M27a)
	/** The development and test keys of the tutor ban markers (they are in the repository): never deployed. */
	private static final Set<String> KNOWN_TUTOR_BAN_KEYS = Set.of("9iTsYeIHtVb1T1yQe2nX7kFq3m4xPzRw8cLdA5uJb0s=",
			"Qm9uZGVkLXR1dG9yLWJhbi1tYXJrZXItdGVzdC1rZXk=", "dHV0b3ItYmFuLW1hcmtlci1vbGQtdGVzdC1rZXktMDA=");

	/**
	 * The keys of the tutor ban markers (M27a). The directory ships switched off, so none is required (without one no tutor profile can
	 * be created); a configured key must be random, 32 bytes and not one from the repository, and the active one among them.
	 */
	private void tutorBanMarkerKeys() {
		String active = text("school.tutors.ban-markers.active-key-id");
		Map<String, String> keys = keyMap("school.tutors.ban-markers.keys");
		if (active == null && keys.isEmpty()) {
			return;
		}
		if (active == null || !keys.containsKey(active)) {
			problem("SCHOOL_TUTORS_BAN_MARKERS_ACTIVE_KEY_ID", "must name one of the configured SCHOOL_TUTORS_BAN_MARKERS_KEYS_*");
		}
		for (Map.Entry<String, String> entry : keys.entrySet()) {
			String name = "SCHOOL_TUTORS_BAN_MARKERS_KEYS_" + entry.getKey().toUpperCase(Locale.ROOT);
			if (!SAFEGUARDING_KEY_ID.matcher(entry.getKey()).matches()) {
				problem("SCHOOL_TUTORS_BAN_MARKERS_KEYS", "has a key id that is not valid (letters, digits, _ and -)");
			}
			else if (KNOWN_TUTOR_BAN_KEYS.contains(entry.getValue())) {
				problem(name, "is a development or test key that ships in the repository; generate a random one");
			}
			else {
				randomKey(name, entry.getValue());
			}
		}
	}

	// M48 home tutorials
	/** The development and test keys that seal a home tutorial address (they are in the repository): never deployed. */
	private static final Set<String> KNOWN_TUTORING_KEYS = Set.of("ZBXqL25LK7uOfKma/GUCohTUa0MXgTIU4bvQ8aGcgmU=",
			"urQai1TcwjLmK0x6UAUTTZ4n0gN46Fbx9usZewqzBAk=", "qM3g+rWGIc6NvJ/gXTwzcnbjZKioMjAVkH/HU1Voh7o=");

	/**
	 * The keys that seal the address a family gives a home tutor (M48). Home tutorials ship switched off, so none is required (without a key
	 * an address can neither be given nor read: 503); a configured key must be random, 32 bytes and not one from the repository, and the
	 * active one among them. Values are never echoed.
	 */
	private void tutoringEncryptionKeys() {
		String active = text("school.tutoring.encryption.active-key-id");
		Map<String, String> keys = keyMap("school.tutoring.encryption.keys");
		if (active == null && keys.isEmpty()) {
			return;
		}
		if (active == null || !keys.containsKey(active)) {
			problem("SCHOOL_TUTORING_ENCRYPTION_ACTIVE_KEY_ID", "must name one of the configured SCHOOL_TUTORING_ENCRYPTION_KEYS_*");
		}
		for (Map.Entry<String, String> entry : keys.entrySet()) {
			String name = "SCHOOL_TUTORING_ENCRYPTION_KEYS_" + entry.getKey().toUpperCase(Locale.ROOT);
			if (!SAFEGUARDING_KEY_ID.matcher(entry.getKey()).matches()) {
				problem("SCHOOL_TUTORING_ENCRYPTION_KEYS", "has a key id that is not valid (letters, digits, _ and -)");
			}
			else if (KNOWN_TUTORING_KEYS.contains(entry.getValue())) {
				problem(name, "is a development or test key that ships in the repository; generate a random one");
			}
			else {
				randomKey(name, entry.getValue());
			}
		}
	}

	// d46 school payouts
	/** The development and test keys that seal a school's payout account number (they are in the repository): never deployed. */
	private static final Set<String> KNOWN_SETTLEMENT_KEYS = Set.of("oprVis6BiPfXwV62gu1X75Oo4KkPpil/hgzvsfjiLPM=",
			"NIgE2ESWVlKdEgwfD24sRHpq3gRSvCk+QB6ro8UvCN4=", "5SWFJ9CMm9cQCqoJ7DyL68J4o74yrEIXOgVVbZII3xs=");

	/**
	 * The keys that seal a school's payout account number (D46). School payouts ship switched off, so none is required (without a key an
	 * account can neither be registered nor read: 503); a configured key must be random, 32 bytes and not one from the repository, and the
	 * active one among them. Values are never echoed.
	 */
	private void settlementEncryptionKeys() {
		String active = text("school.settlements.encryption.active-key-id");
		Map<String, String> keys = keyMap("school.settlements.encryption.keys");
		if (active == null && keys.isEmpty()) {
			return;
		}
		if (active == null || !keys.containsKey(active)) {
			problem("SCHOOL_SETTLEMENTS_ENCRYPTION_ACTIVE_KEY_ID", "must name one of the configured SCHOOL_SETTLEMENTS_ENCRYPTION_KEYS_*");
		}
		for (Map.Entry<String, String> entry : keys.entrySet()) {
			String name = "SCHOOL_SETTLEMENTS_ENCRYPTION_KEYS_" + entry.getKey().toUpperCase(Locale.ROOT);
			if (!SAFEGUARDING_KEY_ID.matcher(entry.getKey()).matches()) {
				problem("SCHOOL_SETTLEMENTS_ENCRYPTION_KEYS", "has a key id that is not valid (letters, digits, _ and -)");
			}
			else if (KNOWN_SETTLEMENT_KEYS.contains(entry.getValue())) {
				problem(name, "is a development or test key that ships in the repository; generate a random one");
			}
			else {
				randomKey(name, entry.getValue());
			}
		}
	}

	// u51 second factor
	/** The development and test keys that seal TOTP secrets (they are in the repository): never deployed. */
	private static final Set<String> KNOWN_MFA_KEYS = Set.of("HkqhgikDNBVy3rqRZjFy49zzcVsdIQadoS96EQzVamg=",
			"QbnSk3gsxUxdjDcmaG0FY4QSbIDb6jEWRtParbk8DBE=", "3nCkpsiizIkW6qifIunEBkYjuQJ9uaLioJE7yE1Dw7o=");

	/**
	 * The second factor (U-51). Required in every deployed profile: at least one valid AES-256 key that seals the TOTP secrets (random,
	 * 32 bytes, not one from the repository), the active one among them; and in production the enforcement for privileged accounts
	 * must stay on ({@code SCHOOL_AUTH_MFA_ENFORCE}; staging may switch it off for a trial). Values are never echoed.
	 */
	private void secondFactor() {
		String active = text("school.auth.mfa.encryption.active-key-id");
		Map<String, String> keys = keyMap("school.auth.mfa.encryption.keys");
		if (keys.isEmpty()) {
			problem("SCHOOL_AUTH_MFA_ENCRYPTION_KEYS_K1", "is not set (base64 of 32 random bytes: openssl rand -base64 32; second factors "
					+ "of administrators cannot be set up without a key)");
		}
		if (active == null) {
			problem("SCHOOL_AUTH_MFA_ENCRYPTION_ACTIVE_KEY_ID", "is not set (the id of the key new secrets are sealed with, e.g. k1)");
		}
		else if (!keys.isEmpty() && !keys.containsKey(active)) {
			problem("SCHOOL_AUTH_MFA_ENCRYPTION_ACTIVE_KEY_ID", "names a key that is not configured");
		}
		for (Map.Entry<String, String> entry : keys.entrySet()) {
			String name = "SCHOOL_AUTH_MFA_ENCRYPTION_KEYS_" + entry.getKey().toUpperCase(Locale.ROOT);
			if (!SAFEGUARDING_KEY_ID.matcher(entry.getKey()).matches()) {
				problem("SCHOOL_AUTH_MFA_ENCRYPTION_KEYS", "has a key id that is not valid (letters, digits, _ and -)");
			}
			else if (KNOWN_MFA_KEYS.contains(entry.getValue())) {
				problem(name, "is a development or test key that ships in the repository; generate a random one");
			}
			else {
				randomKey(name, entry.getValue());
			}
		}
		if (production() && "false".equalsIgnoreCase(text("school.auth.mfa.enforce"))) {
			problem("SCHOOL_AUTH_MFA_ENFORCE", "must not be false in production: privileged accounts must use a second factor");
		}
		if (production() && "false".equalsIgnoreCase(text("school.auth.password.enforce-must-change"))) {
			problem("SCHOOL_AUTH_PASSWORD_ENFORCE_MUST_CHANGE",
					"must not be false in production: a password an administrator chose must be changed at first sign-in");
		}
	}

	/** One base64 key of 32 bytes that is not a repository key and looks random. */
	private void randomKey(String name, String value) {
		byte[] raw;
		try {
			raw = Base64.getDecoder().decode(value);
		}
		catch (IllegalArgumentException ex) {
			problem(name, "is not valid base64");
			return;
		}
		if (raw.length != 32) {
			problem(name, "must be 32 bytes: openssl rand -base64 32");
		}
		else if (KNOWN_ATTENDANCE_KEYS.contains(value)) {
			problem(name, "is a development or test key that ships in the repository; generate a random one");
		}
		else {
			Set<Byte> distinct = new HashSet<>();
			for (byte b : raw) {
				distinct.add(b);
			}
			if (distinct.size() < 8) {
				problem(name, "has too little variety to be random; generate a random one");
			}
		}
	}

	private Map<String, String> safeguardingKeyMap() {
		return keyMap("school.safeguarding.encryption.keys");
	}

	private Map<String, String> keyMap(String property) {
		Map<String, String> keys = new LinkedHashMap<>();
		try {
			Map<String, String> bound = Binder.get(this.env)
				.bind(property, Bindable.mapOf(String.class, String.class))
				.orElse(Map.of());
			bound.forEach((id, value) -> {
				if (value != null && !value.isBlank() && !value.contains("${")) {
					keys.put(id, value.trim());
				}
			});
		}
		catch (RuntimeException ex) {
			// an unreadable map counts as no keys
		}
		return keys;
	}

	/** The development VAPID public key of application-local.yaml (it is in the repository): never deployed. */
	private static final String KNOWN_VAPID_PUBLIC_KEY =
			"BBmB_e8GfENheH0Z4nlMQehWsBfX_KocGme7D5WVz1HlvRSyr1ac0ZwNrvFTPaZfFm5DnL19xVXnVqPh_6fe-8k";

	/**
	 * Browser push is optional: with no VAPID key pair it is off and the web hides the option. A configured pair must be
	 * complete and well formed (the 65 byte uncompressed P-256 public key and the 32 byte private scalar, base64url), come
	 * with a {@code mailto:} or {@code https:} subject, and not be the development pair that ships in the repository.
	 * (The application start then also checks that the two halves belong together.) Values are never echoed.
	 */
	private void webPush() {
		String publicKey = text("school.push.webpush.vapid-public-key");
		String privateKey = text("school.push.webpush.vapid-private-key");
		String subject = text("school.push.webpush.subject");
		if (publicKey == null && privateKey == null) {
			return;
		}
		if (publicKey == null || privateKey == null) {
			problem("SCHOOL_PUSH_WEBPUSH_VAPID_PUBLIC_KEY", "and SCHOOL_PUSH_WEBPUSH_VAPID_PRIVATE_KEY must be set together");
			return;
		}
		if (KNOWN_VAPID_PUBLIC_KEY.equals(publicKey)) {
			problem("SCHOOL_PUSH_WEBPUSH_VAPID_PUBLIC_KEY", "is the development key that ships in the repository; generate a "
					+ "key pair for this environment");
		}
		else if (base64UrlLength(publicKey) != 65) {
			problem("SCHOOL_PUSH_WEBPUSH_VAPID_PUBLIC_KEY", "must be the 65 byte uncompressed P-256 public key, base64url");
		}
		if (base64UrlLength(privateKey) != 32) {
			problem("SCHOOL_PUSH_WEBPUSH_VAPID_PRIVATE_KEY", "must be the 32 byte P-256 private key, base64url");
		}
		if (subject == null || !(subject.startsWith("mailto:") || subject.startsWith("https://"))) {
			problem("SCHOOL_PUSH_WEBPUSH_SUBJECT", "must be a mailto: or https: contact for the push services");
		}
	}

	private static int base64UrlLength(String value) {
		try {
			return java.util.Base64.getUrlDecoder().decode(value).length;
		}
		catch (IllegalArgumentException ex) {
			return -1;
		}
	}

	private void providers() {
		String sms = lower(text("school.sms.provider"));
		if (sms == null) {
			problem("SCHOOL_SMS_PROVIDER", "is not set");
		}
		else if ("console".equals(sms)) {
			if (production()) {
				problem("SCHOOL_SMS_PROVIDER", "'console' only writes codes to the log and is not allowed in "
						+ "production; configure a real SMS provider");
			}
			else if (!bool("school.sms.allow-console")) {
				problem("SCHOOL_SMS_PROVIDER", "'console' in staging also needs SCHOOL_SMS_ALLOW_CONSOLE=true "
						+ "(one-time codes are then written to the log)");
			}
		}
		else if (!"routed".equals(sms)) {
			problem("SCHOOL_SMS_PROVIDER", "must be 'routed' (providers configured in the database) or, in staging only, 'console'");
		}
		else {
			if (bool("school.sms.allow-insecure-urls")) {
				problem("SCHOOL_SMS_ALLOW_INSECURE_URLS", "must not be set in a deployed environment (provider URLs must be https "
						+ "on an allowed host)");
			}
		}
		String push = lower(text("school.push.provider"));
		if (push == null) {
			problem("SCHOOL_PUSH_PROVIDER", "is not set (expo or log)");
		}
		else if ("log".equals(push)) {
			if (production()) {
				problem("SCHOOL_PUSH_PROVIDER", "'log' sends nothing and is not allowed in production; use 'expo'");
			}
			else if (!bool("school.push.allow-log")) {
				problem("SCHOOL_PUSH_PROVIDER", "'log' in staging also needs SCHOOL_PUSH_ALLOW_LOG=true");
			}
		}
		else if (!"expo".equals(push)) {
			problem("SCHOOL_PUSH_PROVIDER", "must be 'expo' or 'log'");
		}
	}

	/**
	 * E-mail: {@code school.mail.provider} must be named. {@code zeptomail} needs the Send Mail token, an https host, a sender
	 * address on the domain the operator verified (SPF and DKIM) and the web app origin that links point to; {@code none} is an
	 * explicit choice (no e-mail sign-in or e-mail invitations are offered); {@code smtp} (the local Mailpit) is refused.
	 */
	private void mail() {
		String provider = lower(text("school.mail.provider"));
		if (provider == null) {
			problem("SCHOOL_MAIL_PROVIDER", "is not set (zeptomail, or none to run without e-mail)");
			return;
		}
		if ("none".equals(provider)) {
			return;
		}
		if ("smtp".equals(provider)) {
			problem("SCHOOL_MAIL_PROVIDER", "'smtp' is only for the local Mailpit and is not allowed in a deployed environment; "
					+ "use 'zeptomail' (or 'none')");
			return;
		}
		if (!"zeptomail".equals(provider)) {
			problem("SCHOOL_MAIL_PROVIDER", "must be 'zeptomail' or 'none'");
			return;
		}
		String token = text("school.mail.zeptomail.token");
		if (token == null) {
			problem("SCHOOL_MAIL_ZEPTOMAIL_TOKEN", "is not set (the Send Mail token of the ZeptoMail Mail Agent)");
		}
		else if (token.length() < 20 || containsMarker(token)) {
			problem("SCHOOL_MAIL_ZEPTOMAIL_TOKEN",
					"is too short or a documented sample value; use the Send Mail token of the Mail Agent");
		}
		String base = text("school.mail.zeptomail.base-url");
		if (base != null) {
			providerUrl("SCHOOL_MAIL_ZEPTOMAIL_BASE_URL", base);
		}
		String domain = lower(text("school.mail.verified-domain"));
		if (domain == null) {
			problem("SCHOOL_MAIL_VERIFIED_DOMAIN", "is not set (the sending domain verified in ZeptoMail, e.g. mail.example.org)");
		}
		String from = text("school.mail.from");
		String address = (from == null) ? null : senderAddress(from);
		if (address == null || !SENDER_ADDRESS.matcher(address).matches()) {
			problem("SCHOOL_MAIL_FROM", "is not set to a valid sender address (School <no-reply@your-verified-domain>)");
		}
		else if (address.endsWith(".local") || address.endsWith(".example") || address.endsWith("example.org")
				|| address.endsWith("example.com")) {
			problem("SCHOOL_MAIL_FROM", "is a placeholder address; use an address on the domain verified in ZeptoMail");
		}
		else if (domain != null && !onDomain(address, domain)) {
			problem("SCHOOL_MAIL_FROM", "must be an address on SCHOOL_MAIL_VERIFIED_DOMAIN (ZeptoMail refuses other senders)");
		}
		String bounce = lower(text("school.mail.bounce-address"));
		if (bounce != null && domain != null && !onDomain(bounce, domain)) {
			problem("SCHOOL_MAIL_BOUNCE_ADDRESS", "must be on SCHOOL_MAIL_VERIFIED_DOMAIN");
		}
		String appUrl = text("school.mail.app-url");
		if (appUrl == null) {
			problem("SCHOOL_MAIL_APP_URL",
					"is not set (the web app origin, https; defaults to SCHOOL_GUARDIANS_INVITE_BASE_URL)");
		}
		else if (!appUrl.startsWith("https://") || hasLoopbackHost(List.of(nullToEmpty(hostOf(appUrl))))) {
			problem("SCHOOL_MAIL_APP_URL", "must be a public https:// URL");
		}
		String webhookKey = text("school.mail.zeptomail.webhook-key");
		if (webhookKey != null && (webhookKey.length() < 16 || containsMarker(webhookKey))) {
			problem("SCHOOL_MAIL_ZEPTOMAIL_WEBHOOK_KEY",
					"is too short or a documented sample value (the Authentication Key of the Mail Agent's webhook)");
		}
	}

	private static final Pattern SENDER_ADDRESS = Pattern.compile("^[^\\s@<>]{1,64}@[^\\s@<>]+\\.[^\\s@<>]{2,}$");

	/** {@code Name <address>} or a bare address, lower case. */
	private static String senderAddress(String from) {
		int open = from.lastIndexOf('<');
		int close = from.lastIndexOf('>');
		String address = (open >= 0 && close > open) ? from.substring(open + 1, close) : from;
		return address.trim().toLowerCase(Locale.ROOT);
	}

	/** The address's domain is the verified domain or one of its subdomains. */
	private static boolean onDomain(String address, String domain) {
		int at = address.lastIndexOf('@');
		String host = (at >= 0) ? address.substring(at + 1) : address;
		return host.equals(domain) || host.endsWith("." + domain);
	}

	private void invitations() {
		String base = text("school.guardians.invite-base-url");
		if (base == null) {
			problem("SCHOOL_GUARDIANS_INVITE_BASE_URL", "is not set (the web app origin, https)");
			return;
		}
		if (!base.startsWith("https://")) {
			problem("SCHOOL_GUARDIANS_INVITE_BASE_URL", "must be an https:// URL");
		}
		else if (hasLoopbackHost(List.of(nullToEmpty(hostOf(base))))) {
			problem("SCHOOL_GUARDIANS_INVITE_BASE_URL", "points at localhost");
		}
	}

	private void storage() {
		String endpoint = text("school.storage.endpoint");
		String publicEndpoint = text("school.storage.public-endpoint");
		String bucket = text("school.storage.bucket");
		String accessKey = text("school.storage.access-key");
		String secretKey = text("school.storage.secret-key");
		if (endpoint == null) {
			problem("SCHOOL_STORAGE_ENDPOINT", "is not set (R2: https://<account>.r2.cloudflarestorage.com)");
		}
		else {
			storageEndpoint("SCHOOL_STORAGE_ENDPOINT", endpoint, production());
		}
		if (publicEndpoint != null) {
			// Presigned URLs are opened by browsers and phones: they must be reachable and https.
			storageEndpoint("SCHOOL_STORAGE_PUBLIC_ENDPOINT", publicEndpoint, true);
		}
		else if (endpoint != null && !endpoint.startsWith("https://")) {
			problem("SCHOOL_STORAGE_PUBLIC_ENDPOINT", "is not set and the endpoint is not https; clients put this "
					+ "host in presigned URLs, so it must be a public https:// address");
		}
		if (bucket == null) {
			problem("SCHOOL_STORAGE_BUCKET", "is not set");
		}
		else if (Set.of("school-media-dev", "school-media-test").contains(bucket)) {
			problem("SCHOOL_STORAGE_BUCKET", "is a development bucket name");
		}
		if (accessKey == null) {
			problem("SCHOOL_STORAGE_ACCESS_KEY", "is not set");
		}
		else if ("school-dev".equals(accessKey)) {
			problem("SCHOOL_STORAGE_ACCESS_KEY", "is the development credential of infra/docker-compose.yml");
		}
		if (secretKey == null) {
			problem("SCHOOL_STORAGE_SECRET_KEY", "is not set");
		}
		else if ("school-dev-secret".equals(secretKey)) {
			problem("SCHOOL_STORAGE_SECRET_KEY", "is the development credential of infra/docker-compose.yml");
		}
		if (bool("school.storage.create-bucket")) {
			problem("SCHOOL_STORAGE_CREATE_BUCKET", "must be false; buckets, CORS and lifecycle rules are "
					+ "provisioned with the platform (docs/research/R2_Compatibility.md)");
		}
	}

	/**
	 * Malware scanning of uploaded documents (U-11). Portfolios accept PDFs (and later purposes accept more documents), and a
	 * document that was not scanned must never be served, so a deployed profile needs a real scanner: {@code clamav} with a host
	 * that is not localhost. {@code none} calls every file clean: refused in production, and in staging unless
	 * {@code SCHOOL_MEDIA_SCANNER_ALLOW_NONE=true} (fake data only). This rule is unconditional because the validator runs before
	 * the {@code media} module exists and cannot read its per-purpose type table; {@code PurposeRulesScannerTest} fails when no
	 * purpose accepts a document any more, which is the day this rule can be relaxed.
	 */
	private void malwareScanner() {
		String provider = lower(text("school.media.scanner.provider"));
		if (provider == null || "none".equals(provider)) {
			if (production()) {
				problem("SCHOOL_MEDIA_SCANNER_PROVIDER", "is 'none' or not set: uploaded documents would not be scanned for malware "
						+ "and this is not allowed in production; set clamav and run the clamav service (docs/ops/Runbook.md)");
			}
			else if (!bool("school.media.scanner.allow-none")) {
				problem("SCHOOL_MEDIA_SCANNER_PROVIDER", "is 'none' or not set: uploaded documents would not be scanned for malware; "
						+ "set clamav, or for a staging with fake data only SCHOOL_MEDIA_SCANNER_ALLOW_NONE=true");
			}
			return;
		}
		if (!"clamav".equals(provider)) {
			problem("SCHOOL_MEDIA_SCANNER_PROVIDER", "must be 'clamav' or 'none'");
			return;
		}
		String host = text("school.media.scanner.clamav.host");
		if (host == null) {
			problem("SCHOOL_MEDIA_SCANNER_CLAMAV_HOST", "is not set (the host of the clamd service, e.g. clamav)");
		}
		else if (isLoopback(host)) {
			problem("SCHOOL_MEDIA_SCANNER_CLAMAV_HOST", "points at localhost; use the scanner host reachable from the container");
		}
		String port = text("school.media.scanner.clamav.port");
		if (port != null && !port.matches("\\d{1,5}")) {
			problem("SCHOOL_MEDIA_SCANNER_CLAMAV_PORT", "must be a port number");
		}
		else if (port != null && (Integer.parseInt(port) < 1 || Integer.parseInt(port) > 65535)) {
			problem("SCHOOL_MEDIA_SCANNER_CLAMAV_PORT", "must be a port number between 1 and 65535");
		}
	}

	// t3 payments (M22a)
	/**
	 * Payments (M22a). The simulated provider marks payments paid without any money moving, so it is refused in every profile
	 * except local and test, whatever else is configured (the adapter also exists only in those two profiles, and the provider
	 * registry refuses it elsewhere). A return URL, when set, is where a provider sends a payer back: https and public.
	 */
	private void payments() {
		String simulated = text("school.payments.simulated.enabled");
		if (simulated != null && !"false".equals(lower(simulated))) {
			problem("SCHOOL_PAYMENTS_SIMULATED_ENABLED", "must be false: the simulated payment provider confirms payments without "
					+ "money and is for local development and tests only");
		}
		String returnUrl = text("school.payments.return-url");
		if (returnUrl != null && this.mode != Mode.OTHER) {
			if (!returnUrl.startsWith("https://")) {
				problem("SCHOOL_PAYMENTS_RETURN_URL", "must be an https:// URL");
			}
			else if (hasLoopbackHost(List.of(nullToEmpty(hostOf(returnUrl))))) {
				problem("SCHOOL_PAYMENTS_RETURN_URL", "points at localhost");
			}
		}
	}

	// t3 payments (M22b)
	/**
	 * The real payment provider adapters (M22b). An adapter switched on must have all its credentials, real ones (not a sample
	 * value), a public https API and the return URL the payer comes back to; production also refuses test keys, the sandbox
	 * routes and a Chapa adapter that does not insist on live-mode answers. A country that enables an adapter that is off is
	 * refused at start by {@code payments.application.PaymentProvidersCheck} (it needs the database). Values are never echoed.
	 */
	private void paymentProviders() {
		boolean chapa = bool("school.payments.providers.chapa.enabled");
		boolean arifpay = bool("school.payments.providers.arifpay.enabled");
		if ((chapa || arifpay) && text("school.payments.return-url") == null) {
			problem("SCHOOL_PAYMENTS_RETURN_URL", "is not set: a payment provider is switched on, and it must send the payer back to "
					+ "the app's return page (https)");
		}
		if (chapa) {
			String key = text("school.payments.providers.chapa.secret-key");
			if (key == null) {
				problem("SCHOOL_PAYMENTS_CHAPA_SECRET_KEY", "is not set (the merchant's secret key from the Chapa dashboard)");
			}
			else if (containsMarker(key)) {
				problem("SCHOOL_PAYMENTS_CHAPA_SECRET_KEY", "is a documented sample or development value");
			}
			else if (production() && key.toUpperCase(Locale.ROOT).startsWith("CHASECK_TEST")) {
				problem("SCHOOL_PAYMENTS_CHAPA_SECRET_KEY", "is a test-mode key; production needs the live key");
			}
			webhookSecret("SCHOOL_PAYMENTS_CHAPA_WEBHOOK_SECRET", text("school.payments.providers.chapa.webhook-secret"),
					"the \"secret hash\" set in the Chapa dashboard's Webhooks tab");
			providerUrl("SCHOOL_PAYMENTS_CHAPA_BASE_URL", text("school.payments.providers.chapa.base-url"));
			providerCurrencies("SCHOOL_PAYMENTS_CHAPA_CURRENCIES", "school.payments.providers.chapa.currencies");
			String mode = lower(text("school.payments.providers.chapa.expected-mode"));
			if (mode != null && !"live".equals(mode) && !"test".equals(mode)) {
				problem("SCHOOL_PAYMENTS_CHAPA_EXPECTED_MODE", "must be live or test");
			}
			else if (production() && !"live".equals(mode)) {
				problem("SCHOOL_PAYMENTS_CHAPA_EXPECTED_MODE", "must be live in production (a test-mode answer must never count)");
			}
		}
		if (arifpay) {
			String key = text("school.payments.providers.arifpay.api-key");
			if (key == null) {
				problem("SCHOOL_PAYMENTS_ARIFPAY_API_KEY", "is not set (the merchant's API key from the ArifPay dashboard)");
			}
			else if (containsMarker(key) || key.toLowerCase(Locale.ROOT).startsWith("arif-sandbox")) {
				problem("SCHOOL_PAYMENTS_ARIFPAY_API_KEY", "is a documented sample, sandbox or development value");
			}
			webhookSecret("SCHOOL_PAYMENTS_ARIFPAY_WEBHOOK_SECRET", text("school.payments.providers.arifpay.webhook-secret"),
					"our own random key of the per-payment notification token");
			String base = text("school.payments.providers.arifpay.base-url");
			if (base == null) {
				problem("SCHOOL_PAYMENTS_ARIFPAY_BASE_URL", "is not set (the gateway host ArifPay gives the merchant)");
			}
			else {
				providerUrl("SCHOOL_PAYMENTS_ARIFPAY_BASE_URL", base);
			}
			String notify = text("school.payments.providers.arifpay.notify-url");
			if (notify == null) {
				problem("SCHOOL_PAYMENTS_ARIFPAY_NOTIFY_URL", "is not set (https://<api host>/api/v1/payments/webhooks/ARIFPAY)");
			}
			else {
				providerUrl("SCHOOL_PAYMENTS_ARIFPAY_NOTIFY_URL", notify);
				if (!notify.endsWith("/api/v1/payments/webhooks/ARIFPAY")) {
					problem("SCHOOL_PAYMENTS_ARIFPAY_NOTIFY_URL", "must be this API's webhook path, ending in "
							+ "/api/v1/payments/webhooks/ARIFPAY, with no query");
				}
			}
			providerCurrencies("SCHOOL_PAYMENTS_ARIFPAY_CURRENCIES", "school.payments.providers.arifpay.currencies");
			if (production() && bool("school.payments.providers.arifpay.sandbox")) {
				problem("SCHOOL_PAYMENTS_ARIFPAY_SANDBOX", "must be false in production");
			}
		}
	}

	// M45 online classroom
	/**
	 * The classroom (M45). The simulated video provider hands out tokens of rooms that do not exist and is for local development and
	 * tests only: refused in every other profile, a bare {@code docker run} included, whatever {@code tutoring.enabled} says (a
	 * database setting could switch the marketplace on at run time). Plain-http provider URLs are local and test only.
	 */
	private void classroom() {
		String simulated = text("school.classroom.simulated.enabled");
		if (simulated != null && !"false".equals(lower(simulated))) {
			problem("SCHOOL_CLASSROOM_SIMULATED_ENABLED", "must be false: the simulated video provider is for local development and "
					+ "tests only");
		}
		if (this.mode != Mode.OTHER && bool("school.classroom.realtimekit.allow-insecure-urls")) {
			problem("SCHOOL_CLASSROOM_REALTIMEKIT_ALLOW_INSECURE_URLS", "must be false outside local and test");
		}
	}

	/**
	 * The RealtimeKit adapter (M45). Switched on, it needs the account and app ids, the NAME of the variable that holds the API token
	 * ({@code SCHOOL_CLASSROOM_SECRET_...}) and that variable set to a real value, and https URLs on the provider's hosts. The preset
	 * names are platform settings (the database): {@code classroom.application.ClassroomSettingsGuard} refuses to choose REALTIMEKIT
	 * without them and the start-up check reports any that is missing. Values are never echoed.
	 */
	private void classroomRealtimeKit() {
		if (!bool("school.classroom.realtimekit.enabled")) {
			return;
		}
		String account = text("school.classroom.realtimekit.account-id");
		if (account == null) {
			problem("SCHOOL_CLASSROOM_REALTIMEKIT_ACCOUNT_ID", "is not set (the Cloudflare account id)");
		}
		else if (!account.matches("^[A-Za-z0-9-]{1,64}$") || containsMarker(account)) {
			problem("SCHOOL_CLASSROOM_REALTIMEKIT_ACCOUNT_ID", "is not an account id");
		}
		String app = text("school.classroom.realtimekit.app-id");
		if (app == null) {
			problem("SCHOOL_CLASSROOM_REALTIMEKIT_APP_ID", "is not set (the RealtimeKit app id)");
		}
		else if (!app.matches("^[A-Za-z0-9-]{1,64}$") || containsMarker(app)) {
			problem("SCHOOL_CLASSROOM_REALTIMEKIT_APP_ID", "is not an app id");
		}
		String ref = text("school.classroom.realtimekit.api-token-ref");
		if (ref == null) {
			problem("SCHOOL_CLASSROOM_REALTIMEKIT_API_TOKEN_REF", "is not set (the NAME of the variable that holds the API token, "
					+ "e.g. SCHOOL_CLASSROOM_SECRET_RTK_API_TOKEN)");
		}
		else if (!ref.matches("^SCHOOL_CLASSROOM_SECRET_[A-Z0-9_]{1,40}$")) {
			problem("SCHOOL_CLASSROOM_REALTIMEKIT_API_TOKEN_REF", "must name a variable SCHOOL_CLASSROOM_SECRET_<NAME>");
		}
		else {
			String token = text(ref);
			if (token == null) {
				problem(ref, "is not set (the RealtimeKit API token, named by SCHOOL_CLASSROOM_REALTIMEKIT_API_TOKEN_REF)");
			}
			else if (token.length() < 20 || containsMarker(token)) {
				problem(ref, "is a documented sample, development or too short value");
			}
		}
		classroomUrl("SCHOOL_CLASSROOM_REALTIMEKIT_BASE_URL", text("school.classroom.realtimekit.base-url"), "api.cloudflare.com");
		classroomUrl("SCHOOL_CLASSROOM_REALTIMEKIT_WEBHOOK_KEY_URL", text("school.classroom.realtimekit.webhook-key-url"),
				"api.realtime.cloudflare.com");
		String pinned = text("school.classroom.realtimekit.webhook-public-key");
		if (pinned != null && !pinned.contains("BEGIN PUBLIC KEY")) {
			problem("SCHOOL_CLASSROOM_REALTIMEKIT_WEBHOOK_PUBLIC_KEY", "must be a PEM public key (-----BEGIN PUBLIC KEY-----) or unset");
		}
	}

	/**
	 * translation: the machine-translation provider. {@code none} (the default) needs nothing; {@code google} needs its API key,
	 * {@code openai} its API key and a model (no model name is a default in code); a provider's base URL is https and not
	 * localhost. Keys are never part of a message.
	 */
	private void translation() {
		String provider = lower(text("school.translation.provider"));
		if (provider == null || "none".equals(provider)) {
			return;
		}
		switch (provider) {
			case "google" -> {
				translationKey("SCHOOL_TRANSLATION_GOOGLE_API_KEY", text("school.translation.google.api-key"), "the Google Cloud Translation API key");
				translationUrl("school.translation.google.base-url", text("school.translation.google.base-url"));
			}
			case "openai" -> {
				translationKey("SCHOOL_TRANSLATION_OPENAI_API_KEY", text("school.translation.openai.api-key"), "the OpenAI API key");
				String model = text("school.translation.openai.model");
				if (model == null) {
					problem("SCHOOL_TRANSLATION_OPENAI_MODEL", "is not set (the OpenAI model that translates; there is no default)");
				}
				else if (!model.matches("^[A-Za-z0-9._:/-]{1,100}$") || containsMarker(model)) {
					problem("SCHOOL_TRANSLATION_OPENAI_MODEL", "is not a model name");
				}
				translationUrl("SCHOOL_TRANSLATION_OPENAI_BASE_URL", text("school.translation.openai.base-url"));
				String temperature = text("school.translation.openai.temperature");
				if (temperature != null) {
					try {
						double t = Double.parseDouble(temperature);
						if (t < 0 || t > 2) {
							problem("SCHOOL_TRANSLATION_OPENAI_TEMPERATURE", "must be between 0 and 2, or blank");
						}
					}
					catch (NumberFormatException ex) {
						problem("SCHOOL_TRANSLATION_OPENAI_TEMPERATURE", "must be a number between 0 and 2, or blank");
					}
				}
			}
			default -> problem("SCHOOL_TRANSLATION_PROVIDER", "must be none, google or openai");
		}
	}

	private void translationKey(String name, String key, String what) {
		if (key == null) {
			problem(name, "is not set (" + what + ", needed by SCHOOL_TRANSLATION_PROVIDER)");
		}
		else if (key.length() < 20 || containsMarker(key)) {
			problem(name, "is a documented sample, development or too short value");
		}
	}

	private void translationUrl(String name, String url) {
		if (url == null) {
			return;
		}
		if (!url.startsWith("https://")) {
			problem(name, "must be an https:// URL");
		}
		else if (hasLoopbackHost(List.of(nullToEmpty(hostOf(url))))) {
			problem(name, "points at localhost");
		}
	}

	/** A provider URL of the classroom, when overridden: https on the one allow-listed host. */
	private void classroomUrl(String name, String url, String host) {
		if (url == null) {
			return;
		}
		if (!url.startsWith("https://")) {
			problem(name, "must be an https:// URL");
		}
		else if (!host.equalsIgnoreCase(nullToEmpty(hostOf(url)))) {
			problem(name, "must be on " + host + " (the provider's allow-listed host)");
		}
	}

	private void webhookSecret(String name, String secret, String what) {
		if (secret == null) {
			problem(name, "is not set (" + what + ", at least " + MIN_WEBHOOK_SECRET_LENGTH + " random characters)");
		}
		else if (secret.length() < MIN_WEBHOOK_SECRET_LENGTH) {
			problem(name, "is too short (minimum " + MIN_WEBHOOK_SECRET_LENGTH + " characters)");
		}
		else if (containsMarker(secret)) {
			problem(name, "is a documented sample or development value; generate a random one");
		}
		else if (secret.chars().distinct().count() < 8) {
			problem(name, "has too little variety to be random; generate a random one");
		}
	}

	private void providerUrl(String name, String url) {
		if (url == null) {
			return;
		}
		if (!url.startsWith("https://")) {
			problem(name, "must be an https:// URL");
		}
		else if (hostOf(url) == null || hasLoopbackHost(List.of(nullToEmpty(hostOf(url))))) {
			problem(name, "must name a public host");
		}
	}

	private void providerCurrencies(String name, String key) {
		List<String> currencies = list(key);
		if (currencies.isEmpty()) {
			problem(name, "is not set: list the ISO 4217 codes the merchant account collects in (comma separated)");
		}
		else if (currencies.stream().anyMatch((code) -> !code.matches("^[A-Z]{3}$"))) {
			problem(name, "must be ISO 4217 codes (three capital letters), comma separated");
		}
	}

	private void storageEndpoint(String name, String value, boolean requireHttps) {
		if (requireHttps && !value.startsWith("https://")) {
			problem(name, "must be an https:// URL");
		}
		else if (!(value.startsWith("https://") || value.startsWith("http://"))) {
			problem(name, "must be an http(s) URL");
		}
		String host = hostOf(value);
		if (host != null && isLoopback(host)) {
			problem(name, "points at localhost");
		}
	}

	private void bootstrapAdmin() {
		String phone = text("school.bootstrap.admin.phone");
		String name = text("school.bootstrap.admin.name");
		if (phone != null && phone.replaceAll("\\D", "").endsWith("900000001")) {
			problem("SCHOOL_BOOTSTRAP_ADMIN_PHONE", "is the development administrator of the local profile; "
					+ "set the real first administrator explicitly");
		}
		if (name != null && "Dev Admin".equalsIgnoreCase(name)) {
			problem("SCHOOL_BOOTSTRAP_ADMIN_NAME", "is the development administrator name");
		}
	}

	private void exposure() {
		if (production()) {
			if (bool("school.security.public-metrics")) {
				problem("school.security.public-metrics", "must be false in production (Prometheus metrics "
						+ "are reached on a private network only)");
			}
			if (bool("school.security.public-api-docs")) {
				problem("school.security.public-api-docs", "must be false in production");
			}
		}
	}

	// ---------------------------------------------------------------- helpers

	private void problem(String setting, String message) {
		this.problems.add(setting + " " + message);
	}

	/** Resolved, trimmed value; {@code null} when absent, blank or a placeholder that could not be resolved. */
	private String text(String key) {
		try {
			String value = this.env.getProperty(key);
			if (value == null || value.isBlank() || value.contains("${")) {
				return null;
			}
			return value.trim();
		}
		catch (IllegalArgumentException ex) {
			return null;
		}
	}

	private boolean bool(String key) {
		String value = text(key);
		return value != null && Boolean.parseBoolean(value);
	}

	private List<String> list(String key) {
		try {
			return Binder.get(this.env)
				.bind(key, String[].class)
				.map((values) -> Arrays.stream(values).map(String::trim).filter((value) -> !value.isEmpty()).toList())
				.orElse(List.of());
		}
		catch (RuntimeException ex) {
			return List.of();
		}
	}

	private static String lower(String value) {
		return (value != null) ? value.toLowerCase(Locale.ROOT) : null;
	}

	private static String nullToEmpty(String value) {
		return (value != null) ? value : "";
	}

	private static boolean containsMarker(String value) {
		String lower = value.toLowerCase(Locale.ROOT);
		return PLACEHOLDER_MARKERS.stream().anyMatch(lower::contains);
	}

	private static boolean hasLoopbackHost(List<String> hosts) {
		return hosts.stream().anyMatch(DeploymentConfigValidator::isLoopback);
	}

	private static boolean isLoopback(String host) {
		String lower = host.toLowerCase(Locale.ROOT);
		return LOOPBACK_HOSTS.contains(lower) || lower.startsWith("127.");
	}

	private static List<String> hostsOfJdbc(String url) {
		Matcher matcher = JDBC_HOSTS.matcher(url);
		if (!matcher.find()) {
			return List.of();
		}
		List<String> hosts = new ArrayList<>();
		for (String part : matcher.group(1).split(",")) {
			String host = part;
			if (host.startsWith("[")) {
				int end = host.indexOf(']');
				host = (end > 0) ? host.substring(0, end + 1) : host;
			}
			else {
				int colon = host.indexOf(':');
				host = (colon >= 0) ? host.substring(0, colon) : host;
			}
			hosts.add(host);
		}
		return hosts;
	}

	private static String hostOf(String url) {
		try {
			return new URI(url).getHost();
		}
		catch (URISyntaxException ex) {
			return null;
		}
	}

	private static boolean isBareOrigin(String origin) {
		try {
			URI uri = new URI(origin);
			String path = uri.getRawPath();
			return uri.getHost() != null && (path == null || path.isEmpty()) && uri.getRawQuery() == null
					&& uri.getRawFragment() == null && uri.getRawUserInfo() == null;
		}
		catch (URISyntaxException ex) {
			return false;
		}
	}

}
