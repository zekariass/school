package com.nemaz.school.identity;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.identity.application.TokenService.TokenPair;
import com.nemaz.school.support.AuthTestSupport;
import com.nemaz.school.support.Persona;
import com.nemaz.school.support.Personas;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * M13d platform administration of accounts (docs/Safeguarding_Rules.md S7.1): exact search (one criterion, no partial match,
 * masked, rate limited, audited without the value) and locks (sessions revoked, self-lock refused, moderators cannot lock
 * platform staff, 409s, the note only in the lock history and never in the audit log).
 */
@IntegrationTest
class PlatformUserAdministrationTest extends AuthTestSupport {

	private static final String USERS = "/api/v1/platform/users/";

	/** The criterion goes in the body: a phone number or e-mail address never appears in a URL. */
	private ResultActions search(Persona as, Map<String, String> criterion) throws Exception {
		return this.mvc.perform(post(USERS + "search").with(as.bearer())
			.contentType(MediaType.APPLICATION_JSON)
			.content(this.json.writeValueAsString(criterion)));
	}

	private ResultActions lockCall(Persona as, UUID userId, String verb, Map<String, Object> body) throws Exception {
		return this.mvc.perform(post(USERS + userId + "/" + verb).with(as.bearer())
			.contentType(MediaType.APPLICATION_JSON)
			.content(this.json.writeValueAsString(body)));
	}

	@org.springframework.beans.factory.annotation.Autowired
	com.nemaz.school.identity.application.AccountLockService locks;

	/** An actor whose request grants say PLATFORM_ADMIN (the grants a token carries), whatever the database says now. */
	private static com.nemaz.school.common.security.CurrentUser adminActor(UUID id) {
		return new com.nemaz.school.common.security.CurrentUser(id, null, null,
				List.of(new com.nemaz.school.common.security.RoleGrant("PLATFORM_ADMIN",
						com.nemaz.school.common.security.AccessScope.platform(), java.util.Set.of())));
	}

	/**
	 * Runs {@code body} while the given users are the only ACTIVE platform administrators: every other ACTIVE PLATFORM_ADMIN
	 * assignment is set REVOKED in the database and restored afterwards (tests run one at a time; grants are read here from the
	 * database, never from the cache).
	 */
	private void withOnlyAdmins(List<UUID> admins, org.junit.jupiter.api.function.Executable body) throws Throwable {
		List<UUID> revoked = this.jdbc.queryForList("""
				update role_assignments set status = 'REVOKED', revoked_at = now()
				where role_code = 'PLATFORM_ADMIN' and status = 'ACTIVE' and not (user_id = any (?))
				returning id""", UUID.class, (Object) admins.toArray(UUID[]::new));
		try {
			body.execute();
		}
		finally {
			for (UUID id : revoked) {
				this.jdbc.update("update role_assignments set status = 'ACTIVE', revoked_at = null where id = ?", id);
			}
		}
	}

	@Test
	void theLastActivePlatformAdministratorIsNeverLocked() throws Throwable {
		UUID last = this.personas.withRole("last-admin", "PLATFORM_ADMIN", com.nemaz.school.common.security.AccessScope.platform())
			.userId();
		// the actor's own assignment no longer counts (revoked since its token was issued): nobody else would be left
		UUID formerAdmin = this.personas.createUser("last-admin-actor", "ACTIVE");
		UUID caseId = UUID.randomUUID();
		withOnlyAdmins(List.of(last), () -> {
			assertThat(org.assertj.core.api.Assertions.catchThrowableOfType(com.nemaz.school.common.error.ApiException.class,
					() -> this.locks.lock(adminActor(formerAdmin), last,
							com.nemaz.school.identity.application.AccountLockService.LockReason.ABUSE, "CANARY-LAST-NOTE"))
				.code()).isEqualTo("user.last_platform_admin");
			// the moderation-case path is refused the same way
			assertThat(org.assertj.core.api.Assertions.catchThrowableOfType(com.nemaz.school.common.error.ApiException.class,
					() -> this.locks.lockForCase(adminActor(formerAdmin), last, caseId))
				.code()).isEqualTo("user.last_platform_admin");
		});
		assertThat(this.jdbc.queryForObject("select status from users where id = ?", String.class, last)).isEqualTo("ACTIVE");
		assertThat(this.jdbc.queryForObject("select count(*) from account_lock_actions where user_id = ?", Integer.class, last)).isZero();
		// both refusals are audited DENIED (they outlive the rolled-back transaction), without the note
		assertThat(this.jdbc.queryForList("""
				select metadata->>'source' from audit_logs where action = 'user.lock' and outcome = 'DENIED' and target_id = ?
				  and metadata->>'refusal' = 'user.last_platform_admin' order by id""", String.class, last))
			.containsExactly("PLATFORM", "MODERATION_CASE");
		assertThat(this.jdbc.queryForList("select row_to_json(a)::text from audit_logs a where target_id = ?", String.class, last))
			.allSatisfy((row) -> assertThat(row).doesNotContain("CANARY"));
	}

