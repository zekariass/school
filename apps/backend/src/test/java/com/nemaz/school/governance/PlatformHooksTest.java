package com.nemaz.school.governance;

import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.authorization.RoleCodes;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.security.AccessScope;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * M21b hooks of the platform modules: audit, authorization, platform administration, sync, system, media, moderation and
 * safeguarding. Ledgers and evidence are kept (and say why), a person's own technical rows and files go, and an export never shows a
 * lock, a case, an incident or another person's row.
 */
@IntegrationTest
class PlatformHooksTest extends HookTestSupport {

	private UUID user(String label) {
		return this.personas.newUser(label).userId();
	}

	@Test
	void auditExportsWhatThePersonDidAndKeepsTheLedger() {
		UUID actor = user("m21b-audit-actor");
		UUID other = user("m21b-audit-other");
		String marker = "m21b.test." + Ids.newId();
		this.jdbc.update("""
				insert into audit_logs (actor_user_id, action, outcome, ip, user_agent, metadata, changes)
				values (?, ?, 'SUCCESS', '203.0.113.7'::inet, 'TestAgent/1', '{"secret":"META-VALUE"}'::jsonb, '{"after":"CHANGE-VALUE"}'::jsonb)""", actor,
				marker);
		this.jdbc.update("insert into audit_logs (actor_user_id, action, outcome, target_type, target_id) values (?, 'm21b.other', 'SUCCESS', 'user', ?)",
				other, actor);
		String json = exportJson("audit", actor);
		assertThat(json).contains(marker, "203.0.113.7", "TestAgent/1").doesNotContain("META-VALUE", "CHANGE-VALUE", "m21b.other", other.toString());
		ErasureResult result = erase("audit", actor);
		assertThat(result.retained()).containsExactly(RetainedReason.LEGAL_RECORD);
		assertThat(count("select count(*) from audit_logs where actor_user_id = ?", actor)).isEqualTo(1);
		assertThatThrownBy(() -> this.databaseAdmin.jdbc().update("delete from audit_logs where actor_user_id = ?", actor)).hasMessageContaining("append-only");
		assertThat(erase("audit", user("m21b-audit-none")).outcome()).isEqualTo(ErasureResult.Outcome.NOTHING_HELD);
	}

	@Test
	void authorizationNeverEndsAnActiveRoleAndKeepsTheHistory() {
		UUID school = this.personas.newSchool("m21b-authz");
		UUID admin = this.personas.newTeacher(school, "m21b-authz-admin");
		UUID plain = user("m21b-authz-plain");
		this.personas.grant(admin, RoleCodes.SCHOOL_ADMIN, AccessScope.school(school));
		assertThat(exportJson("authorization", admin)).contains(RoleCodes.SCHOOL_ADMIN, school.toString(), "ACTIVE");
		assertThat(export("authorization", plain).isEmpty()).isTrue();
		assertThat(erase("authorization", admin).retained()).containsExactly(RetainedReason.ACTIVE_ROLE);
		this.jdbc.update("update role_assignments set status = 'REVOKED', revoked_at = now() where user_id = ?", admin);
		assertThat(erase("authorization", admin).retained()).containsExactly(RetainedReason.LEGAL_RECORD);
		assertThat(count("select count(*) from role_assignments where user_id = ?", admin)).isEqualTo(1);
		assertThat(erase("authorization", plain).outcome()).isEqualTo(ErasureResult.Outcome.NOTHING_HELD);
	}

	@Test
	void platformAdminExportsOnlyWhatIsTheirsAndNeverTheLockHistoryOfTheirOwnAccount() {
		UUID agent = user("m21b-pa-agent");
		UUID target = user("m21b-pa-target");
		this.jdbc.update("""
				insert into account_lock_actions (id, user_id, actor_id, action, reason_code, note) values (?, ?, ?, 'LOCK', 'SAFEGUARDING', 'Lock note SECRET-LOCK')""",
				Ids.newId(), target, agent);
		this.jdbc.update("""
				insert into support_access_sessions (id, agent_id, target_user_id, reason_code, reason, opened_at, expires_at)
				values (?, ?, ?, 'SIGN_IN_PROBLEM', 'Agent wrote: cannot sign in SECRET-REASON', now(), now() + interval '30 minutes')""", Ids.newId(), agent,
				target);
		String agentJson = exportJson("platformadmin", agent);
		assertThat(agentJson).contains("SAFEGUARDING", "SECRET-REASON").doesNotContain(target.toString(), "SECRET-LOCK");
		String targetJson = exportJson("platformadmin", target);
		assertThat(targetJson).contains("SIGN_IN_PROBLEM").doesNotContain("SAFEGUARDING", "SECRET-LOCK", "SECRET-REASON", agent.toString(), "LOCK");
		assertThat(erase("platformadmin", target).retained()).containsExactly(RetainedReason.LEGAL_RECORD);
		assertThat(erase("platformadmin", agent).retained()).containsExactly(RetainedReason.LEGAL_RECORD);
		assertThat(count("select count(*) from account_lock_actions where user_id = ?", target)).isEqualTo(1);
		assertThat(count("select count(*) from support_access_sessions where agent_id = ?", agent)).isEqualTo(1);
		assertThat(erase("platformadmin", user("m21b-pa-none")).outcome()).isEqualTo(ErasureResult.Outcome.NOTHING_HELD);
	}

