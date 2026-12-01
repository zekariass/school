package com.nemaz.school.people;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.identity.CodeHasher;
import com.nemaz.school.identity.application.IdentityMaintenance;
import com.nemaz.school.support.Persona;
import com.nemaz.school.support.SchoolApiTestSupport;
import com.nemaz.school.system.ratelimit.ControllableRateLimitStore;
import com.nemaz.school.system.ratelimit.ControllableRateLimitStore.State;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The database-side limit of class-code sign-in ({@code login_code_failure_counters}): it holds when Redis has lost its
 * counters (a restart without persistence), counts per address bucket (an IPv6 /64) and per code prefix, and stores only
 * keyed hashes.
 */
@IntegrationTest
class LoginCodeBackstopTest extends SchoolApiTestSupport {

	private static final String ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";

	private static final Duration WINDOW = Duration.ofMinutes(15);

	@Autowired
	ControllableRateLimitStore store;

	@Autowired
	CodeHasher hasher;

	@Autowired
	IdentityMaintenance maintenance;

	private final List<String[]> planted = new ArrayList<>();

	@BeforeEach
	void startOfAWindow() {
		// one fixed 15-minute window for the whole test, however long it runs
		long size = WINDOW.toMillis();
		Instant next = Instant.ofEpochMilli((Math.floorDiv(Instant.now().toEpochMilli(), size) + 1) * size);
		this.clock.moveTo(next.plusSeconds(60));
		// Redis answers but remembers nothing: only the database can refuse
		this.store.set(State.EMPTY);
	}

	@AfterEach
	void cleanUp() {
		this.store.restore();
		for (String[] key : this.planted) {
			this.jdbc.update("delete from login_code_failure_counters where key_kind = ? and key_hash = ?", key[0], key[1]);
		}
		this.planted.clear();
	}

	private void plantedAddress(String bucket) {
		this.planted.add(new String[] { "ADDRESS", this.hasher.hmac("login-code-guard-address", bucket) });
	}

	private void plantedPrefix(String prefix) {
		this.planted.add(new String[] { "PREFIX", this.hasher.hmac("login-code-guard-prefix", prefix) });
	}

	private static String randomCode() {
		StringBuilder code = new StringBuilder();
		for (int i = 0; i < 10; i++) {
			code.append(ALPHABET.charAt(ThreadLocalRandom.current().nextInt(ALPHABET.length())));
			if (i == 4) {
				code.append('-');
			}
		}
		return code.toString();
	}

	private String realCode() throws Exception {
		UUID schoolId = this.personas.newSchool("Backstop school");
		UUID teacherId = this.personas.newTeacher(schoolId, "Backstop teacher");
		Persona teacher = this.personas.personaFor("backstop-teacher", teacherId);
		UUID classId = this.personas.newClass(schoolId, "Backstop 1A");
		this.personas.addTeacherToClass(schoolId, classId, teacherId, "LEAD", null);
		UUID student = this.personas.newStudent(schoolId, "Backstop Kid");
		this.personas.addStudentToClass(schoolId, classId, student);
		String code = post(school(schoolId) + "/classes/" + classId + "/login-codes", teacher,
				Map.of("type", "TEXT", "studentIds", List.of(student)), 200).get(0).get("textCode").asString();
		plantedPrefix(code.substring(0, 5));
		return code;
	}

	private org.springframework.test.web.servlet.ResultActions signIn(String code, String ip) throws Exception {
		return postJson("/api/v1/auth/login-code", Map.of("code", code), from(ip));
	}