	@Test
	void withTwoAdministratorsOneLocksTheOtherButNotBothAtOnce() throws Throwable {
		Persona first = this.personas.withRole("two-admins-a", "PLATFORM_ADMIN", com.nemaz.school.common.security.AccessScope.platform());
		Persona second = this.personas.withRole("two-admins-b", "PLATFORM_ADMIN", com.nemaz.school.common.security.AccessScope.platform());
		withOnlyAdmins(List.of(first.userId(), second.userId()), () -> {
			// sequentially: the first lock succeeds, the reverse one would leave nobody and is refused
			this.locks.lock(adminActor(first.userId()), second.userId(),
					com.nemaz.school.identity.application.AccountLockService.LockReason.COMPROMISED, null);
			assertThat(org.assertj.core.api.Assertions.catchThrowableOfType(com.nemaz.school.common.error.ApiException.class,
					() -> this.locks.lock(adminActor(second.userId()), first.userId(),
							com.nemaz.school.identity.application.AccountLockService.LockReason.COMPROMISED, null))
				.code()).isEqualTo("user.last_platform_admin");
			this.locks.unlock(adminActor(first.userId()), second.userId(),
					com.nemaz.school.identity.application.AccountLockService.LockReason.OTHER, null);

			// concurrently: two administrators lock each other at the same moment; exactly one succeeds
			for (int round = 0; round < 5; round++) {
				java.util.concurrent.CyclicBarrier start = new java.util.concurrent.CyclicBarrier(2);
				java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(2);
				try {
					List<java.util.concurrent.Future<String>> results = pool.invokeAll(List.of(
							() -> attempt(start, first.userId(), second.userId()),
							() -> attempt(start, second.userId(), first.userId())));
					List<String> outcomes = new java.util.ArrayList<>();
					for (java.util.concurrent.Future<String> result : results) {
						outcomes.add(result.get());
					}
					assertThat(outcomes).as("round " + round).containsExactlyInAnyOrder("LOCKED", "user.last_platform_admin");
					assertThat(this.jdbc.queryForObject("select count(*) from users where id in (?, ?) and status = 'ACTIVE'",
							Integer.class, first.userId(), second.userId())).isEqualTo(1);
				}
				finally {
					pool.shutdownNow();
				}
				// unlock whoever was locked, for the next round
				UUID locked = this.jdbc.queryForObject("select id from users where id in (?, ?) and status = 'LOCKED'", UUID.class,
						first.userId(), second.userId());
				UUID other = locked.equals(first.userId()) ? second.userId() : first.userId();
				this.locks.unlock(adminActor(other), locked, com.nemaz.school.identity.application.AccountLockService.LockReason.OTHER,
						null);
			}
		});
	}

	private String attempt(java.util.concurrent.CyclicBarrier start, UUID actor, UUID target) throws Exception {
		start.await();
		try {
			return this.locks.lock(adminActor(actor), target, com.nemaz.school.identity.application.AccountLockService.LockReason.ABUSE,
					null).status();
		}
		catch (com.nemaz.school.common.error.ApiException ex) {
			return ex.code();
		}
	}

	private TestUser emailUser(String email) {
		return user(Personas.newPhone(), email, "ACTIVE", true);
	}

	// --- search -------------------------------------------------------------------------------------------------------