	@Test
	void syncExportsTheSendersOperationsWithoutPayloadsAndErasureDeletesThemAndEmptiesPayloadsAboutAChild() {
		UUID school = this.personas.newSchool("m21b-sync");
		UUID teacher = this.personas.newTeacher(school, "m21b-sync-teacher");
		UUID otherTeacher = this.personas.newTeacher(school, "m21b-sync-teacher2");
		UUID child = this.personas.newStudent(school, "Abel");
		this.jdbc.update("""
				insert into sync_operations (id, user_id, device_id, client_operation_id, school_id, operation_type, entity_type, entity_id, payload, status,
				                             client_created_at, recorded_at)
				values (?, ?, ?, ?, ?, 'ATTENDANCE_MARK', 'attendance', ?, ?::jsonb, 'APPLIED', now(), now())""", Ids.newId(), teacher, Ids.newId(), Ids.newId(),
				school, Ids.newId(), "{\"student\":\"" + child + "\",\"mark\":\"ABSENT\"}");
		UUID about = Ids.newId();
		this.jdbc.update("""
				insert into sync_operations (id, user_id, device_id, client_operation_id, school_id, operation_type, entity_type, entity_id, payload, status,
				                             client_created_at, recorded_at)
				values (?, ?, ?, ?, ?, 'ATTENDANCE_MARK', 'attendance', ?, ?::jsonb, 'APPLIED', now(), now())""", about, otherTeacher, Ids.newId(), Ids.newId(),
				school, child, "{\"student\":\"" + child + "\",\"mark\":\"LATE\"}");
		String json = exportJson("sync", teacher);
		assertThat(json).contains("ATTENDANCE_MARK").doesNotContain("ABSENT", child.toString());
		assertThat(export("sync", child).isEmpty()).isTrue();
		assertThat(erase("sync", teacher).outcome()).isEqualTo(ErasureResult.Outcome.ERASED);
		assertThat(count("select count(*) from sync_operations where user_id = ?", teacher)).isZero();
		assertThat(erase("sync", child).outcome()).isEqualTo(ErasureResult.Outcome.ERASED);
		assertThat(this.jdbc.queryForMap("select payload, status from sync_operations where id = ?", about)).containsEntry("payload", null)
			.containsEntry("status", "APPLIED");
		assertThat(erase("sync", child).outcome()).isEqualTo(ErasureResult.Outcome.NOTHING_HELD);
	}

	@Test
	void systemDeletesTheIdempotencyRecordsOfThePerson() {
		UUID person = user("m21b-system");
		UUID other = user("m21b-system-other");
		this.jdbc.update("insert into idempotency_keys (key, user_id, request_hash, response_status, response_body, expires_at) values ('k1', ?, 'h', 201, '{\"name\":\"A child\"}'::jsonb, now() + interval '1 day')",
				person);
		this.jdbc.update("insert into idempotency_keys (key, user_id, request_hash, expires_at) values ('k1', ?, 'h', now() + interval '1 day')", other);
		assertThat(export("system", person).isEmpty()).isTrue();
		assertThat(erase("system", person).outcome()).isEqualTo(ErasureResult.Outcome.ERASED);
		assertThat(count("select count(*) from idempotency_keys where user_id = ?", person)).isZero();
		assertThat(count("select count(*) from idempotency_keys where user_id = ?", other)).isEqualTo(1);
		assertThat(erase("system", person).outcome()).isEqualTo(ErasureResult.Outcome.NOTHING_HELD);
	}

