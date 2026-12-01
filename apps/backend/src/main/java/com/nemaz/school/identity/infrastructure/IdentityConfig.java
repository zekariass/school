package com.nemaz.school.identity.infrastructure;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

@Configuration(proxyBeanMethods = false)
class IdentityConfig {

	static final int SALT_LENGTH = 16;

	static final int HASH_LENGTH = 32;

	static final int PARALLELISM = 1;

	/** KiB: 19 MiB, the OWASP Password Storage minimum for argon2id. */
	static final int MEMORY_KIB = 19 * 1024;

	static final int ITERATIONS = 2;

	/**
	 * argon2id (BouncyCastle) with m = 19 MiB, t = 2, p = 1. The parameters are part of every stored hash, so hashes made
	 * with older parameters still verify; a successful password sign-in re-hashes them with these
	 * ({@code PasswordEncoder.upgradeEncoding}, {@code PasswordSignInService}).
	 */
	@Bean
	PasswordEncoder passwordEncoder() {
		return new Argon2PasswordEncoder(SALT_LENGTH, HASH_LENGTH, PARALLELISM, MEMORY_KIB, ITERATIONS);
	}

}
