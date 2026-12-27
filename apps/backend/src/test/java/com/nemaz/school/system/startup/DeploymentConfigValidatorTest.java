package com.nemaz.school.system.startup;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import com.nemaz.school.system.startup.DeploymentConfigValidator.Mode;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import org.junit.jupiter.api.Test;

import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThat;

/** One test per rule of the deployed-profile pre-flight check. Secrets never appear in messages. */
class DeploymentConfigValidatorTest {

	private static final String SECRET_PEPPER = "Zm9vYmFyYmF6cXV4MTIzNDU2Nzg5MGFiY2RlZg";

	private static final String JWKS = newJwkSet(true);

	/** A made-up Send Mail token (never a real one). */
	private static final String MAIL_TOKEN = "wSsVR60k-fake-send-mail-token-9d8c7b6a5f4e3d2c1b0a";

	private static final String FORWARDED_SECRET = "Vq3mT8zLp1Xc6RbN0wKe5HyD2gJs9FuA";

	/** A valid AES-256 key (32 bytes of variety) that is not one of the keys of the repository. */
	private static final String SAFEGUARDING_KEY = java.util.Base64.getEncoder()
		.encodeToString("Q7x!mP2#vL9$kR4&tW6*zN8^bH3@cF5%".getBytes(java.nio.charset.StandardCharsets.UTF_8));

	/** Valid attendance QR secrets (32 bytes each) that are not keys of the repository. */
	private static final String ATTENDANCE_KEY = java.util.Base64.getEncoder()
		.encodeToString("Hg4!sD7#jK2$pW9&xB5*nM1^cV8@zQ3%".getBytes(java.nio.charset.StandardCharsets.UTF_8));

	private static final String ATTENDANCE_QR_KEY = java.util.Base64.getEncoder()
		.encodeToString("rT6!yU3#iO8$aS1&dF4*gH7^jL2@kZ9%".getBytes(java.nio.charset.StandardCharsets.UTF_8));

	// u51 second factor
	/** A valid key that seals TOTP secrets (32 bytes) and is not a key of the repository. */
	private static final String MFA_KEY = java.util.Base64.getEncoder()
		.encodeToString("pX3!vB8#nM2$qL7&wE4*rT9^yU1@iO6%".getBytes(java.nio.charset.StandardCharsets.UTF_8));

	/** A configuration that passes in both deployed profiles. */
	private static MockEnvironment valid(String profile) {
		MockEnvironment env = new MockEnvironment();
		env.setActiveProfiles(profile);
		env.setProperty("spring.datasource.url", "jdbc:postgresql://db.internal:5432/school");
		env.setProperty("spring.datasource.username", "school_app");
		env.setProperty("spring.datasource.password", "a-long-random-db-password");
		env.setProperty("spring.data.redis.url", "rediss://:token@redis.internal:6379");
		env.setProperty("school.cors.allowed-origins", "https://app.example.org,https://admin.example.org");
		env.setProperty("school.auth.jwt.keys", JWKS);
		env.setProperty("school.auth.otp.pepper", SECRET_PEPPER);
		env.setProperty("school.web.forwarded-ip.secret", FORWARDED_SECRET);
		env.setProperty("school.safeguarding.encryption.active-key-id", "k1");
		env.setProperty("school.safeguarding.encryption.keys.k1", SAFEGUARDING_KEY);
		// u51 second factor
		env.setProperty("school.auth.mfa.encryption.active-key-id", "k1");
		env.setProperty("school.auth.mfa.encryption.keys.k1", MFA_KEY);
		env.setProperty("school.attendance.secrets.active-key-id", "k1");
		env.setProperty("school.attendance.secrets.keys.k1", ATTENDANCE_KEY);
		env.setProperty("school.attendance.secrets.qr-key", ATTENDANCE_QR_KEY);
		env.setProperty("school.sms.provider", "console");
		env.setProperty("school.sms.allow-console", "true");
		env.setProperty("school.push.provider", "expo");
		env.setProperty("school.mail.provider", "zeptomail");
		env.setProperty("school.mail.zeptomail.token", MAIL_TOKEN);
		env.setProperty("school.mail.zeptomail.base-url", "https://api.zeptomail.eu");
		env.setProperty("school.mail.verified-domain", "mail.myschool.org");
		env.setProperty("school.mail.from", "School <no-reply@mail.myschool.org>");
		env.setProperty("school.mail.app-url", "https://app.myschool.org");
		env.setProperty("school.guardians.invite-base-url", "https://app.example.org");
		env.setProperty("school.storage.endpoint", "https://acct.r2.cloudflarestorage.com");
		env.setProperty("school.storage.bucket", "school-staging-media");
		env.setProperty("school.storage.access-key", "AKIAEXAMPLEKEYID0001");
		env.setProperty("school.storage.secret-key", "k3y-secret-value-0987654321");
		env.setProperty("school.media.scanner.provider", "clamav");
		env.setProperty("school.media.scanner.clamav.host", "clamav");
		return env;
	}

	/** Valid production configuration (SMS goes through the providers configured in the database). */
	private static MockEnvironment validProd() {
		MockEnvironment env = valid("prod");
		env.setProperty("school.sms.provider", "routed");
		env.setProperty("school.sms.allow-console", "false");
		return env;
	}

	private static List<String> problems(MockEnvironment env) {
		return DeploymentConfigValidator.validate(env);
	}

	private static List<String> problems(String profile, Consumer<MockEnvironment> change) {
		MockEnvironment env = "prod".equals(profile) ? validProd() : valid(profile);
		change.accept(env);
		return problems(env);
	}

	private static void assertSingleProblem(List<String> problems, String mentioning) {
		assertThat(problems).hasSize(1);
		assertThat(problems.getFirst()).startsWith(mentioning);
	}

	@Test
	void validStagingAndProductionConfigurationsPass() {
		assertThat(problems(valid("staging"))).isEmpty();
		assertThat(problems(validProd())).isEmpty();
	}

	@Test
	void developmentProfilesAreNotChecked() {
		for (String profile : new String[] { "local", "test" }) {
			MockEnvironment env = new MockEnvironment();
			env.setActiveProfiles(profile);
			assertThat(DeploymentConfigValidator.modeOf(env)).isEqualTo(Mode.DEVELOPMENT);
			assertThat(problems(env)).isEmpty();
		}
	}

	@Test
	void profilesAreMappedToModes() {
		assertThat(DeploymentConfigValidator.modeOf(valid("staging"))).isEqualTo(Mode.STAGING);
		assertThat(DeploymentConfigValidator.modeOf(validProd())).isEqualTo(Mode.PRODUCTION);
		assertThat(DeploymentConfigValidator.modeOf(new MockEnvironment())).isEqualTo(Mode.OTHER);
	}

	@Test
	void everyProblemIsReportedAtOnce() {
		MockEnvironment env = new MockEnvironment();
		env.setActiveProfiles("staging");
		List<String> problems = problems(env);
		assertThat(problems).anyMatch((p) -> p.startsWith("DB_URL"))
			.anyMatch((p) -> p.startsWith("DB_USERNAME"))
			.anyMatch((p) -> p.startsWith("DB_PASSWORD"))
			.anyMatch((p) -> p.startsWith("REDIS_URL"))
			.anyMatch((p) -> p.startsWith("CORS_ALLOWED_ORIGINS"))
			.anyMatch((p) -> p.startsWith("SCHOOL_AUTH_JWT_KEYS"))
			.anyMatch((p) -> p.startsWith("SCHOOL_AUTH_OTP_PEPPER"))
			.anyMatch((p) -> p.startsWith("SCHOOL_WEB_FORWARDED_IP_SECRET"))
			.anyMatch((p) -> p.startsWith("SCHOOL_SAFEGUARDING_ENCRYPTION_KEYS_K1"))
			.anyMatch((p) -> p.startsWith("SCHOOL_SAFEGUARDING_ENCRYPTION_ACTIVE_KEY_ID"))
			.anyMatch((p) -> p.startsWith("SCHOOL_ATTENDANCE_SECRETS_KEYS_K1"))
			.anyMatch((p) -> p.startsWith("SCHOOL_ATTENDANCE_SECRETS_ACTIVE_KEY_ID"))
			.anyMatch((p) -> p.startsWith("SCHOOL_ATTENDANCE_SECRETS_QR_KEY"))
			.anyMatch((p) -> p.startsWith("SCHOOL_SMS_PROVIDER"))
			.anyMatch((p) -> p.startsWith("SCHOOL_PUSH_PROVIDER"))
			.anyMatch((p) -> p.startsWith("SCHOOL_GUARDIANS_INVITE_BASE_URL"))
			.anyMatch((p) -> p.startsWith("SCHOOL_STORAGE_ENDPOINT"))
			.anyMatch((p) -> p.startsWith("SCHOOL_STORAGE_BUCKET"))
			.anyMatch((p) -> p.startsWith("SCHOOL_STORAGE_ACCESS_KEY"))
			.anyMatch((p) -> p.startsWith("SCHOOL_STORAGE_SECRET_KEY"))
			.anyMatch((p) -> p.startsWith("SCHOOL_MEDIA_SCANNER_PROVIDER"));
	}

