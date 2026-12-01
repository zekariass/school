package com.nemaz.school.platformadmin;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.moderation.ModerationTestSupport;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * M13d support view (docs/Safeguarding_Rules.md S7.4): a mandatory reason, the 30-minute time box, only the agent's own open
 * session, no session on oneself or on platform staff, every open and read audited without the reason text, and NO content in
 * the answer (messages, posts, children's names, notification texts, audit metadata, lock notes, tokens).
 */
@IntegrationTest
class SupportViewTest extends ModerationTestSupport {

	private static final String SESSIONS = "/api/v1/platform/support/sessions";

	private static final String REASON = "The parent cannot sign in on the new phone";

	private JsonNode open(Persona agent, UUID target, int status) throws Exception {
		return call(HttpMethod.POST, SESSIONS, agent, body("userId", target, "reasonCode", "SIGN_IN_PROBLEM", "reason", REASON), status);
	}

	private UUID openId(Persona agent, UUID target) throws Exception {
		return UUID.fromString(open(agent, target, 201).get("id").asString());
	}

	private String view(Persona agent, UUID session, int status) throws Exception {
		return perform(HttpMethod.GET, SESSIONS + "/" + session + "/account", agent, null).andReturn().getResponse().getContentAsString();
	}

	@Test
	void anOpenNeedsAReasonCodeAndAReasonOfTenToFiveHundredCharacters() throws Exception {
		Persona agent = this.personas.supportAgent("support-reason");
		UUID target = this.personas.createUser("support-reason-target", "ACTIVE");
		assertThat(statusOf(HttpMethod.POST, SESSIONS, agent, body("userId", target, "reasonCode", "OTHER"))).isEqualTo(400);
		assertThat(code(call(HttpMethod.POST, SESSIONS, agent, body("userId", target, "reasonCode", "OTHER", "reason", "  short ​  "), 400)))
			.isEqualTo("support.reason_required");
		assertThat(code(call(HttpMethod.POST, SESSIONS, agent, body("userId", target, "reasonCode", "OTHER", "reason", "x".repeat(501)), 400)))
			.isEqualTo("support.reason_too_long");
		assertThat(statusOf(HttpMethod.POST, SESSIONS, agent, body("userId", target, "reason", REASON))).isEqualTo(400);
		assertThat(statusOf(HttpMethod.POST, SESSIONS, agent, body("userId", target, "reasonCode", "CURIOSITY", "reason", REASON))).isEqualTo(400);
		assertThat(code(call(HttpMethod.POST, SESSIONS, agent, body("userId", UUID.randomUUID(), "reasonCode", "OTHER", "reason", REASON), 404)))
			.isEqualTo("user.not_found");
		assertThat(this.jdbc.queryForObject("select count(*) from support_access_sessions where agent_id = ?", Integer.class, agent.userId())).isZero();
	}

	@Test
	void theWindowIsTimeBoxedOwnedAndClosable() throws Exception {
		Persona agent = this.personas.supportAgent("support-box");
		Persona otherAgent = this.personas.supportAgent("support-box-other");
		Persona admin = this.personas.platformAdmin();
		UUID target = this.personas.createUser("support-box-target", "ACTIVE");
		JsonNode opened = open(agent, target, 201);
		UUID session = UUID.fromString(opened.get("id").asString());
		assertThat(java.time.Instant.parse(opened.get("expiresAt").asString()))
			.isEqualTo(java.time.Instant.parse(opened.get("openedAt").asString()).plus(Duration.ofMinutes(30)));
		assertThat(perform(HttpMethod.GET, SESSIONS + "/" + session + "/account", agent, null).andReturn().getResponse().getStatus()).isEqualTo(200);
		// somebody else's session, even a platform administrator's view of it, and an unknown id: the same 404
		for (Persona other : List.of(otherAgent, admin)) {
			assertThat(code(call(HttpMethod.GET, SESSIONS + "/" + session + "/account", other, null, 404))).isEqualTo("support.session_not_found");
			assertThat(statusOf(HttpMethod.POST, SESSIONS + "/" + session + "/close", other, null)).isEqualTo(404);
		}
		assertThat(code(call(HttpMethod.GET, SESSIONS + "/" + UUID.randomUUID() + "/account", agent, null, 404))).isEqualTo("support.session_not_found");
		// the agent's open windows
		assertThat(get(SESSIONS + "/mine", agent).findValuesAsString("id")).containsExactly(session.toString());
		// past the time box: 404, and it cannot be closed or extended any more
		try {
			this.clock.advance(Duration.ofMinutes(30).plusSeconds(1));
			assertThat(code(call(HttpMethod.GET, SESSIONS + "/" + session + "/account", agent, null, 404))).isEqualTo("support.session_not_found");
			assertThat(statusOf(HttpMethod.POST, SESSIONS + "/" + session + "/close", agent, null)).isEqualTo(404);
			assertThat(get(SESSIONS + "/mine", agent)).isEmpty();
		}
		finally {
			this.clock.reset();
		}
		// a closed window is 404 too
		UUID second = openId(agent, target);
		assertThat(statusOf(HttpMethod.POST, SESSIONS + "/" + second + "/close", agent, null)).isEqualTo(204);
		assertThat(code(call(HttpMethod.GET, SESSIONS + "/" + second + "/account", agent, null, 404))).isEqualTo("support.session_not_found");
		assertThat(statusOf(HttpMethod.POST, SESSIONS + "/" + second + "/close", agent, null)).isEqualTo(404);
		// the rows cannot be rewritten
		assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> this.jdbc.update(
				"update support_access_sessions set expires_at = expires_at + interval '10 minutes' where id = ?", session))).isNotNull();
		assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> this.jdbc.update(
				"delete from support_access_sessions where id = ?", session))).isNotNull();
	}

	@Test
	void noWindowOnOneselfOrOnPlatformStaff() throws Exception {
		Persona agent = this.personas.supportAgent("support-staff");
		assertThat(code(open(agent, agent.userId(), 403))).isEqualTo("support.target_not_allowed");
		for (Persona staff : List.of(this.personas.supportAgent("support-staff-colleague"), this.personas.platformModerator("support-staff-pm"),
				this.personas.platformAdmin(), this.personas.platformLead("support-staff-lead"))) {
			assertThat(code(open(agent, staff.userId(), 403))).isEqualTo("support.target_not_allowed");
		}
		assertThat(code(open(agent, this.personas.get(com.nemaz.school.support.Personas.Name.COUNTRY_ADMIN_ET).userId(), 403)))
			.isEqualTo("support.target_not_allowed");
		// refusals are audited too
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where action = 'support.session.opened' and outcome = 'DENIED' and actor_user_id = ?",
				Integer.class, agent.userId())).isEqualTo(6);
		// a target who becomes platform staff after the open cannot be read any more
		UUID target = this.personas.createUser("support-staff-later", "ACTIVE");
		UUID session = openId(agent, target);
		this.personas.grant(target, com.nemaz.school.authorization.RoleCodes.SUPPORT_AGENT, com.nemaz.school.common.security.AccessScope.platform());
		assertThat(code(call(HttpMethod.GET, SESSIONS + "/" + session + "/account", agent, null, 403))).isEqualTo("support.target_not_allowed");
	}

	@Test
	void everyOpenAndReadIsAuditedWithoutTheReasonAndListedToAdministrators() throws Exception {
		Persona agent = this.personas.supportAgent("support-audit");
		UUID target = this.personas.createUser("support-audit-target", "ACTIVE");
		UUID session = UUID.fromString(call(HttpMethod.POST, SESSIONS, agent,
				body("userId", target, "reasonCode", "NOTIFICATIONS", "reason", "PLANTED-REASON the parent gets no notifications"), 201)
			.get("id")
			.asString());
		call(HttpMethod.GET, SESSIONS + "/" + session + "/account", agent, null, 200);
		call(HttpMethod.GET, SESSIONS + "/" + session + "/account", agent, null, 200);
		List<String> actions = this.jdbc.queryForList("select action from audit_logs where actor_user_id = ? and target_id = ? order by id", String.class,
				agent.userId(), target);
		assertThat(actions).containsExactly("support.session.opened", "support.account.read", "support.account.read");
		assertThat(this.jdbc.queryForList("select row_to_json(a)::text from audit_logs a where actor_user_id = ?", String.class, agent.userId()))
			.allSatisfy((row) -> assertThat(row).doesNotContain("PLANTED").contains(session.toString()));
		// platform administrators see every window with its reason text and read count; the agent cannot list them
		Persona admin = this.personas.platformAdmin();
		JsonNode list = get(SESSIONS + "?agentId=" + agent.userId(), admin);
		assertThat(list.get("items")).hasSize(1);
		JsonNode row = list.get("items").get(0);
		assertThat(row.get("reason").asString()).isEqualTo("PLANTED-REASON the parent gets no notifications");
		assertThat(row.get("readCount").asInt()).isEqualTo(2);
		assertThat(row.get("state").asString()).isEqualTo("OPEN");
		assertThat(row.get("targetUserId").asString()).isEqualTo(target.toString());
		assertThat(get(SESSIONS + "?targetUserId=" + UUID.randomUUID(), admin).get("items")).isEmpty();
		assertThat(statusOf(HttpMethod.GET, SESSIONS, agent, null)).isEqualTo(403);
		// the audit viewer finds them by prefix and counts them
		JsonNode counts = get("/api/v1/platform/audit-logs/counts?actionPrefix=support.", admin);
		assertThat(counts.findValuesAsString("action")).contains("support.session.opened", "support.account.read");
	}

	@Test
	void theViewOfAGuardianATeacherAndAStudentHoldsNoContent() throws Exception {
		Msg m = school("support-content");
		// content around the people: a message, a post, a notification with a title and body, an audit row with metadata
		UUID thread = parentTeacherThread(m);
		send(m.g1(), thread, "PLANTED-MESSAGE-BODY about my child");
		post(m, m.lead().userId(), "TEACHER", "PLANTED-POST-BODY with photos of Abel");
		for (Persona who : List.of(m.g1(), m.lead(), m.student1())) {
			UUID notification = Ids.newId();
			this.jdbc.update("""
					insert into notifications (id, user_id, type_code, school_id, title, body, data)
					values (?, ?, 'TEST_NOTIFICATION', ?, 'PLANTED-NOTIFICATION-TITLE Abel', 'PLANTED-NOTIFICATION-BODY', '{"path": "/PLANTED-DATA"}'::jsonb)""",
					notification, who.userId(), m.schoolId());
			this.jdbc.update("""
					insert into notification_deliveries (notification_id, channel, destination, provider, status, last_error, last_attempt_at)
					values (?, 'PUSH', 'PLANTED-DESTINATION', 'EXPO', 'FAILED', 'PLANTED provider said something about the number 0911', now())""",
					notification);
			this.jdbc.update("""
					insert into audit_logs (actor_user_id, action, target_type, target_id, outcome, ip, user_agent, metadata, changes)
					values (?, 'test.canary', 'user', ?, 'SUCCESS', '10.9.8.7', 'PLANTED-AGENT', '{"x": "PLANTED-META"}'::jsonb,
					        '{"before": "PLANTED-CHANGES"}'::jsonb)""", who.userId(), who.userId());
			this.jdbc.update("""
					insert into audit_logs (actor_user_id, action, target_type, target_id, outcome)
					values (?, 'safeguarding.incident.open', 'safeguarding_incident', ?, 'SUCCESS')""", who.userId(), UUID.randomUUID());
			device(who);
		}
		Persona pm = this.personas.platformModerator("support-content-pm");
		call(HttpMethod.POST, "/api/v1/platform/users/" + m.g1().userId() + "/lock", pm, body("reasonCode", "ABUSE", "note", "PLANTED-LOCK-NOTE"), 200);
		Persona agent = this.personas.supportAgent("support-content-agent");

		// the guardian: memberships as counts only, never the child's name or id
		String guardian = view(agent, openId(agent, m.g1().userId()), 200);
		assertNoContent(guardian, m);
		assertThat(guardian).doesNotContain(m.s1().toString()).doesNotContain("Abel");
		JsonNode g = this.json.readTree(guardian);
		JsonNode membership = g.get("memberships").get(0);
		assertThat(membership.get("schoolId").asString()).isEqualTo(m.schoolId().toString());
		assertThat(membership.get("guardian").get("linkedChildren").asInt()).isEqualTo(1);
		assertThat(membership.get("guardian").get("links").get(0).get("status").asString()).isEqualTo("ACTIVE");
		assertThat(g.get("lock").get("locked").asBoolean()).isTrue();
		assertThat(g.get("lock").get("latestReasonCode").asString()).isEqualTo("ABUSE");
		assertThat(g.get("notificationDeliveries").findValuesAsString("failureCode")).contains("OTHER");
		assertThat(g.get("notificationDeliveries").findValuesAsString("notificationType")).contains("TEST_NOTIFICATION");
		assertThat(g.get("recentActivity").findValuesAsString("action")).contains("test.canary").doesNotContain("safeguarding.incident.open");
		assertThat(g.get("account").get("maskedPhone").asString()).contains("****");

		// the teacher: no student names either
		String teacher = view(agent, openId(agent, m.lead().userId()), 200);
		assertNoContent(teacher, m);
		assertThat(teacher).doesNotContain("Abel").doesNotContain("Bethlehem").doesNotContain("Chala");
		assertThat(this.json.readTree(teacher).get("memberships").get(0).get("staff").get("staffType").asString()).isEqualTo("TEACHER");
		assertThat(this.json.readTree(teacher).get("devices").findValuesAsString("platform")).contains("ANDROID");

		// the student: their own name is the account itself, nothing else
		String student = view(agent, openId(agent, m.student1().userId()), 200);
		assertNoContent(student, m);
		assertThat(this.json.readTree(student).get("memberships").get(0).get("student").get("status").asString()).isEqualTo("ACTIVE");
		assertThat(student).doesNotContain("Bethlehem").doesNotContain("Chala");
	}

	private static void assertNoContent(String view, Msg m) {
		assertThat(view).doesNotContain("PLANTED")
			.doesNotContain("10.9.8.7")
			.doesNotContain("ExponentPushToken")
			.doesNotContain("refresh")
			.doesNotContain("token");
	}

}