	@Test
	void twentyFailuresFromOneAddressLockItEvenWhenRedisForgot() throws Exception {
		String real = realCode();
		String ip = randomIp();
		plantedAddress("v4:" + ip);
		for (int i = 0; i < 20; i++) {
			String guess = randomCode();
			plantedPrefix(guess.substring(0, 5));
			signIn(guess, ip).andExpect(status().isBadRequest());
		}
		String guess = randomCode();
		plantedPrefix(guess.substring(0, 5));
		signIn(guess, ip).andExpect(status().isTooManyRequests())
			.andExpect(header().exists("Retry-After"))
			.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.code")
				.value("auth.rate_limited"));
		// a refused attempt is not even looked up: the right code is refused too
		signIn(real, ip).andExpect(status().isTooManyRequests());
		// another address is not affected
		String other = randomIp();
		plantedAddress("v4:" + other);
		signIn(real, other).andExpect(status().isOk());

		// the next window starts afresh
		this.clock.advance(WINDOW);
		String later = randomCode();
		plantedPrefix(later.substring(0, 5));
		signIn(later, ip).andExpect(status().isBadRequest());
	}

	@Test
	void tenFailuresForOnePrefixLockItFromEveryAddress() throws Exception {
		String prefix = randomCode().substring(0, 5);
		plantedPrefix(prefix);
		for (int i = 0; i < 10; i++) {
			String ip = randomIp();
			plantedAddress("v4:" + ip);
			signIn(prefix + "-" + randomCode().substring(6), ip).andExpect(status().isBadRequest());
		}
		String ip = randomIp();
		plantedAddress("v4:" + ip);
		signIn(prefix + "-" + randomCode().substring(6), ip).andExpect(status().isTooManyRequests());
	}

	@Test
	void ipv6AddressesOfOneNetworkShareABucket() throws Exception {
		String network = String.format("2001:db8:%x:%x", ThreadLocalRandom.current().nextInt(0x10000),
				ThreadLocalRandom.current().nextInt(0x10000));
		String[] parts = network.split(":");
		plantedAddress("v6:" + String.format("%04x%04x%04x%04x", Integer.parseInt(parts[0], 16), Integer.parseInt(parts[1], 16),
				Integer.parseInt(parts[2], 16), Integer.parseInt(parts[3], 16)));
		for (int i = 0; i < 20; i++) {
			String guess = randomCode();
			plantedPrefix(guess.substring(0, 5));
			signIn(guess, network + "::" + Integer.toHexString(i + 1)).andExpect(status().isBadRequest());
		}
		String guess = randomCode();
		plantedPrefix(guess.substring(0, 5));
		signIn(guess, network + "::ffff").andExpect(status().isTooManyRequests());
	}

	@Test
	void onlyKeyedHashesAreStoredAndOldWindowsArePurged() throws Exception {
		String ip = randomIp();
		String code = randomCode();
		plantedAddress("v4:" + ip);
		plantedPrefix(code.substring(0, 5));
		signIn(code, ip).andExpect(status().isBadRequest());
		List<Map<String, Object>> rows = new ArrayList<>();
		for (String[] key : this.planted) {
			rows.addAll(this.jdbc.queryForList("select * from login_code_failure_counters where key_kind = ? and key_hash = ?",
					key[0], key[1]));
		}
		assertThat(rows).hasSize(2);
		String all = this.jdbc.queryForList("select key_hash || ' ' || key_kind from login_code_failure_counters", String.class)
			.toString();
		assertThat(all).doesNotContain(ip).doesNotContain(code.substring(0, 5)).doesNotContain(code);

		// a window that ended more than a day ago is purged by the daily identity job; the current one stays
		String old = this.hasher.hmac("login-code-guard-prefix", "OLDXX");
		this.planted.add(new String[] { "PREFIX", old });
		this.jdbc.update("insert into login_code_failure_counters (key_kind, key_hash, window_start, failures) values ('PREFIX', ?, ?, 3)",
				old, Timestamp.from(this.clock.instant().minus(Duration.ofDays(2))));
		this.maintenance.purge();
		assertThat(this.jdbc.queryForObject("select count(*) from login_code_failure_counters where key_hash = ?", Integer.class,
				old)).isZero();
		assertThat(this.jdbc.queryForObject("select count(*) from login_code_failure_counters where key_hash = ?", Integer.class,
				this.planted.get(0)[1])).isEqualTo(1);
	}

}