	@Test
	void unresolvedPlaceholdersCountAsMissing() {
		for (String profile : new String[] { "staging", "prod" }) {
			assertSingleProblem(problems(profile, (env) -> env.setProperty("spring.datasource.url", "${DB_URL}")),
					"DB_URL is not set");
		}
	}

	// ---------------------------------------------------------------- database

	@Test
	void databaseSettingsAreRequired() {
		assertSingleProblem(problems("staging", (env) -> env.withProperty("spring.datasource.username", "")),
				"DB_USERNAME");
		assertSingleProblem(problems("staging", (env) -> env.withProperty("spring.datasource.password", " ")),
				"DB_PASSWORD");
	}

	@Test
	void databaseUrlMustBePostgresAndNotLocalhost() {
		assertSingleProblem(problems("prod", (env) -> env.setProperty("spring.datasource.url", "jdbc:mysql://db/x")),
				"DB_URL must be a PostgreSQL");
		for (String url : new String[] { "jdbc:postgresql://localhost:5442/school",
				"jdbc:postgresql://127.0.0.1/school", "jdbc:postgresql://[::1]:5432/school",
				"jdbc:postgresql://host.docker.internal/school", "jdbc:postgresql://db1:5432,localhost:5432/school" }) {
			assertSingleProblem(problems("prod", (env) -> env.setProperty("spring.datasource.url", url)),
					"DB_URL points at localhost");
		}
	}

	@Test
	void developmentDatabaseCredentialsAreRefused() {
		for (String password : new String[] { "school", "postgres", "Password", "changeme" }) {
			assertSingleProblem(
					problems("staging", (env) -> env.setProperty("spring.datasource.password", password)),
					"DB_PASSWORD is a default");
		}
		assertSingleProblem(problems("staging", (env) -> {
			env.setProperty("spring.datasource.username", "same-as-password-1");
			env.setProperty("spring.datasource.password", "same-as-password-1");
		}), "DB_PASSWORD is a default");
		assertSingleProblem(problems("staging", (env) -> env.setProperty("spring.datasource.password", "short1")),
				"DB_PASSWORD is too short");
	}

	// ------------------------------------------------------------------- redis

	@Test
	void redisUrlIsRequiredInDeployedProfiles() {
		assertSingleProblem(problems("staging", (env) -> env.setProperty("spring.data.redis.url", "")), "REDIS_URL");
		assertSingleProblem(problems("prod", (env) -> env.setProperty("spring.data.redis.url", "")), "REDIS_URL");
	}

	@Test
	void redisUrlMustBeRedisAndNotLocalhost() {
		assertSingleProblem(problems("prod", (env) -> env.setProperty("spring.data.redis.url", "http://r:6379")),
				"REDIS_URL must start with");
		assertSingleProblem(
				problems("staging", (env) -> env.setProperty("spring.data.redis.url", "redis://localhost:6390")),
				"REDIS_URL points at localhost");
	}

	@Test
	void profileWithoutDeploymentNameStillRefusesTheRedisLocalhostFallback() {
		MockEnvironment env = new MockEnvironment();
		env.setProperty("spring.datasource.url", "jdbc:postgresql://db:5432/school");
		env.setProperty("spring.datasource.username", "u");
		env.setProperty("spring.datasource.password", "p");
		assertSingleProblem(problems(env), "REDIS_URL");
		env.setProperty("spring.data.redis.url", "redis://redis:6379");
		assertThat(problems(env)).isEmpty();
		// a bare `docker run` against services on the host (README) is not a deployed profile: localhost is fine
		env.setProperty("spring.data.redis.url", "redis://host.docker.internal:6390");
		env.setProperty("spring.datasource.url", "jdbc:postgresql://host.docker.internal:5442/school");
		assertThat(problems(env)).isEmpty();
	}

	// -------------------------------------------------------------------- cors

