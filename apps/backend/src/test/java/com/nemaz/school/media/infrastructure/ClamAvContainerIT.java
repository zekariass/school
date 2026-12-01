package com.nemaz.school.media.infrastructure;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import com.nemaz.school.media.domain.ScanResult;
import com.nemaz.school.media.domain.ScanResult.Verdict;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The clamd client against a real ClamAV (U-11), with the EICAR test file. OPTIONAL and out of the default run: the class is named
 * {@code *IT} (surefire does not pick it up by default) and it is skipped unless {@code SCHOOL_CLAMAV_IT=true}.
 *
 * <pre>
 * SCHOOL_CLAMAV_IT=true ./mvnw test -Dtest=ClamAvContainerIT
 * </pre>
 *
 * It starts {@code clamav/clamav:1.4} with Testcontainers (the image is published for linux/amd64 only: on Apple Silicon it runs
 * emulated and needs a few minutes) or, when {@code SCHOOL_CLAMAV_IT_HOST} and {@code SCHOOL_CLAMAV_IT_PORT} are set, uses the clamd
 * that is already running there (for example {@code npm run infra:up:scan}, host 127.0.0.1, port 3350).
 */
@EnabledIfEnvironmentVariable(named = "SCHOOL_CLAMAV_IT", matches = "true")
class ClamAvContainerIT {

	/** The EICAR antivirus test file, in two parts so that no scanner flags this source file. */
	private static final String EICAR = "X5O!P%@AP[4\\PZX54(P^)7CC)7}$EICAR" + "-STANDARD-ANTIVIRUS-TEST-FILE!$H+H*";

	private static GenericContainer<?> container;

	private static String host;

	private static int port;

	@BeforeAll
	static void start() {
		String existingHost = System.getenv("SCHOOL_CLAMAV_IT_HOST");
		if (existingHost != null && !existingHost.isBlank()) {
			host = existingHost;
			port = Integer.parseInt(System.getenv().getOrDefault("SCHOOL_CLAMAV_IT_PORT", "3310"));
		}
		else {
			container = new GenericContainer<>(DockerImageName.parse("clamav/clamav:1.4"))
				.withCreateContainerCmdModifier((cmd) -> cmd.withPlatform("linux/amd64"))
				.withEnv("CLAMD_CONF_StreamMaxLength", "110M")
				.withEnv("CLAMD_CONF_MaxFileSize", "110M")
				.withEnv("CLAMD_CONF_AlertExceedsMax", "yes")
				.withExposedPorts(3310)
				.waitingFor(Wait.forListeningPort().withStartupTimeout(Duration.ofMinutes(15)));
			container.start();
			host = container.getHost();
			port = container.getMappedPort(3310);
		}
		ClamAvScanner probe = scanner(10_000_000);
		await().atMost(Duration.ofMinutes(10)).pollInterval(Duration.ofSeconds(3)).until(probe::reachable);
	}

	@AfterAll
	static void stop() {
		if (container != null) {
			container.stop();
		}
	}

	private static ClamAvScanner scanner(long maxSize) {
		return new ClamAvScanner(host, port, Duration.ofSeconds(30), Duration.ofMinutes(5), maxSize, 64 * 1024, 2);
	}

	private static ScanResult scan(ClamAvScanner scanner, byte[] content) {
		return scanner.scan(new ByteArrayInputStream(content), content.length);
	}

	@Test
	void aPlainFileIsClean() {
		byte[] content = "just a harmless sentence, repeated. ".repeat(2000).getBytes(StandardCharsets.UTF_8);

		assertThat(scan(scanner(10_000_000), content).verdict()).isEqualTo(Verdict.CLEAN);
	}

	@Test
	void theEicarTestFileIsInfected() {
		ScanResult result = scan(scanner(10_000_000), EICAR.getBytes(StandardCharsets.US_ASCII));

		assertThat(result.verdict()).isEqualTo(Verdict.INFECTED);
		assertThat(result.signature()).matches("[A-Za-z0-9._-]{1,64}").containsIgnoringCase("eicar");
	}

	@Test
	void eicarInsideAnArchiveIsFound() throws Exception {
		// a workbook or an office document is a zip: clamd unpacks it
		java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
		try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(bytes)) {
			zip.putNextEntry(new java.util.zip.ZipEntry("xl/sheet1.xml"));
			zip.write(EICAR.getBytes(StandardCharsets.US_ASCII));
			zip.closeEntry();
		}

		assertThat(scan(scanner(10_000_000), bytes.toByteArray()).verdict()).isEqualTo(Verdict.INFECTED);
	}

	@Test
	void aFileOverOurLimitIsRefusedBeforeItIsSent() {
		ScanResult result = scan(scanner(1_000), new byte[5_000]);

		assertThat(result.verdict()).isEqualTo(Verdict.ERROR);
		assertThat(result.retryable()).isFalse();
	}

	@Test
	void theScannerAnswersAPing() {
		assertThat(scanner(1_000).reachable()).isTrue();
	}

}