	private UUID media(UUID owner, UUID school, String status, String filename) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into media (id, owner_id, school_id, purpose, context_type, context_id, bucket, object_key, original_filename, mime_type, media_kind,
				                   size_bytes, status)
				values (?, ?, ?, 'POST', 'SCHOOL', ?, 'bucket', ?, ?, 'image/jpeg', 'IMAGE', 10, ?)""", id, owner, school, school, "k-" + id, filename, status);
		return id;
	}

	@Test
	void mediaExportsTheOwnUploadsAndErasureDiscardsUnusableOnesAndClearsFileNames() {
		UUID school = this.personas.newSchool("m21b-media");
		UUID person = this.personas.newTeacher(school, "m21b-media-person");
		UUID other = this.personas.newTeacher(school, "m21b-media-other");
		UUID pending = media(person, school, "PENDING_UPLOAD", "abel-birthday.jpg");
		UUID ready = media(person, school, "READY", "class-photo-abel.jpg");
		UUID othersFile = media(other, school, "READY", "other.jpg");
		String json = exportJson("media", person);
		assertThat(json).contains("abel-birthday.jpg", "class-photo-abel.jpg", pending.toString()).doesNotContain("other.jpg", othersFile.toString());
		ErasureResult result = erase("media", person);
		assertThat(result.outcome()).isEqualTo(ErasureResult.Outcome.PARTLY_RETAINED);
		assertThat(result.retained()).containsExactly(RetainedReason.LEGAL_RECORD);
		assertThat(this.jdbc.queryForObject("select status from media where id = ?", String.class, pending)).isEqualTo("DELETED");
		assertThat(this.jdbc.queryForObject("select status from media where id = ?", String.class, ready)).isEqualTo("READY");
		assertThat(count("select count(*) from media where owner_id = ? and original_filename is not null", person)).isZero();
		assertThat(this.jdbc.queryForObject("select original_filename from media where id = ?", String.class, othersFile)).isEqualTo("other.jpg");
		assertThat(erase("media", person).outcome()).isEqualTo(ErasureResult.Outcome.RETAINED);
	}

	@Test
	void moderationExportsOnlyTheReportsThePersonFiledAndKeepsEverythingAsEvidence() {
		UUID school = this.personas.newSchool("m21b-moderation");
		UUID reporter = this.personas.newTeacher(school, "m21b-mod-reporter");
		UUID subject = this.personas.newStudent(school, "Reported");
		UUID target = Ids.newId();
		UUID caseId = Ids.newId();
		this.jdbc.update("""
				insert into moderation_cases (id, school_id, queue, target_type, target_id, subject_user_id, status, priority)
				values (?, ?, 'SCHOOL', 'POST', ?, ?, 'OPEN', 'HIGH')""", caseId, school, target, subject);
		this.jdbc.update("""
				insert into content_reports (id, case_id, reporter_id, reporter_role, school_id, target_type, target_id, reason_code, details)
				values (?, ?, ?, 'TEACHER', ?, 'POST', ?, 'HARASSMENT', 'My own words about it')""", Ids.newId(), caseId, reporter, school, target);
		String json = exportJson("moderation", reporter);
		assertThat(json).contains("My own words about it", "HARASSMENT").doesNotContain(caseId.toString(), "HIGH", subject.toString(), "OPEN");
		// the person reported gets nothing, not even a hint that a case exists
		assertThat(export("moderation", subject).isEmpty()).isTrue();
		assertThat(erase("moderation", reporter).retained()).containsExactly(RetainedReason.MODERATION_EVIDENCE);
		assertThat(erase("moderation", subject).retained()).containsExactly(RetainedReason.MODERATION_EVIDENCE);
		assertThat(count("select count(*) from content_reports where reporter_id = ?", reporter)).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select subject_user_id from moderation_cases where id = ?", UUID.class, caseId)).isEqualTo(subject);
		assertThat(erase("moderation", user("m21b-mod-none")).outcome()).isEqualTo(ErasureResult.Outcome.NOTHING_HELD);
	}

	@Test
	void safeguardingNeverExportsAndKeepsEveryIncident() {
		UUID school = this.personas.newSchool("m21b-safeguarding");
		UUID lead = this.personas.newTeacher(school, "m21b-sg-lead");
		UUID child = this.personas.newStudent(school, "Concerned");
		this.jdbc.update("""
				insert into safeguarding_incidents (id, school_id, raised_by, concerned_student_id, category, severity, narrative_enc)
				values (?, ?, ?, ?, 'WELLBEING', 'MEDIUM', 'enc-narrative')""", Ids.newId(), school, lead, child);
		assertThat(export("safeguarding", child).isEmpty()).isTrue();
		assertThat(export("safeguarding", lead).isEmpty()).isTrue();
		assertThat(erase("safeguarding", child).retained()).containsExactly(RetainedReason.SAFEGUARDING_RECORD);
		assertThat(erase("safeguarding", lead).retained()).containsExactly(RetainedReason.SAFEGUARDING_RECORD);
		assertThat(count("select count(*) from safeguarding_incidents where concerned_student_id = ?", child)).isEqualTo(1);
		assertThat(erase("safeguarding", user("m21b-sg-none")).outcome()).isEqualTo(ErasureResult.Outcome.NOTHING_HELD);
	}

}