	@Test
	void searchFindsOneAccountByAnExactPhoneEmailOrIdAndMasksIt() throws Exception {
		Persona agent = this.personas.supportAgent("search-agent");
		String email = "search-" + UUID.randomUUID() + "@example.com";
		TestUser user = emailUser(email);
		String masked = user.phone().substring(0, 5) + "****" + user.phone().substring(user.phone().length() - 3);
		String national = "0" + user.phone().substring(4);
		for (Map<String, String> params : List.of(Map.of("phone", user.phone()), Map.of("phone", national),
				Map.of("email", email.toUpperCase()), Map.of("id", user.id().toString()))) {
			String body = search(agent, params).andExpect(status().isOk())
				.andExpect(header().string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
				.andExpect(jsonPath("$.id").value(user.id().toString()))
				.andExpect(jsonPath("$.maskedPhone").value(masked))
				.andExpect(jsonPath("$.maskedEmail").value(email.charAt(0) + "***@example.com"))
				.andExpect(jsonPath("$.status").value("ACTIVE"))
				.andExpect(jsonPath("$.platformRoles").isEmpty())
				.andReturn()
				.getResponse()
				.getContentAsString();
			assertThat(body).doesNotContain(user.phone()).doesNotContain(email);
		}
		// the criterion is never accepted in the URL
		this.mvc.perform(get(USERS + "search").param("email", email).with(agent.bearer()))
			.andExpect(status().is4xxClientError())
			.andExpect(jsonPath("$.id").doesNotExist());
		// platform staff are flagged as such
		Persona moderator = this.personas.platformModerator("search-flagged");
		search(agent, Map.of("id", moderator.userId().toString())).andExpect(status().isOk())
			.andExpect(jsonPath("$.platformRoles[0]").value("PLATFORM_MODERATOR"));
		// every search is audited with its kind and result, never the value
		List<String> rows = this.jdbc.queryForList(
				"select coalesce(metadata::text, '') || ' ' || coalesce(changes::text, '') from audit_logs where action = 'user.search' and actor_user_id = ?",
				String.class, agent.userId());
		assertThat(rows).hasSize(5);
		assertThat(String.join("\n", rows)).doesNotContain(user.phone().substring(4))
			.doesNotContain(email)
			.doesNotContain(email.substring(0, email.indexOf('@')))
			.contains("\"criterion\": \"PHONE\"", "\"criterion\": \"EMAIL\"", "\"criterion\": \"ID\"", "FOUND");
	}

	@Test
	void searchTakesExactlyOneCriterionAndNeverMatchesPartially() throws Exception {
		Persona agent = this.personas.supportAgent("search-partial");
		String email = "partial-" + UUID.randomUUID() + "@example.com";
		TestUser user = emailUser(email);
		search(agent, Map.of()).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("user.search_one_criterion"));
		search(agent, Map.of("phone", user.phone(), "email", email)).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("user.search_one_criterion"));
		search(agent, Map.of("id", "not-a-uuid")).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("user.invalid_id"));
		search(agent, Map.of("phone", "0911")).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("user.invalid_phone"));
		// well-formed but partial or wildcard values are not matches
		search(agent, Map.of("email", "partial-" + email.substring(8, 14) + "@example.com")).andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("user.not_found"));
		search(agent, Map.of("email", "%@example.com")).andExpect(status().is4xxClientError());
		// A phone one digit away from the user's own is not a match: pick one nobody in the shared database has (another
		// test's random user can hold a neighbouring number, which made this assertion flaky).
		// Test personas take consecutive numbers, so the last digit alone can be fully taken: vary the last two digits.
		String prefix = user.phone().substring(0, user.phone().length() - 2);
		String otherPhone = null;
		for (int tail = 0; tail < 100 && otherPhone == null; tail++) {
			String candidate = prefix + String.format("%02d", tail);
			Integer taken = this.jdbc.queryForObject("select count(*) from users where phone_e164 = ?", Integer.class, candidate);
			if (!candidate.equals(user.phone()) && taken != null && taken == 0) otherPhone = candidate;
		}
		assertThat(otherPhone).as("a free neighbouring phone number").isNotNull();
		search(agent, Map.of("phone", otherPhone)).andExpect(status().isNotFound());
		// not-found searches are audited too
		assertThat(this.jdbc.queryForObject("""
				select count(*) from audit_logs where action = 'user.search' and actor_user_id = ? and outcome = 'FAILURE'
				  and metadata->>'result' = 'NOT_FOUND'""", Integer.class, agent.userId())).isGreaterThanOrEqualTo(2);
		// a deleted account is not found
		this.jdbc.update("update users set deleted_at = now() where id = ?", user.id());
		search(agent, Map.of("id", user.id().toString())).andExpect(status().isNotFound());
	}

	@Test
	void searchIsRateLimitedPerCaller() throws Exception {
		Persona agent = this.personas.supportAgent("search-limited");
		UUID nobody = UUID.randomUUID();
		for (int i = 0; i < 30; i++) {
			search(agent, Map.of("id", nobody.toString())).andExpect(status().isNotFound());
		}
		search(agent, Map.of("id", nobody.toString())).andExpect(status().isTooManyRequests())
			.andExpect(header().exists("Retry-After"))
			.andExpect(jsonPath("$.code").value("user.search_rate_limited"));
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where action = 'user.search' and actor_user_id = ? and outcome = 'DENIED'",
				Integer.class, agent.userId())).isEqualTo(1);
		// another caller is not affected
		search(this.personas.supportAgent("search-unlimited"), Map.of("id", nobody.toString())).andExpect(status().isNotFound());
	}

	// --- locks --------------------------------------------------------------------------------------------------------

	@Test
	void aLockRevokesEverySessionKeepsTheNoteOutOfTheAuditLogAndIsReversible() throws Exception {
		Persona moderator = this.personas.platformModerator("lock-moderator");
		TestUser target = userWithPhone();
		TokenPair session = session(target.id());
		getWithToken("/api/v1/me", session.accessToken()).andExpect(status().isOk());

		lockCall(moderator, target.id(), "lock", Map.of("reasonCode", "COMPROMISED", "note", "CANARY-LOCK-NOTE phone stolen"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("LOCKED"));
		assertThat(this.jdbc.queryForObject("select status from users where id = ?", String.class, target.id())).isEqualTo("LOCKED");
		// the access token is refused at once and the refresh token no longer works
		getWithToken("/api/v1/me", session.accessToken()).andExpect(status().isUnauthorized());
		postJson("/api/v1/auth/refresh", Map.of("refreshToken", session.refreshToken())).andExpect(status().isUnauthorized());
		assertThat(this.jdbc.queryForObject("select count(*) from auth_sessions where user_id = ? and revoked_at is null", Integer.class,
				target.id())).isZero();
		// a second lock is a conflict
		lockCall(moderator, target.id(), "lock", Map.of("reasonCode", "ABUSE")).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("user.already_locked"));

		// the note is in the lock history only
		JsonNode history = read(this.mvc.perform(get(USERS + target.id() + "/lock-history").with(moderator.bearer()))
			.andExpect(status().isOk()));
		assertThat(history.get("items")).hasSize(1);
		assertThat(history.get("items").get(0).get("note").asString()).isEqualTo("CANARY-LOCK-NOTE phone stolen");
		assertThat(history.get("items").get(0).get("reasonCode").asString()).isEqualTo("COMPROMISED");
		assertThat(history.get("items").get(0).get("actorId").asString()).isEqualTo(moderator.userId().toString());
		assertThat(this.jdbc.queryForList("select row_to_json(a)::text from audit_logs a where target_id = ? or actor_user_id = ?", String.class,
				target.id(), moderator.userId()))
			.isNotEmpty()
			.allSatisfy((row) -> assertThat(row).doesNotContain("CANARY").doesNotContain("stolen"));
		assertThat(this.jdbc.queryForObject("select metadata->>'reasonCode' from audit_logs where action = 'user.lock' and target_id = ?",
				String.class, target.id())).isEqualTo("COMPROMISED");

		// unlock, then a second unlock is a conflict; the person signs in again
		lockCall(moderator, target.id(), "unlock", Map.of("reasonCode", "OTHER")).andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("ACTIVE"));
		lockCall(moderator, target.id(), "unlock", Map.of("reasonCode", "OTHER")).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("user.not_locked"));
		getWithToken("/api/v1/me", session(target.id()).accessToken()).andExpect(status().isOk());
		history = read(this.mvc.perform(get(USERS + target.id() + "/lock-history?limit=1").with(moderator.bearer())));
		assertThat(history.get("items").get(0).get("action").asString()).isEqualTo("UNLOCK");
		assertThat(history.get("nextCursor").isNull()).isFalse();
		JsonNode older = read(this.mvc.perform(get(USERS + target.id() + "/lock-history?limit=1&cursor=" + history.get("nextCursor").asString())
			.with(moderator.bearer())));
		assertThat(older.get("items").get(0).get("action").asString()).isEqualTo("LOCK");
		// the history table is append-only
		assertThat(org.assertj.core.api.Assertions.catchThrowable(
				() -> this.jdbc.update("update account_lock_actions set note = 'changed' where user_id = ?", target.id())))
			.isNotNull();
	}

	@Test
	void lockRulesSelfPlatformStaffStatesAndInput() throws Exception {
		Persona moderator = this.personas.platformModerator("lock-rules-moderator");
		Persona admin = this.personas.platformAdmin();
		// nobody locks themself
		lockCall(moderator, moderator.userId(), "lock", Map.of("reasonCode", "OTHER")).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("user.cannot_lock_self"));
		// a moderator cannot lock platform staff; a platform administrator can
		Persona agent = this.personas.supportAgent("lock-rules-agent");
		lockCall(moderator, agent.userId(), "lock", Map.of("reasonCode", "ABUSE")).andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("user.lock_not_allowed"));
		Persona otherModerator = this.personas.platformModerator("lock-rules-other-moderator");
		lockCall(moderator, otherModerator.userId(), "lock", Map.of("reasonCode", "ABUSE")).andExpect(status().isForbidden());
		lockCall(admin, agent.userId(), "lock", Map.of("reasonCode", "ABUSE")).andExpect(status().isOk());
		// and only a platform administrator unlocks them again
		lockCall(moderator, agent.userId(), "unlock", Map.of("reasonCode", "OTHER")).andExpect(status().isForbidden());
		lockCall(admin, agent.userId(), "unlock", Map.of("reasonCode", "OTHER")).andExpect(status().isOk());
		// deactivated, deleted and suspended accounts are neither locked nor unlocked; unknown accounts are 404
		UUID deactivated = this.personas.createUser("lock-rules-deactivated", "DEACTIVATED");
		lockCall(moderator, deactivated, "lock", Map.of("reasonCode", "ABUSE")).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("user.not_lockable"));
		lockCall(moderator, deactivated, "unlock", Map.of("reasonCode", "ABUSE")).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("user.not_lockable"));
		UUID deleted = this.personas.createUser("lock-rules-deleted", "ACTIVE");
		this.jdbc.update("update users set deleted_at = now() where id = ?", deleted);
		lockCall(moderator, deleted, "lock", Map.of("reasonCode", "ABUSE")).andExpect(status().isConflict());
		UUID suspended = this.personas.createUser("lock-rules-suspended", "SUSPENDED");
		lockCall(moderator, suspended, "lock", Map.of("reasonCode", "ABUSE")).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("user.not_lockable"));
		lockCall(moderator, UUID.randomUUID(), "lock", Map.of("reasonCode", "ABUSE")).andExpect(status().isNotFound());
		this.mvc.perform(get(USERS + UUID.randomUUID() + "/lock-history").with(moderator.bearer())).andExpect(status().isNotFound());
		// a reason code is required, from the list (MODERATION_CASE is the system's own), and the note is bounded
		UUID target = this.personas.createUser("lock-rules-target", "ACTIVE");
		lockCall(moderator, target, "lock", Map.of("note", "no code")).andExpect(status().isBadRequest());
		lockCall(moderator, target, "lock", Map.of("reasonCode", "MODERATION_CASE")).andExpect(status().isBadRequest());
		lockCall(moderator, target, "lock", Map.of("reasonCode", "NOT_A_CODE")).andExpect(status().isBadRequest());
		lockCall(moderator, target, "lock", Map.of("reasonCode", "OTHER", "note", "x".repeat(501))).andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("user.lock_note_too_long"));
		assertThat(this.jdbc.queryForObject("select status from users where id = ?", String.class, target)).isEqualTo("ACTIVE");
		assertThat(this.jdbc.queryForObject("select count(*) from account_lock_actions where user_id = ?", Integer.class, target)).isZero();
		Map<String, Object> blankNote = new HashMap<>();
		blankNote.put("reasonCode", "LEGAL");
		blankNote.put("note", "   ");
		lockCall(moderator, target, "lock", blankNote).andExpect(status().isOk());
		assertThat(this.jdbc.queryForObject("select note from account_lock_actions where user_id = ?", String.class, target)).isNull();
	}

}