	@Test
	void corsOriginsMustBeNonEmptyHttpsAndExact() {
		assertSingleProblem(problems("staging", (env) -> env.setProperty("school.cors.allowed-origins", "")),
				"CORS_ALLOWED_ORIGINS is empty");
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.cors.allowed-origins", "*")),
				"CORS_ALLOWED_ORIGINS must not contain a wildcard");
		assertSingleProblem(
				problems("prod", (env) -> env.setProperty("school.cors.allowed-origins", "https://*.example.org")),
				"CORS_ALLOWED_ORIGINS must not contain a wildcard");
		assertSingleProblem(
				problems("prod", (env) -> env.setProperty("school.cors.allowed-origins", "http://app.example.org")),
				"CORS_ALLOWED_ORIGINS every origin must use https");
		assertSingleProblem(problems("staging",
				(env) -> env.setProperty("school.cors.allowed-origins", "https://app.example.org,http://localhost:3100")),
				"CORS_ALLOWED_ORIGINS every origin must use https");
		assertSingleProblem(
				problems("prod", (env) -> env.setProperty("school.cors.allowed-origins", "https://app.example.org/")),
				"CORS_ALLOWED_ORIGINS origins must be scheme and host only");
	}

	// --------------------------------------------------------------------- jwt

	@Test
	void jwtKeysMustBeAValidSetWithAPrivateFirstKey() {
		assertSingleProblem(problems("staging", (env) -> env.setProperty("school.auth.jwt.keys", "")),
				"SCHOOL_AUTH_JWT_KEYS is not set");
		assertSingleProblem(problems("staging", (env) -> env.setProperty("school.auth.jwt.keys", "not json")),
				"SCHOOL_AUTH_JWT_KEYS is not a valid JWK Set");
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.auth.jwt.keys", "{\"keys\":[]}")),
				"SCHOOL_AUTH_JWT_KEYS contains no keys");
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.auth.jwt.keys", newJwkSet(false))),
				"SCHOOL_AUTH_JWT_KEYS the first key signs");
	}

	@Test
	void jwtKeyRotationSetWithPublicOldKeyIsAccepted() throws Exception {
		ECKey fresh = newKey(true);
		ECKey old = newKey(false);
		String set = new JWKSet(List.of(fresh, old)).toString(false);
		assertThat(problems("prod", (env) -> env.setProperty("school.auth.jwt.keys", set))).isEmpty();
	}

	@Test
	void jwtKeysOfAnotherCurveAreRefused() throws Exception {
		ECKey p384 = new ECKeyGenerator(Curve.P_384).keyID("k").generate();
		String set = new JWKSet(p384).toString(false);
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.auth.jwt.keys", set)),
				"SCHOOL_AUTH_JWT_KEYS key 1 is not an EC P-256 key");
	}

	@Test
	void ephemeralKeyIsRefused() {
		assertSingleProblem(problems("staging", (env) -> env.setProperty("school.auth.jwt.allow-ephemeral-key", "true")),
				"school.auth.jwt.allow-ephemeral-key");
	}

	// ------------------------------------------------------------------ pepper

	@Test
	void theWebForwardedIpSecretIsRequiredInProductionAlways() {
		for (String unset : new String[] { "", "${SCHOOL_WEB_FORWARDED_IP_SECRET}" }) {
			assertSingleProblem(problems("prod", (env) -> env.setProperty("school.web.forwarded-ip.secret", unset)),
					"SCHOOL_WEB_FORWARDED_IP_SECRET is not set");
			// the staging escape does not apply to production
			assertSingleProblem(problems("prod", (env) -> {
				env.setProperty("school.web.forwarded-ip.secret", unset);
				env.setProperty("school.web.forwarded-ip.allow-unset", "true");
			}), "SCHOOL_WEB_FORWARDED_IP_SECRET is not set");
		}
	}

	@Test
	void theWebForwardedIpSecretIsRequiredInStagingUnlessExplicitlyAllowedToBeUnset() {
		assertSingleProblem(problems("staging", (env) -> env.setProperty("school.web.forwarded-ip.secret", "")),
				"SCHOOL_WEB_FORWARDED_IP_SECRET is not set");
		assertSingleProblem(problems("staging", (env) -> {
			env.setProperty("school.web.forwarded-ip.secret", "");
			env.setProperty("school.web.forwarded-ip.allow-unset", "false");
		}), "SCHOOL_WEB_FORWARDED_IP_SECRET is not set");
		assertThat(problems("staging", (env) -> {
			env.setProperty("school.web.forwarded-ip.secret", "");
			env.setProperty("school.web.forwarded-ip.allow-unset", "true");
		})).isEmpty();
		// the escape never excuses a bad value
		assertSingleProblem(problems("staging", (env) -> {
			env.setProperty("school.web.forwarded-ip.secret", "q9Zx7Lm2Vb8Nc4");
			env.setProperty("school.web.forwarded-ip.allow-unset", "true");
		}), "SCHOOL_WEB_FORWARDED_IP_SECRET is too short");
	}

	@Test
	void theWebForwardedIpSecretNeedsLengthAndVariety() {
		for (String profile : new String[] { "staging", "prod" }) {
			assertThat(problems(profile, (env) -> env.setProperty("school.web.forwarded-ip.secret", SECRET_PEPPER + "Xy7"))).isEmpty();
			assertSingleProblem(problems(profile, (env) -> env.setProperty("school.web.forwarded-ip.secret", "q9Zx7Lm2Vb8Nc4")),
					"SCHOOL_WEB_FORWARDED_IP_SECRET is too short");
			assertSingleProblem(problems(profile, (env) -> env.setProperty("school.web.forwarded-ip.secret", "a".repeat(40))),
					"SCHOOL_WEB_FORWARDED_IP_SECRET has too little variety");
			assertSingleProblem(problems(profile,
					(env) -> env.setProperty("school.web.forwarded-ip.secret", "test-web-forwarded-ip-secret-not-a-secret-0123456789")),
					"SCHOOL_WEB_FORWARDED_IP_SECRET is a documented sample");
		}
		// the message never repeats the value
		assertThat(problems("prod", (env) -> env.setProperty("school.web.forwarded-ip.secret", "shortSecretValue1")).toString())
			.doesNotContain("shortSecretValue1");
	}

	@Test
	void pepperNeedsLengthAndMustNotBeASampleValue() {
		assertSingleProblem(problems("staging", (env) -> env.setProperty("school.auth.otp.pepper", "")),
				"SCHOOL_AUTH_OTP_PEPPER is not set");
		assertSingleProblem(problems("staging", (env) -> env.setProperty("school.auth.otp.pepper", "q9Zx7Lm2Vb8Nc4")),
				"SCHOOL_AUTH_OTP_PEPPER is too short");
		for (String sample : new String[] { "local-development-pepper-not-a-secret-0123456789",
				"test-pepper-not-a-secret-0123456789abcdef", "change-me-to-a-long-random-secret-0123456789",
				"my-own-CHANGEME-pepper-value-abcdefghijk1" }) {
			assertSingleProblem(problems("prod", (env) -> env.setProperty("school.auth.otp.pepper", sample)),
					"SCHOOL_AUTH_OTP_PEPPER is a documented sample");
		}
		assertSingleProblem(
				problems("prod", (env) -> env.setProperty("school.auth.otp.pepper", "a".repeat(40))),
				"SCHOOL_AUTH_OTP_PEPPER has too little variety");
	}

	// --------------------------------------------------------------- providers

	@Test
	void routedSmsIsTheDeployedProviderAndRefusesInsecureUrls() {
		assertThat(problems("prod", (env) -> env.setProperty("school.sms.provider", "routed"))).isEmpty();
		assertThat(problems("staging", (env) -> env.setProperty("school.sms.provider", "routed"))).isEmpty();
		assertSingleProblem(problems("prod", (env) -> {
			env.setProperty("school.sms.provider", "routed");
			env.setProperty("school.sms.allow-insecure-urls", "true");
		}), "SCHOOL_SMS_ALLOW_INSECURE_URLS");
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.sms.provider", "africastalking")),
				"SCHOOL_SMS_PROVIDER must be 'routed'");
	}

	@Test
	void consoleSmsIsRefusedInProductionAndNeedsAnExplicitFlagInStaging() {
		assertSingleProblem(problems("prod", (env) -> {
			env.setProperty("school.sms.provider", "console");
			env.setProperty("school.sms.allow-console", "true");
		}), "SCHOOL_SMS_PROVIDER 'console'");
		assertSingleProblem(problems("staging", (env) -> env.setProperty("school.sms.allow-console", "false")),
				"SCHOOL_SMS_PROVIDER 'console' in staging");
		assertThat(problems("staging", (env) -> env.setProperty("school.sms.allow-console", "true"))).isEmpty();
		assertSingleProblem(problems("staging", (env) -> env.setProperty("school.sms.provider", "")),
				"SCHOOL_SMS_PROVIDER is not set");
	}

	@Test
	void aDeployedProfileNeedsARealMalwareScanner() {
		// production never runs without a scanner (not set means "none": the default of application.yaml)
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.media.scanner.provider", "none")),
				"SCHOOL_MEDIA_SCANNER_PROVIDER is 'none' or not set");
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.media.scanner.provider", "")),
				"SCHOOL_MEDIA_SCANNER_PROVIDER is 'none' or not set");
		assertSingleProblem(problems("prod", (env) -> {
			env.setProperty("school.media.scanner.provider", "none");
			env.setProperty("school.media.scanner.allow-none", "true");
		}), "SCHOOL_MEDIA_SCANNER_PROVIDER is 'none' or not set");
		// staging needs the explicit flag (fake data only)
		assertSingleProblem(problems("staging", (env) -> env.setProperty("school.media.scanner.provider", "none")),
				"SCHOOL_MEDIA_SCANNER_PROVIDER is 'none' or not set");
		assertThat(problems("staging", (env) -> {
			env.setProperty("school.media.scanner.provider", "none");
			env.setProperty("school.media.scanner.allow-none", "true");
		})).isEmpty();
		// clamav needs a host that is not this container
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.media.scanner.clamav.host", "")),
				"SCHOOL_MEDIA_SCANNER_CLAMAV_HOST is not set");
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.media.scanner.clamav.host", "localhost")),
				"SCHOOL_MEDIA_SCANNER_CLAMAV_HOST points at localhost");
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.media.scanner.clamav.port", "99999")),
				"SCHOOL_MEDIA_SCANNER_CLAMAV_PORT");
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.media.scanner.clamav.port", "abc")),
				"SCHOOL_MEDIA_SCANNER_CLAMAV_PORT");
		assertThat(problems("prod", (env) -> env.setProperty("school.media.scanner.clamav.port", "3310"))).isEmpty();
		// a typo must not leave documents unscanned
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.media.scanner.provider", "clamva")),
				"SCHOOL_MEDIA_SCANNER_PROVIDER must be");
	}

	/** A well-formed (but meaningless) pair: 65 and 32 bytes of base64url, not the development key. */
	private static void webPush(MockEnvironment env, String publicKey, String privateKey, String subject) {
		env.setProperty("school.push.webpush.vapid-public-key", publicKey);
		env.setProperty("school.push.webpush.vapid-private-key", privateKey);
		env.setProperty("school.push.webpush.subject", subject);
	}

	private static final String PUBLIC_65 = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[65]);

	private static final String PRIVATE_32 = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[32]);

	@Test
	void browserPushIsOptionalButAConfiguredPairMustBeWellFormedAndNotTheRepositoryKey() {
		// off: nothing to check
		assertThat(problems("prod", (env) -> {
		})).isEmpty();
		assertThat(problems("prod", (env) -> webPush(env, PUBLIC_65, PRIVATE_32, "mailto:ops@school.example"))).isEmpty();
		assertThat(problems("staging", (env) -> webPush(env, PUBLIC_65, PRIVATE_32, "https://school.example/contact")))
			.isEmpty();
		// half a pair
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.push.webpush.vapid-public-key", PUBLIC_65)),
				"SCHOOL_PUSH_WEBPUSH_VAPID_PUBLIC_KEY and SCHOOL_PUSH_WEBPUSH_VAPID_PRIVATE_KEY must be set together");
		// the development pair of application-local.yaml is public
		assertSingleProblem(problems("prod", (env) -> webPush(env,
				"BBmB_e8GfENheH0Z4nlMQehWsBfX_KocGme7D5WVz1HlvRSyr1ac0ZwNrvFTPaZfFm5DnL19xVXnVqPh_6fe-8k", PRIVATE_32,
				"mailto:ops@school.example")), "SCHOOL_PUSH_WEBPUSH_VAPID_PUBLIC_KEY is the development key");
		// wrong lengths, a missing or unusable subject
		assertSingleProblem(problems("prod", (env) -> webPush(env, "AAAA", PRIVATE_32, "mailto:ops@school.example")),
				"SCHOOL_PUSH_WEBPUSH_VAPID_PUBLIC_KEY must be the 65 byte");
		assertSingleProblem(problems("prod", (env) -> webPush(env, PUBLIC_65, "AAAA", "mailto:ops@school.example")),
				"SCHOOL_PUSH_WEBPUSH_VAPID_PRIVATE_KEY must be the 32 byte");
		assertSingleProblem(problems("prod", (env) -> webPush(env, PUBLIC_65, PRIVATE_32, "ops@school.example")),
				"SCHOOL_PUSH_WEBPUSH_SUBJECT must be");
		assertSingleProblem(problems("prod", (env) -> webPush(env, PUBLIC_65, PRIVATE_32, "http://school.example")),
				"SCHOOL_PUSH_WEBPUSH_SUBJECT must be");
		// a problem never echoes the key
		assertThat(String.join("\n", problems("prod", (env) -> webPush(env, "not base64!", PRIVATE_32, "mailto:a@b.example"))))
			.doesNotContain("not base64!");
	}

	@Test
	void theMailProviderMustBeNamedAndSmtpIsRefusedInEveryDeployedProfile() {
		for (String profile : List.of("staging", "prod")) {
			assertSingleProblem(problems(profile, (env) -> env.setProperty("school.mail.provider", "")),
					"SCHOOL_MAIL_PROVIDER is not set");
			assertSingleProblem(problems(profile, (env) -> env.setProperty("school.mail.provider", "smtp")),
					"SCHOOL_MAIL_PROVIDER 'smtp'");
			assertSingleProblem(problems(profile, (env) -> env.setProperty("school.mail.provider", "sendgrid")),
					"SCHOOL_MAIL_PROVIDER must be");
			// an explicit "none" is a decision (no e-mail), not a mistake
			assertThat(problems(profile, (env) -> env.setProperty("school.mail.provider", "none"))).isEmpty();
		}
	}

	@Test
	void zeptoMailNeedsTheTokenAHttpsHostAndASenderOnTheVerifiedDomain() {
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.mail.zeptomail.token", "")),
				"SCHOOL_MAIL_ZEPTOMAIL_TOKEN is not set");
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.mail.zeptomail.token", "short")),
				"SCHOOL_MAIL_ZEPTOMAIL_TOKEN is too short");
		assertSingleProblem(problems("staging", (env) -> env.setProperty("school.mail.zeptomail.base-url", "http://api.zeptomail.com")),
				"SCHOOL_MAIL_ZEPTOMAIL_BASE_URL must be an https");
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.mail.zeptomail.base-url", "https://localhost:9")),
				"SCHOOL_MAIL_ZEPTOMAIL_BASE_URL must name a public host");
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.mail.verified-domain", "")),
				"SCHOOL_MAIL_VERIFIED_DOMAIN is not set");
		// the sender must be on the verified domain (a subdomain is fine), never the placeholder of the defaults
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.mail.from", "School <no-reply@other.org>")),
				"SCHOOL_MAIL_FROM must be an address on SCHOOL_MAIL_VERIFIED_DOMAIN");
		assertThat(problems("prod", (env) -> env.setProperty("school.mail.from", "no-reply@news.mail.myschool.org"))).isEmpty();
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.mail.from", "School <no-reply@school.local>")),
				"SCHOOL_MAIL_FROM is a placeholder");
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.mail.from", "not an address")),
				"SCHOOL_MAIL_FROM is not set to a valid sender");
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.mail.bounce-address", "bounce@other.org")),
				"SCHOOL_MAIL_BOUNCE_ADDRESS must be on");
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.mail.app-url", "http://app.myschool.org")),
				"SCHOOL_MAIL_APP_URL must be a public https");
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.mail.zeptomail.webhook-key", "tiny")),
				"SCHOOL_MAIL_ZEPTOMAIL_WEBHOOK_KEY is too short");
	}

	@Test
	void theMailTokenIsNeverPartOfAMessage() {
		MockEnvironment env = validProd();
		env.setProperty("school.mail.verified-domain", "");
		env.setProperty("school.mail.zeptomail.webhook-key", "tiny-but-secret");
		assertThat(String.join("\n", problems(env))).doesNotContain(MAIL_TOKEN).doesNotContain("tiny-but-secret");
		MockEnvironment shortToken = validProd();
		shortToken.setProperty("school.mail.zeptomail.token", "shorttokenvalue");
		assertThat(String.join("\n", problems(shortToken))).doesNotContain("shorttokenvalue");
	}

	@Test
	void logPushIsRefusedInProductionAndNeedsAnExplicitFlagInStaging() {
		assertSingleProblem(problems("prod", (env) -> {
			env.setProperty("school.push.provider", "log");
			env.setProperty("school.push.allow-log", "true");
		}), "SCHOOL_PUSH_PROVIDER 'log'");
		assertSingleProblem(problems("staging", (env) -> env.setProperty("school.push.provider", "log")),
				"SCHOOL_PUSH_PROVIDER 'log' in staging");
		assertThat(problems("staging", (env) -> {
			env.setProperty("school.push.provider", "log");
			env.setProperty("school.push.allow-log", "true");
		})).isEmpty();
		assertSingleProblem(problems("staging", (env) -> env.setProperty("school.push.provider", "fcm")),
				"SCHOOL_PUSH_PROVIDER must be");
		assertSingleProblem(problems("staging", (env) -> env.setProperty("school.push.provider", "")),
				"SCHOOL_PUSH_PROVIDER is not set");
	}

	@Test
	void inviteBaseUrlMustBeHttpsAndPublic() {
		assertSingleProblem(
				problems("staging", (env) -> env.setProperty("school.guardians.invite-base-url", "http://app.example.org")),
				"SCHOOL_GUARDIANS_INVITE_BASE_URL must be an https");
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.guardians.invite-base-url", "")),
				"SCHOOL_GUARDIANS_INVITE_BASE_URL is not set");
		assertSingleProblem(problems("prod",
				(env) -> env.setProperty("school.guardians.invite-base-url", "https://localhost:3100")),
				"SCHOOL_GUARDIANS_INVITE_BASE_URL points at localhost");
	}

	// ----------------------------------------------------------------- storage

	@Test
	void storageSettingsAreRequired() {
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.storage.endpoint", "")),
				"SCHOOL_STORAGE_ENDPOINT is not set");
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.storage.bucket", "")),
				"SCHOOL_STORAGE_BUCKET is not set");
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.storage.access-key", "")),
				"SCHOOL_STORAGE_ACCESS_KEY is not set");
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.storage.secret-key", "")),
				"SCHOOL_STORAGE_SECRET_KEY is not set");
	}

	@Test
	void storageMustNotUseLocalhostOrDevelopmentCredentialsOrCreateBuckets() {
		assertThat(problems("staging", (env) -> env.setProperty("school.storage.endpoint", "http://localhost:8343")))
			.hasSize(2)
			.allMatch((p) -> p.startsWith("SCHOOL_STORAGE_ENDPOINT") || p.startsWith("SCHOOL_STORAGE_PUBLIC_ENDPOINT"));
		assertSingleProblem(problems("prod", (env) -> {
			env.setProperty("school.storage.public-endpoint", "https://127.0.0.1:8343");
		}), "SCHOOL_STORAGE_PUBLIC_ENDPOINT points at localhost");
		assertSingleProblem(problems("staging", (env) -> env.setProperty("school.storage.access-key", "school-dev")),
				"SCHOOL_STORAGE_ACCESS_KEY is the development");
		assertSingleProblem(
				problems("staging", (env) -> env.setProperty("school.storage.secret-key", "school-dev-secret")),
				"SCHOOL_STORAGE_SECRET_KEY is the development");
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.storage.bucket", "school-media-dev")),
				"SCHOOL_STORAGE_BUCKET is a development");
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.storage.create-bucket", "true")),
				"SCHOOL_STORAGE_CREATE_BUCKET must be false");
	}

	@Test
	void presignedUrlHostMustBePublicHttpsEvenWhenTheInternalEndpointIsHttp() {
		// single-VM staging: the backend reaches the store on a private http address, clients use the public one
		assertThat(problems("staging", (env) -> {
			env.setProperty("school.storage.endpoint", "http://seaweed:8333");
			env.setProperty("school.storage.public-endpoint", "https://media.example.org");
		})).isEmpty();
		assertSingleProblem(problems("staging", (env) -> env.setProperty("school.storage.endpoint", "http://seaweed:8333")),
				"SCHOOL_STORAGE_PUBLIC_ENDPOINT is not set");
		// production: the internal endpoint must be https as well
		assertSingleProblem(problems("prod", (env) -> {
			env.setProperty("school.storage.endpoint", "http://store.internal:8333");
			env.setProperty("school.storage.public-endpoint", "https://media.example.org");
		}), "SCHOOL_STORAGE_ENDPOINT must be an https");
	}

	// ----------------------------------------------------- development leftovers

	@Test
	void localProfileMayNotBeCombinedWithADeployedProfile() {
		MockEnvironment env = valid("staging");
		env.setActiveProfiles("staging", "local");
		assertSingleProblem(problems(env), "spring.profiles.active");
	}

	@Test
	void devAdminBootstrapIsRefused() {
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.bootstrap.admin.phone", "+251900000001")),
				"SCHOOL_BOOTSTRAP_ADMIN_PHONE");
		assertSingleProblem(problems("staging", (env) -> env.setProperty("school.bootstrap.admin.name", "Dev Admin")),
				"SCHOOL_BOOTSTRAP_ADMIN_NAME");
		assertThat(problems("prod", (env) -> {
			env.setProperty("school.bootstrap.admin.phone", "+251911223344");
			env.setProperty("school.bootstrap.admin.name", "Platform administrator");
		})).isEmpty();
	}

	@Test
	void productionMustNotExposeMetricsOrApiDocsPublicly() {
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.security.public-metrics", "true")),
				"school.security.public-metrics");
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.security.public-api-docs", "true")),
				"school.security.public-api-docs");
		assertThat(problems("staging", (env) -> env.setProperty("school.security.public-api-docs", "true"))).isEmpty();
	}

	@Test
	void secretValuesAreNeverPartOfAMessage() {
		MockEnvironment env = valid("staging");
		env.setProperty("spring.datasource.password", "school");
		env.setProperty("school.auth.otp.pepper", "local-development-pepper-not-a-secret-0123456789");
		env.setProperty("school.storage.secret-key", "school-dev-secret");
		env.setProperty("school.auth.jwt.keys", "{\"kty\":\"garbage-private-material\"}");
		String all = String.join("\n", problems(env));
		assertThat(all).doesNotContain("local-development-pepper")
			.doesNotContain("school-dev-secret")
			.doesNotContain("garbage-private-material")
			.doesNotContain("password=school");
	}

	// ------------------------------------------------ t1 report cards (M41): document verification keys

	@Test
	void theDocumentKeysAreOptionalButAConfiguredKeyMustBeARealOne() {
		// nothing configured: the module ships switched off, so a deployment without it starts
		assertThat(problems("prod", (env) -> {
		})).isEmpty();
		String fresh = java.util.Base64.getEncoder().encodeToString("0123456789abcdefghijklmnopqrstuv".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
		Consumer<MockEnvironment> configured = (env) -> {
			env.setProperty("school.documents.secrets.active-key-id", "k1");
			env.setProperty("school.documents.secrets.keys.k1", fresh);
			env.setProperty("school.documents.verify-base-url", "https://app.school.example");
		};
		assertThat(problems("prod", configured)).isEmpty();
		// application-local.yaml and application-test.yaml
		for (String key : new String[] { "x1l1x5VjNm5oXdT6PVQFGnla71+NwAxCmhWTj99XH+A=",
				"RW7BKlaJTn9pwXpGtPjKlxFpM9j80jHrNfJRvPtUyFw=", "Y2RCKlWItVa8zFy8QRdfHOc6mCiKu6YU8UEe1uJXjXU=" }) {
			List<String> problems = problems("prod", configured.andThen((env) -> env.setProperty("school.documents.secrets.keys.k1", key)));
			assertSingleProblem(problems, "SCHOOL_DOCUMENTS_SECRETS_KEYS_K1 is a development or test key");
			assertThat(problems.getFirst()).doesNotContain(key);
		}
		assertSingleProblem(problems("staging", configured.andThen((env) -> env.setProperty("school.documents.secrets.active-key-id", "k9"))),
				"SCHOOL_DOCUMENTS_SECRETS_ACTIVE_KEY_ID must name");
		assertSingleProblem(problems("prod", configured.andThen((env) -> env.setProperty("school.documents.verify-base-url", "http://localhost:3100"))),
				"SCHOOL_DOCUMENTS_VERIFY_BASE_URL");
	}

	// ------------------------------------------------ attendance QR secrets (M7e)

	@Test
	void theAttendanceQrSecretsAreRequiredInDeployedProfiles() {
		for (String profile : new String[] { "staging", "prod" }) {
			assertSingleProblem(problems(profile, (env) -> env.setProperty("school.attendance.secrets.keys.k1", "")),
					"SCHOOL_ATTENDANCE_SECRETS_KEYS_K1 is not set");
			assertSingleProblem(problems(profile, (env) -> env.setProperty("school.attendance.secrets.active-key-id", "")),
					"SCHOOL_ATTENDANCE_SECRETS_ACTIVE_KEY_ID is not set");
			assertSingleProblem(problems(profile, (env) -> env.setProperty("school.attendance.secrets.active-key-id", "k9")),
					"SCHOOL_ATTENDANCE_SECRETS_ACTIVE_KEY_ID names a key that is not configured");
			assertSingleProblem(problems(profile, (env) -> env.setProperty("school.attendance.secrets.qr-key", "")),
					"SCHOOL_ATTENDANCE_SECRETS_QR_KEY is not set");
		}
	}

	@Test
	void theAttendanceKeysThatShipInTheRepositoryAreRefusedAndNeverPrinted() {
		// application-local.yaml (key and QR key) and application-test.yaml
		for (String key : new String[] { "Hf9wPtZqZ8P5OV7B9Mok7tIpN72WnK1OVDcjtLwgMRA=",
				"6hFNRriTkGy3V2iYiHYqwAjOttPd7WiG+Iymfduxxlg=", "7e+HlmBvZ51mlWtawaTop83ghsWRxYWjkpvTtcRRrFQ=",
				"FeQupzK7Ifab2dnmv6jYZGFQ+zM9miuCaTETqNihN0I=" }) {
			List<String> credential = problems("prod", (env) -> env.setProperty("school.attendance.secrets.keys.k1", key));
			assertSingleProblem(credential, "SCHOOL_ATTENDANCE_SECRETS_KEYS_K1 is a development or test key");
			assertThat(credential.getFirst()).doesNotContain(key);
			List<String> qr = problems("prod", (env) -> env.setProperty("school.attendance.secrets.qr-key", key));
			assertSingleProblem(qr, "SCHOOL_ATTENDANCE_SECRETS_QR_KEY is a development or test key");
			assertThat(qr.getFirst()).doesNotContain(key);
		}
		assertSingleProblem(problems("staging", (env) -> env.setProperty("school.attendance.secrets.qr-key", "not base64!")),
				"SCHOOL_ATTENDANCE_SECRETS_QR_KEY is not valid base64");
		assertSingleProblem(problems("staging", (env) -> env.setProperty("school.attendance.secrets.keys.k1",
				java.util.Base64.getEncoder().encodeToString(new byte[16]))), "SCHOOL_ATTENDANCE_SECRETS_KEYS_K1 must be 32 bytes");
		assertSingleProblem(problems("staging", (env) -> env.setProperty("school.attendance.secrets.keys.k1",
				java.util.Base64.getEncoder().encodeToString(new byte[32]))), "SCHOOL_ATTENDANCE_SECRETS_KEYS_K1 has too little variety");
		// a second valid key (rotation overlap) and an unset slot are fine
		assertThat(problems("prod", (env) -> env.setProperty("school.attendance.secrets.keys.k2",
				java.util.Base64.getEncoder().encodeToString("L6y#nB1$xC7&vM3*qZ9^wK5@eR2%tH8!".getBytes())))).isEmpty();
		assertThat(problems("prod", (env) -> env.setProperty("school.attendance.secrets.keys.k2", ""))).isEmpty();
	}

	// ------------------------------------------------ u51 second factor

	@Test
	void aSecondFactorKeyIsRequiredInDeployedProfilesAndProductionKeepsTheEnforcementOn() {
		for (String profile : new String[] { "staging", "prod" }) {
			assertSingleProblem(problems(profile, (env) -> env.setProperty("school.auth.mfa.encryption.keys.k1", "")),
					"SCHOOL_AUTH_MFA_ENCRYPTION_KEYS_K1 is not set");
			assertSingleProblem(problems(profile, (env) -> env.setProperty("school.auth.mfa.encryption.active-key-id", "")),
					"SCHOOL_AUTH_MFA_ENCRYPTION_ACTIVE_KEY_ID is not set");
			assertSingleProblem(problems(profile, (env) -> env.setProperty("school.auth.mfa.encryption.active-key-id", "k9")),
					"SCHOOL_AUTH_MFA_ENCRYPTION_ACTIVE_KEY_ID names a key that is not configured");
		}
		for (String key : new String[] { "HkqhgikDNBVy3rqRZjFy49zzcVsdIQadoS96EQzVamg=", "QbnSk3gsxUxdjDcmaG0FY4QSbIDb6jEWRtParbk8DBE=" }) {
			List<String> problems = problems("prod", (env) -> env.setProperty("school.auth.mfa.encryption.keys.k1", key));
			assertSingleProblem(problems, "SCHOOL_AUTH_MFA_ENCRYPTION_KEYS_K1 is a development or test key");
			assertThat(problems.getFirst()).doesNotContain(key);
		}
		assertSingleProblem(problems("staging", (env) -> env.setProperty("school.auth.mfa.encryption.keys.k1",
				java.util.Base64.getEncoder().encodeToString(new byte[16]))), "SCHOOL_AUTH_MFA_ENCRYPTION_KEYS_K1 must be 32 bytes");
		// the enforcement: production refuses to switch it off, staging may (a trial)
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.auth.mfa.enforce", "false")),
				"SCHOOL_AUTH_MFA_ENFORCE must not be false in production");
		assertThat(problems("staging", (env) -> env.setProperty("school.auth.mfa.enforce", "false"))).isEmpty();
		assertThat(problems("prod", (env) -> env.setProperty("school.auth.mfa.enforce", "true"))).isEmpty();
	}

	@Test
	void productionRefusesToLetAdministratorPasswordsStayUnchanged() {
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.auth.password.enforce-must-change", "false")),
				"SCHOOL_AUTH_PASSWORD_ENFORCE_MUST_CHANGE must not be false in production");
		assertThat(problems("staging", (env) -> env.setProperty("school.auth.password.enforce-must-change", "false"))).isEmpty();
		assertThat(problems("prod", (env) -> env.setProperty("school.auth.password.enforce-must-change", "true"))).isEmpty();
	}

	// ------------------------------------------------ safeguarding encryption keys

	@Test
	void aSafeguardingEncryptionKeyIsRequiredInDeployedProfiles() {
		for (String profile : new String[] { "staging", "prod" }) {
			assertSingleProblem(problems(profile, (env) -> env.setProperty("school.safeguarding.encryption.keys.k1", "")),
					"SCHOOL_SAFEGUARDING_ENCRYPTION_KEYS_K1 is not set");
			assertSingleProblem(problems(profile, (env) -> env.setProperty("school.safeguarding.encryption.active-key-id", "")),
					"SCHOOL_SAFEGUARDING_ENCRYPTION_ACTIVE_KEY_ID is not set");
			assertSingleProblem(problems(profile, (env) -> env.setProperty("school.safeguarding.encryption.active-key-id", "k9")),
					"SCHOOL_SAFEGUARDING_ENCRYPTION_ACTIVE_KEY_ID names a key that is not configured");
		}
	}

	@Test
	void theKeysThatShipInTheRepositoryAreRefusedAndKeyValuesAreNeverPrinted() {
		String devKey = "ZpMvTuBbu45fW1DPsfAjLbkM70qGZACjbSFvt31V1WE="; // application-local.yaml
		String testKey = "3XW2ygDFVBin17tAEfBguxoWYqoElaHNMzBdJ/X10Lc="; // application-test.yaml
		for (String key : new String[] { devKey, testKey }) {
			List<String> problems = problems("prod", (env) -> env.setProperty("school.safeguarding.encryption.keys.k1", key));
			assertSingleProblem(problems, "SCHOOL_SAFEGUARDING_ENCRYPTION_KEYS_K1 is a development or test key");
			assertThat(problems.getFirst()).doesNotContain(key);
		}
		// malformed, wrong size, no variety, a bad id; a second valid key is fine (rotation)
		assertSingleProblem(problems("staging", (env) -> env.setProperty("school.safeguarding.encryption.keys.k1", "not base64!")),
				"SCHOOL_SAFEGUARDING_ENCRYPTION_KEYS_K1 is not valid base64");
		assertSingleProblem(problems("staging", (env) -> env.setProperty("school.safeguarding.encryption.keys.k1",
				java.util.Base64.getEncoder().encodeToString(new byte[16]))), "SCHOOL_SAFEGUARDING_ENCRYPTION_KEYS_K1 must be 32 bytes");
		assertSingleProblem(problems("staging", (env) -> env.setProperty("school.safeguarding.encryption.keys.k1",
				java.util.Base64.getEncoder().encodeToString(new byte[32]))), "SCHOOL_SAFEGUARDING_ENCRYPTION_KEYS_K1 has too little variety");
		assertThat(problems("prod", (env) -> env.setProperty("school.safeguarding.encryption.keys.k2",
				java.util.Base64.getEncoder().encodeToString("L6y#nB1$xC7&vM3*qZ9^wK5@eR2%tH8!".getBytes())))).isEmpty();
		// an unset slot (SCHOOL_SAFEGUARDING_ENCRYPTION_KEYS_K2 passed through as empty) is ignored
		assertThat(problems("prod", (env) -> env.setProperty("school.safeguarding.encryption.keys.k2", ""))).isEmpty();
		// development profiles are not checked
		MockEnvironment local = new MockEnvironment();
		local.setActiveProfiles("local");
		assertThat(problems(local)).isEmpty();
	}

	// ------------------------------------------------ school payout account keys (D46)

	@Test
	void theSchoolPayoutAccountKeysAreOptionalButWhenSetMustBeRandomAndNotTheRepositorys() {
		String valid = java.util.Base64.getEncoder().encodeToString("Q7r#pX2$wB9&kM4*zT1^eV8@nJ5%sH3!".getBytes(java.nio.charset.StandardCharsets.UTF_8));
		for (String profile : new String[] { "staging", "prod" }) {
			assertThat(problems(profile, (env) -> {
				env.setProperty("school.settlements.encryption.active-key-id", "k1");
				env.setProperty("school.settlements.encryption.keys.k1", valid);
			})).isEmpty();
			assertSingleProblem(problems(profile, (env) -> env.setProperty("school.settlements.encryption.keys.k1", valid)),
					"SCHOOL_SETTLEMENTS_ENCRYPTION_ACTIVE_KEY_ID");
		}
		for (String key : new String[] { "oprVis6BiPfXwV62gu1X75Oo4KkPpil/hgzvsfjiLPM=", "NIgE2ESWVlKdEgwfD24sRHpq3gRSvCk+QB6ro8UvCN4=",
				"5SWFJ9CMm9cQCqoJ7DyL68J4o74yrEIXOgVVbZII3xs=" }) {
			List<String> problems = problems("prod", (env) -> {
				env.setProperty("school.settlements.encryption.active-key-id", "k1");
				env.setProperty("school.settlements.encryption.keys.k1", key);
			});
			assertSingleProblem(problems, "SCHOOL_SETTLEMENTS_ENCRYPTION_KEYS_K1 is a development or test key");
			assertThat(problems.getFirst()).doesNotContain(key);
		}
	}

	// ------------------------------------------------ home tutorial address keys (M48)

	@Test
	void theHomeTutorialAddressKeysAreOptionalButWhenSetMustBeRandomAndNotTheRepositorysAndNeverPrinted() {
		String valid = java.util.Base64.getEncoder().encodeToString("N4y#hB8$qC2&vM6*wZ1^eK9@tR5%uL3!".getBytes(java.nio.charset.StandardCharsets.UTF_8));
		for (String profile : new String[] { "staging", "prod" }) {
			// nothing configured: home tutorials ship switched off, so no key is demanded
			assertThat(problems(profile, (env) -> { })).isEmpty();
			// a valid key with its active id passes
			assertThat(problems(profile, (env) -> {
				env.setProperty("school.tutoring.encryption.active-key-id", "k1");
				env.setProperty("school.tutoring.encryption.keys.k1", valid);
			})).isEmpty();
			// a key without an active id, and an active id that names nothing, are refused
			assertSingleProblem(problems(profile, (env) -> env.setProperty("school.tutoring.encryption.keys.k1", valid)), "SCHOOL_TUTORING_ENCRYPTION_ACTIVE_KEY_ID");
			assertSingleProblem(problems(profile, (env) -> {
				env.setProperty("school.tutoring.encryption.active-key-id", "k9");
				env.setProperty("school.tutoring.encryption.keys.k1", valid);
			}), "SCHOOL_TUTORING_ENCRYPTION_ACTIVE_KEY_ID must name one of");
		}
		for (String key : new String[] { "ZBXqL25LK7uOfKma/GUCohTUa0MXgTIU4bvQ8aGcgmU=", "urQai1TcwjLmK0x6UAUTTZ4n0gN46Fbx9usZewqzBAk=",
				"qM3g+rWGIc6NvJ/gXTwzcnbjZKioMjAVkH/HU1Voh7o=" }) {
			List<String> problems = problems("prod", (env) -> {
				env.setProperty("school.tutoring.encryption.active-key-id", "k1");
				env.setProperty("school.tutoring.encryption.keys.k1", key);
			});
			assertSingleProblem(problems, "SCHOOL_TUTORING_ENCRYPTION_KEYS_K1 is a development or test key");
			assertThat(problems.getFirst()).doesNotContain(key);
		}
		assertSingleProblem(problems("staging", (env) -> {
			env.setProperty("school.tutoring.encryption.active-key-id", "k1");
			env.setProperty("school.tutoring.encryption.keys.k1", "not base64!");
		}), "SCHOOL_TUTORING_ENCRYPTION_KEYS_K1 is not valid base64");
		assertSingleProblem(problems("staging", (env) -> {
			env.setProperty("school.tutoring.encryption.active-key-id", "k1");
			env.setProperty("school.tutoring.encryption.keys.k1", java.util.Base64.getEncoder().encodeToString(new byte[16]));
		}), "SCHOOL_TUTORING_ENCRYPTION_KEYS_K1 must be 32 bytes");
		assertSingleProblem(problems("staging", (env) -> {
			env.setProperty("school.tutoring.encryption.active-key-id", "k1");
			env.setProperty("school.tutoring.encryption.keys.k1", java.util.Base64.getEncoder().encodeToString(new byte[32]));
		}), "SCHOOL_TUTORING_ENCRYPTION_KEYS_K1 has too little variety");
	}

	@Test
	void exceptionMessageListsEveryProblem() {
		DeploymentConfigurationException ex = new DeploymentConfigurationException("staging", List.of("A is bad", "B is bad"));
		assertThat(ex.getMessage()).contains("[staging]").contains("2 problems").contains("1. A is bad").contains("2. B is bad");
	}

	@Test
	void postProcessorThrowsForDeployedProfilesOnly() {
		var processor = new DeploymentConfigPostProcessor();
		var bad = new org.springframework.mock.env.MockEnvironment();
		bad.setActiveProfiles("prod");
		org.assertj.core.api.Assertions.assertThatThrownBy(() -> processor.postProcessEnvironment(bad, null))
			.isInstanceOf(DeploymentConfigurationException.class)
			.hasMessageContaining("DB_URL");
		var local = new org.springframework.mock.env.MockEnvironment();
		local.setActiveProfiles("local");
		processor.postProcessEnvironment(local, null);
	}

	// t3 payments (M22a) ----------------------------------------------------------------------------------

	@Test
	void theSimulatedPaymentProviderIsRefusedInEveryProfileButLocalAndTest() {
		for (String value : new String[] { "true", "TRUE", "on", "yes", "1" }) {
			assertSingleProblem(problems("staging", (env) -> env.setProperty("school.payments.simulated.enabled", value)),
					"SCHOOL_PAYMENTS_SIMULATED_ENABLED must be false");
			assertSingleProblem(problems("prod", (env) -> env.setProperty("school.payments.simulated.enabled", value)),
					"SCHOOL_PAYMENTS_SIMULATED_ENABLED must be false");
		}
		// a bare `docker run` without a profile is not development either
		MockEnvironment bare = new MockEnvironment();
		bare.setProperty("spring.datasource.url", "jdbc:postgresql://db:5432/school");
		bare.setProperty("spring.datasource.username", "u");
		bare.setProperty("spring.datasource.password", "p");
		bare.setProperty("spring.data.redis.url", "redis://redis:6379");
		bare.setProperty("school.payments.simulated.enabled", "true");
		assertSingleProblem(problems(bare), "SCHOOL_PAYMENTS_SIMULATED_ENABLED");
		bare.setProperty("school.payments.simulated.enabled", "false");
		assertThat(problems(bare)).isEmpty();
		// explicitly off is fine; local and test are not checked
		assertThat(problems("staging", (env) -> env.setProperty("school.payments.simulated.enabled", "false"))).isEmpty();
		MockEnvironment test = new MockEnvironment();
		test.setActiveProfiles("test");
		test.setProperty("school.payments.simulated.enabled", "true");
		assertThat(problems(test)).isEmpty();
	}

	@Test
	void thePaymentReturnUrlMustBeHttpsAndPublic() {
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.payments.return-url", "http://app.example.org/pay")),
				"SCHOOL_PAYMENTS_RETURN_URL must be an https");
		assertSingleProblem(problems("staging", (env) -> env.setProperty("school.payments.return-url", "https://localhost:3100/pay")),
				"SCHOOL_PAYMENTS_RETURN_URL points at localhost");
		assertThat(problems("prod", (env) -> env.setProperty("school.payments.return-url", "https://app.example.org/payments/return")))
			.isEmpty();
	}

	// t3 payments (M22b) ----------------------------------------------------------------------------------

	private static final String CHAPA_KEY = "CHASECK-liveKeyOfTheMerchant7Qz4Wm2Rt8Yp";

	private static final String CHAPA_WEBHOOK = "Hq7!vR2#mZ9$wK4&tP6*yB1^nC8@xD3%";

	private static final String ARIFPAY_KEY = "arifpay-live-merchant-key-Lr5Tq9Wz";

	private static final String ARIFPAY_WEBHOOK = "Gt4$kW8!pM2#zQ6&rV9*sN1^bJ5@hX7%";

	private static void chapa(MockEnvironment env) {
		env.setProperty("school.payments.return-url", "https://app.school.org/payments/return");
		env.setProperty("school.payments.providers.chapa.enabled", "true");
		env.setProperty("school.payments.providers.chapa.base-url", "https://api.chapa.co");
		env.setProperty("school.payments.providers.chapa.secret-key", CHAPA_KEY);
		env.setProperty("school.payments.providers.chapa.webhook-secret", CHAPA_WEBHOOK);
		env.setProperty("school.payments.providers.chapa.currencies", "ETB");
		env.setProperty("school.payments.providers.chapa.expected-mode", "live");
	}

	private static void arifpay(MockEnvironment env) {
		env.setProperty("school.payments.return-url", "https://app.school.org/payments/return");
		env.setProperty("school.payments.providers.arifpay.enabled", "true");
		env.setProperty("school.payments.providers.arifpay.base-url", "https://gateway.arifpay.net");
		env.setProperty("school.payments.providers.arifpay.api-key", ARIFPAY_KEY);
		env.setProperty("school.payments.providers.arifpay.webhook-secret", ARIFPAY_WEBHOOK);
		env.setProperty("school.payments.providers.arifpay.notify-url", "https://api.school.org/api/v1/payments/webhooks/ARIFPAY");
		env.setProperty("school.payments.providers.arifpay.currencies", "ETB");
	}

	@Test
	void realPaymentProvidersWithTheirCredentialsPass() {
		assertThat(problems("prod", (env) -> {
			chapa(env);
			arifpay(env);
		})).isEmpty();
		assertThat(problems("staging", (env) -> {
			chapa(env);
			env.setProperty("school.payments.providers.chapa.expected-mode", "test");
			env.setProperty("school.payments.providers.chapa.secret-key", "CHASECK_TEST-stagingKey9Rt2Wq");
			arifpay(env);
			env.setProperty("school.payments.providers.arifpay.sandbox", "true");
		})).isEmpty();
		// switched off: nothing is required
		assertThat(problems("prod", (env) -> env.setProperty("school.payments.providers.chapa.enabled", "false"))).isEmpty();
	}

	@Test
	void aPaymentProviderSwitchedOnWithoutItsCredentialsIsRefused() {
		for (String[] missing : new String[][] { { "school.payments.providers.chapa.secret-key", "SCHOOL_PAYMENTS_CHAPA_SECRET_KEY" },
				{ "school.payments.providers.chapa.webhook-secret", "SCHOOL_PAYMENTS_CHAPA_WEBHOOK_SECRET" },
				{ "school.payments.providers.chapa.currencies", "SCHOOL_PAYMENTS_CHAPA_CURRENCIES" },
				{ "school.payments.return-url", "SCHOOL_PAYMENTS_RETURN_URL" } }) {
			assertSingleProblem(problems("staging", (env) -> {
				chapa(env);
				env.setProperty(missing[0], "");
			}), missing[1]);
		}
		for (String[] missing : new String[][] { { "school.payments.providers.arifpay.api-key", "SCHOOL_PAYMENTS_ARIFPAY_API_KEY" },
				{ "school.payments.providers.arifpay.webhook-secret", "SCHOOL_PAYMENTS_ARIFPAY_WEBHOOK_SECRET" },
				{ "school.payments.providers.arifpay.base-url", "SCHOOL_PAYMENTS_ARIFPAY_BASE_URL" },
				{ "school.payments.providers.arifpay.notify-url", "SCHOOL_PAYMENTS_ARIFPAY_NOTIFY_URL" },
				{ "school.payments.providers.arifpay.currencies", "SCHOOL_PAYMENTS_ARIFPAY_CURRENCIES" } }) {
			assertSingleProblem(problems("prod", (env) -> {
				arifpay(env);
				env.setProperty(missing[0], "");
			}), missing[1]);
		}
	}

	@Test
	void paymentProviderSecretsMustBeRealAndNeverEchoed() {
		List<String> weak = problems("prod", (env) -> {
			chapa(env);
			env.setProperty("school.payments.providers.chapa.webhook-secret", "too-short-secret");
		});
		assertSingleProblem(weak, "SCHOOL_PAYMENTS_CHAPA_WEBHOOK_SECRET is too short");
		assertThat(weak.getFirst()).doesNotContain("too-short-secret");
		assertSingleProblem(problems("prod", (env) -> {
			chapa(env);
			env.setProperty("school.payments.providers.chapa.webhook-secret", "change-me-to-a-long-random-webhook-secret");
		}), "SCHOOL_PAYMENTS_CHAPA_WEBHOOK_SECRET is a documented sample");
		assertSingleProblem(problems("prod", (env) -> {
			chapa(env);
			env.setProperty("school.payments.providers.chapa.webhook-secret", "a".repeat(40));
		}), "SCHOOL_PAYMENTS_CHAPA_WEBHOOK_SECRET has too little variety");
		assertSingleProblem(problems("staging", (env) -> {
			arifpay(env);
			env.setProperty("school.payments.providers.arifpay.api-key", "arif-sandbox-portal-key");
		}), "SCHOOL_PAYMENTS_ARIFPAY_API_KEY is a documented sample, sandbox");
		List<String> placeholder = problems("staging", (env) -> {
			chapa(env);
			env.setProperty("school.payments.providers.chapa.secret-key", "CHASECK-xxxxxxxxxxxxxxxx");
		});
		assertSingleProblem(placeholder, "SCHOOL_PAYMENTS_CHAPA_SECRET_KEY is a documented sample");
		assertThat(placeholder.getFirst()).doesNotContain("CHASECK-xxxx");
	}

	@Test
	void productionRefusesTestKeysSandboxRoutesAndTestModeAnswers() {
		assertSingleProblem(problems("prod", (env) -> {
			chapa(env);
			env.setProperty("school.payments.providers.chapa.secret-key", "CHASECK_TEST-someTestKey8Hq2Lp");
		}), "SCHOOL_PAYMENTS_CHAPA_SECRET_KEY is a test-mode key");
		assertSingleProblem(problems("prod", (env) -> {
			chapa(env);
			env.setProperty("school.payments.providers.chapa.expected-mode", "test");
		}), "SCHOOL_PAYMENTS_CHAPA_EXPECTED_MODE must be live");
		assertSingleProblem(problems("prod", (env) -> {
			chapa(env);
			env.setProperty("school.payments.providers.chapa.expected-mode", "");
		}), "SCHOOL_PAYMENTS_CHAPA_EXPECTED_MODE must be live");
		assertSingleProblem(problems("staging", (env) -> {
			chapa(env);
			env.setProperty("school.payments.providers.chapa.expected-mode", "sandbox");
		}), "SCHOOL_PAYMENTS_CHAPA_EXPECTED_MODE must be live or test");
		assertSingleProblem(problems("prod", (env) -> {
			arifpay(env);
			env.setProperty("school.payments.providers.arifpay.sandbox", "true");
		}), "SCHOOL_PAYMENTS_ARIFPAY_SANDBOX must be false");
	}

	@Test
	void paymentProviderUrlsAndCurrenciesMustBeUsable() {
		assertSingleProblem(problems("prod", (env) -> {
			chapa(env);
			env.setProperty("school.payments.providers.chapa.base-url", "http://api.chapa.co");
		}), "SCHOOL_PAYMENTS_CHAPA_BASE_URL must be an https");
		assertSingleProblem(problems("staging", (env) -> {
			arifpay(env);
			env.setProperty("school.payments.providers.arifpay.base-url", "https://127.0.0.1:9000");
		}), "SCHOOL_PAYMENTS_ARIFPAY_BASE_URL must name a public host");
		assertSingleProblem(problems("prod", (env) -> {
			arifpay(env);
			env.setProperty("school.payments.providers.arifpay.notify-url", "https://api.school.org/hooks/arifpay");
		}), "SCHOOL_PAYMENTS_ARIFPAY_NOTIFY_URL must be this API's webhook path");
		assertSingleProblem(problems("prod", (env) -> {
			chapa(env);
			env.setProperty("school.payments.providers.chapa.currencies", "etb,birr");
		}), "SCHOOL_PAYMENTS_CHAPA_CURRENCIES must be ISO 4217");
	}

	// ----------------------------------------------------------------- fixtures

	private static ECKey newKey(boolean withPrivate) {
		try {
			ECKey key = new ECKeyGenerator(Curve.P_256).keyID(UUID.randomUUID().toString())
				.algorithm(JWSAlgorithm.ES256)
				.keyUse(KeyUse.SIGNATURE)
				.generate();
			return withPrivate ? key : key.toPublicJWK();
		}
		catch (Exception ex) {
			throw new IllegalStateException(ex);
		}
	}

	private static String newJwkSet(boolean withPrivate) {
		return new JWKSet(newKey(withPrivate)).toString(false);
	}

	// M45 online classroom ---------------------------------------------------------------------------------

	@Test
	void theSimulatedVideoProviderIsRefusedInEveryProfileButLocalAndTest() {
		assertSingleProblem(problems("staging", (env) -> env.setProperty("school.classroom.simulated.enabled", "true")),
				"SCHOOL_CLASSROOM_SIMULATED_ENABLED must be false");
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.classroom.simulated.enabled", "on")),
				"SCHOOL_CLASSROOM_SIMULATED_ENABLED must be false");
		MockEnvironment bare = new MockEnvironment();
		bare.setProperty("spring.datasource.url", "jdbc:postgresql://db:5432/school");
		bare.setProperty("spring.datasource.username", "u");
		bare.setProperty("spring.datasource.password", "p");
		bare.setProperty("spring.data.redis.url", "redis://redis:6379");
		bare.setProperty("school.classroom.simulated.enabled", "true");
		assertSingleProblem(problems(bare), "SCHOOL_CLASSROOM_SIMULATED_ENABLED");
		assertSingleProblem(problems("staging", (env) -> env.setProperty("school.classroom.realtimekit.allow-insecure-urls", "true")),
				"SCHOOL_CLASSROOM_REALTIMEKIT_ALLOW_INSECURE_URLS");
		MockEnvironment test = new MockEnvironment();
		test.setActiveProfiles("test");
		test.setProperty("school.classroom.simulated.enabled", "true");
		assertThat(problems(test)).isEmpty();
	}

	@Test
	void realtimeKitNeedsItsAccountAppAndANamedTokenOnTheProvidersHosts() {
		Consumer<MockEnvironment> on = (env) -> {
			env.setProperty("school.classroom.realtimekit.enabled", "true");
			env.setProperty("school.classroom.realtimekit.account-id", "4f1c2b9a7e3d4c8b9a1f2e3d4c5b6a7f");
			env.setProperty("school.classroom.realtimekit.app-id", "a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d");
			env.setProperty("school.classroom.realtimekit.api-token-ref", "SCHOOL_CLASSROOM_SECRET_RTK_API_TOKEN");
			env.setProperty("SCHOOL_CLASSROOM_SECRET_RTK_API_TOKEN", "Kq8wR2vT5yU1iO4pA7sD0fG3hJ6kL9zX");
		};
		assertThat(problems("prod", on)).isEmpty();
		assertSingleProblem(problems("prod", on.andThen((env) -> env.setProperty("school.classroom.realtimekit.account-id", ""))),
				"SCHOOL_CLASSROOM_REALTIMEKIT_ACCOUNT_ID");
		assertSingleProblem(problems("prod", on.andThen((env) -> env.setProperty("school.classroom.realtimekit.app-id", "../x"))),
				"SCHOOL_CLASSROOM_REALTIMEKIT_APP_ID");
		assertSingleProblem(problems("prod", on.andThen((env) -> env.setProperty("school.classroom.realtimekit.api-token-ref", ""))),
				"SCHOOL_CLASSROOM_REALTIMEKIT_API_TOKEN_REF");
		// the reference may only name a classroom secret, never another variable of the deployment
		assertSingleProblem(problems("prod", on.andThen((env) -> env.setProperty("school.classroom.realtimekit.api-token-ref", "DB_PASSWORD"))),
				"SCHOOL_CLASSROOM_REALTIMEKIT_API_TOKEN_REF");
		assertSingleProblem(problems("prod", on.andThen((env) -> env.setProperty("SCHOOL_CLASSROOM_SECRET_RTK_API_TOKEN", ""))),
				"SCHOOL_CLASSROOM_SECRET_RTK_API_TOKEN is not set");
		assertSingleProblem(problems("prod", on.andThen((env) -> env.setProperty("SCHOOL_CLASSROOM_SECRET_RTK_API_TOKEN", "change-me-token-value-1"))),
				"SCHOOL_CLASSROOM_SECRET_RTK_API_TOKEN is a documented sample");
		assertSingleProblem(problems("staging", on.andThen((env) -> env.setProperty("school.classroom.realtimekit.base-url",
				"https://api.evil.example/client/v4"))), "SCHOOL_CLASSROOM_REALTIMEKIT_BASE_URL");
		assertSingleProblem(problems("staging", on.andThen((env) -> env.setProperty("school.classroom.realtimekit.webhook-key-url",
				"http://api.realtime.cloudflare.com/.well-known/webhooks.json"))), "SCHOOL_CLASSROOM_REALTIMEKIT_WEBHOOK_KEY_URL");
		assertSingleProblem(problems("staging", on.andThen((env) -> env.setProperty("school.classroom.realtimekit.webhook-public-key",
				"not a key"))), "SCHOOL_CLASSROOM_REALTIMEKIT_WEBHOOK_PUBLIC_KEY");
		// values are never echoed
		List<String> problems = problems("prod", on.andThen((env) -> env.setProperty("SCHOOL_CLASSROOM_SECRET_RTK_API_TOKEN", "Qz9Wx7")));
		assertSingleProblem(problems, "SCHOOL_CLASSROOM_SECRET_RTK_API_TOKEN");
		assertThat(String.join("\n", problems)).doesNotContain("Qz9Wx7");
		// switched off, nothing is required
		assertThat(problems("prod", (env) -> env.setProperty("school.classroom.realtimekit.enabled", "false"))).isEmpty();
	}

	// translation (docs/as-built/translation.md)
	@Test
	void aNamedTranslationProviderNeedsItsKeyAndOpenAiItsModel() {
		// none (the default) and unset need nothing
		assertThat(problems("prod", (env) -> env.setProperty("school.translation.provider", "none"))).isEmpty();
		assertSingleProblem(problems("prod", (env) -> env.setProperty("school.translation.provider", "deepl")),
				"SCHOOL_TRANSLATION_PROVIDER must be none, google or openai");
		// google
		Consumer<MockEnvironment> google = (env) -> env.setProperty("school.translation.provider", "google");
		assertSingleProblem(problems("prod", google), "SCHOOL_TRANSLATION_GOOGLE_API_KEY is not set");
		assertSingleProblem(problems("staging", google.andThen((env) -> env.setProperty("school.translation.google.api-key", "short"))),
				"SCHOOL_TRANSLATION_GOOGLE_API_KEY is a documented sample");
		assertThat(problems("prod", google.andThen((env) -> env.setProperty("school.translation.google.api-key",
				"AIzaSyD-real-looking-key-000111222333")))).isEmpty();
		// openai
		Consumer<MockEnvironment> openai = (env) -> {
			env.setProperty("school.translation.provider", "openai");
			env.setProperty("school.translation.openai.api-key", "sk-proj-real-looking-key-000111222333");
		};
		assertSingleProblem(problems("prod", openai), "SCHOOL_TRANSLATION_OPENAI_MODEL is not set");
		Consumer<MockEnvironment> complete = openai.andThen((env) -> env.setProperty("school.translation.openai.model", "a-model-2026"));
		assertThat(problems("prod", complete)).isEmpty();
		assertSingleProblem(problems("prod", complete.andThen((env) -> env.setProperty("school.translation.openai.api-key", ""))),
				"SCHOOL_TRANSLATION_OPENAI_API_KEY is not set");
		assertSingleProblem(problems("prod", complete.andThen((env) -> env.setProperty("school.translation.openai.base-url",
				"http://api.openai.com/v1"))), "SCHOOL_TRANSLATION_OPENAI_BASE_URL must be an https");
		assertSingleProblem(problems("prod", complete.andThen((env) -> env.setProperty("school.translation.openai.base-url",
				"https://localhost:8443/v1"))), "SCHOOL_TRANSLATION_OPENAI_BASE_URL points at localhost");
		assertSingleProblem(problems("prod", complete.andThen((env) -> env.setProperty("school.translation.openai.temperature", "warm"))),
				"SCHOOL_TRANSLATION_OPENAI_TEMPERATURE");
		assertThat(problems("prod", complete.andThen((env) -> env.setProperty("school.translation.openai.temperature", "")))).isEmpty();
		// keys are never echoed
		List<String> problems = problems("prod", google.andThen((env) -> env.setProperty("school.translation.google.api-key", "Qz9Wx7")));
		assertThat(String.join("\n", problems)).doesNotContain("Qz9Wx7");
	}

}
