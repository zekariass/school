package com.nemaz.school.media.infrastructure;

import java.io.InputStream;

import com.nemaz.school.media.domain.MalwareScanner;
import com.nemaz.school.media.domain.ScanResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Chooses the {@link MalwareScanner} by {@code school.media.scanner.provider}. An unknown provider stops the start (a typo must
 * never leave documents unscanned). Deployed profiles refuse {@code none} before the context is built
 * ({@code DeploymentConfigValidator}).
 */
@Configuration(proxyBeanMethods = false)
class ScannerConfig {

	private static final Logger log = LoggerFactory.getLogger(ScannerConfig.class);

	@Bean
	MalwareScanner malwareScanner(MalwareScannerProperties props) {
		return switch (props.provider()) {
			case "clamav" -> {
				MalwareScannerProperties.Clamav clamav = props.clamav();
				yield new ClamAvScanner(clamav.host(), clamav.port(), clamav.timeout(), clamav.deadline(),
						clamav.maxSize().toBytes(), (int) clamav.chunkSize().toBytes(), clamav.maxConcurrent());
			}
			case "none" -> {
				log.warn("Malware scanning is OFF (school.media.scanner.provider=none): every uploaded document is treated as clean. "
						+ "Only for local development and tests.");
				yield new NoneScanner();
			}
			default -> throw new IllegalStateException(
					"Unknown school.media.scanner.provider (SCHOOL_MEDIA_SCANNER_PROVIDER): use clamav or none");
		};
	}

	/** Reads nothing and calls everything clean: development and tests only. */
	static final class NoneScanner implements MalwareScanner {

		@Override
		public String id() {
			return "none";
		}

		@Override
		public ScanResult scan(InputStream content, long sizeBytes) {
			return ScanResult.clean();
		}

		@Override
		public boolean reachable() {
			return true;
		}

	}

}
