package com.nemaz.school.governance;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.guardians.application.GuardianRetention;
import com.nemaz.school.moderation.application.ModerationRetention;
import com.nemaz.school.notifications.application.NotificationRetention;
import com.nemaz.school.portfolio.application.PortfolioRetention;
import com.nemaz.school.support.MutableClock;
import com.nemaz.school.support.Personas;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * M21a retention purges: nothing runs while the switch is off; a purge applies each row's own policy (school, else country, else
 * platform) and <b>never touches data of a person or a school under a legal hold</b>; the portfolio retention releases evidence
 * holds whose case is gone (U-27) and removes old tombstones with their append-only history; invitations are anonymized; the
 * existing moderation purge honours a governance hold too.
 */
@IntegrationTest
class RetentionPurgeTest {

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	Personas personas;

	@Autowired
	SettingsService settings;

	@Autowired
	JsonMapper json;

	@Autowired
	CacheManager caches;

	@Autowired
	MutableClock clock;

	@Autowired
	NotificationRetention notifications;

	@Autowired
	PortfolioRetention portfolio;

	@Autowired
	GuardianRetention invitations;

	@Autowired
	ModerationRetention moderation;

	private final List<UUID> holds = new ArrayList<>();

	private final List<UUID> schoolPolicies = new ArrayList<>();

	@AfterEach
	void restore() {
		try {
			this.settings.clear("governance.retention.enabled", SettingScope.platform(), this.personas.platformAdmin().userId());
		}
		catch (RuntimeException ex) {
			// not set
		}
		this.caches.getCache("school-configuration").clear();
		this.holds.forEach((id) -> this.jdbc.update(
				"update legal_holds set released_at = greatest(now(), placed_at), released_by = placed_by where id = ? and released_at is null",
				id));
		this.schoolPolicies.forEach((id) -> this.jdbc.update("delete from retention_policies where id = ?", id));
		this.clock.reset();
	}

	private void retentionOn() {
		this.settings.set("governance.retention.enabled", SettingScope.platform(), this.json.valueToTree(true),
				this.personas.platformAdmin().userId());
		this.caches.getCache("school-configuration").clear();
	}

	private Timestamp daysAgo(int days) {
		return Timestamp.from(this.clock.instant().minus(Duration.ofDays(days)));
	}

	private void hold(String type, UUID target) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into legal_holds (id, target_type, target_id, reason_code, placed_by, placed_at) values (?, ?, ?, 'LITIGATION', ?, now())""",
				id, type, target, this.personas.platformAdmin().userId());
		this.holds.add(id);
	}

	private UUID notification(UUID user, UUID school, int ageDays) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into notifications (id, user_id, type_code, school_id, title, created_at) values (?, ?, 'NEW_POST', ?, 'A title', ?)""",
				id, user, school, daysAgo(ageDays));
		return id;
	}

	private boolean exists(String table, UUID id) {
		return this.jdbc.queryForObject("select exists (select 1 from " + table + " where id = ?)", Boolean.class, id);
	}

	@Test
	void nothingIsPurgedWhileRetentionIsOff() {
		UUID school = this.personas.newSchool("Retention off");
		UUID user = this.personas.createUser("retention-off", "ACTIVE");
		UUID old = notification(user, school, 900);
		assertThat(this.notifications.purgeExpired()).isZero();
		assertThat(this.portfolio.purgeExpired()).isZero();
		assertThat(this.invitations.purgeExpired()).isZero();
		assertThat(exists("notifications", old)).isTrue();
	}

	@Test
	void notificationsPastTheirPolicyGoButNeverThoseOfAHeldPersonOrSchool() {
		UUID school = this.personas.newSchool("Retention notifications");
		UUID heldSchool = this.personas.newSchool("Retention held school");
		UUID shortSchool = this.personas.newSchool("Retention short policy");
		UUID user = this.personas.createUser("retention-user", "ACTIVE");
		UUID heldUser = this.personas.createUser("retention-held-user", "ACTIVE");
		UUID oldOfUser = notification(user, school, 400);
		UUID oldWithoutSchool = notification(user, null, 400);
		UUID recent = notification(user, school, 30);
		UUID oldOfHeldUser = notification(heldUser, school, 400);
		UUID oldInHeldSchool = notification(user, heldSchool, 400);
		UUID sixtyDaysInShortSchool = notification(user, shortSchool, 60);
		UUID sixtyDaysElsewhere = notification(user, school, 60);
		this.schoolPolicies.add(this.jdbc.queryForObject("""
				insert into retention_policies (scope_type, school_id, data_category, retention_days, action)
				values ('SCHOOL', ?, 'NOTIFICATIONS', 30, 'DELETE') returning id""", UUID.class, shortSchool));
		hold("USER", heldUser);
		hold("SCHOOL", heldSchool);
		retentionOn();

		assertThat(this.notifications.purgeExpired()).isGreaterThanOrEqualTo(3);
		assertThat(exists("notifications", oldOfUser)).isFalse();
		assertThat(exists("notifications", oldWithoutSchool)).isFalse();
		assertThat(exists("notifications", sixtyDaysInShortSchool)).as("the school's own, shorter policy").isFalse();
		assertThat(exists("notifications", recent)).isTrue();
		assertThat(exists("notifications", sixtyDaysElsewhere)).as("the platform policy (365 days) applies there").isTrue();
		assertThat(exists("notifications", oldOfHeldUser)).as("a person under a legal hold").isTrue();
		assertThat(exists("notifications", oldInHeldSchool)).as("a school under a legal hold").isTrue();
		// idempotent: a second pass finds nothing of these
		this.notifications.purgeExpired();
		assertThat(exists("notifications", oldOfHeldUser)).isTrue();
		assertThat(exists("notifications", recent)).isTrue();
	}

	private UUID portfolioOf(UUID school, UUID student) {
		UUID id = Ids.newId();
		this.jdbc.update("insert into portfolios (id, student_id, school_id) values (?, ?, ?)", id, student, school);
		return id;
	}

	private UUID deletedItem(UUID school, UUID portfolio, UUID student, int deletedDaysAgo, UUID caseId) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into portfolio_items (id, portfolio_id, school_id, student_id, created_by, item_type, title, text_content, status,
				                             deleted_at, deleted_by, moderation_case_id)
				values (?, ?, ?, ?, ?, 'TEXT', ?, 'What I wrote', 'SUBMITTED', ?, ?, ?)""", id, portfolio, school, student, student,
				(caseId != null) ? "Held work" : null, daysAgo(deletedDaysAgo), student, caseId);
		this.jdbc.update("insert into portfolio_approvals (item_id, action, to_status, actor_id, note) values (?, 'DELETED', null, ?, 'gone')",
				id, student);
		return id;
	}

	@Test
	void portfolioTombstonesGoWithTheirHistoryAndEvidenceHoldsEndWithTheirCase() {
		UUID school = this.personas.newSchool("Retention portfolio");
		UUID heldSchool = this.personas.newSchool("Retention portfolio held");
		UUID student = this.personas.newStudent(school, "Retention Kid");
		UUID heldStudent = this.personas.newStudent(heldSchool, "Retention Held Kid");
		UUID p = portfolioOf(school, student);
		UUID heldP = portfolioOf(heldSchool, heldStudent);
		UUID oldTombstone = deletedItem(school, p, student, 400, null);
		UUID recentTombstone = deletedItem(school, p, student, 10, null);
		UUID tombstoneInHeldSchool = deletedItem(heldSchool, heldP, heldStudent, 400, null);
		UUID liveCase = Ids.newId();
		UUID heldByLiveCase = deletedItem(school, p, student, 10, liveCase);
		this.jdbc.update("""
				insert into moderation_cases (id, school_id, queue, target_type, target_id, status) values (?, ?, 'SCHOOL', 'PORTFOLIO_ITEM', ?, 'OPEN')""",
				liveCase, school, heldByLiveCase);
		UUID heldByPurgedCase = deletedItem(school, p, student, 10, Ids.newId());
		hold("SCHOOL", heldSchool);
		retentionOn();
		try {
			assertThat(this.portfolio.purgeExpired()).isGreaterThanOrEqualTo(2);
			assertThat(exists("portfolio_items", oldTombstone)).isFalse();
			assertThat(this.jdbc.queryForObject("select count(*) from portfolio_approvals where item_id = ?", Integer.class, oldTombstone))
				.as("the append-only history goes through the retention hatch").isZero();
			assertThat(exists("portfolio_items", recentTombstone)).isTrue();
			assertThat(exists("portfolio_items", tombstoneInHeldSchool)).as("held school").isTrue();
			// the evidence hold of a case that still exists stays, with its text
			assertThat(this.jdbc.queryForObject("select title from portfolio_items where id = ?", String.class, heldByLiveCase))
				.isEqualTo("Held work");
			// the case is gone (its retention ended): the hold is released and the postponed delete erases the text
			assertThat(this.jdbc.queryForMap("select title, text_content, moderation_case_id from portfolio_items where id = ?",
					heldByPurgedCase))
				.containsEntry("title", null)
				.containsEntry("text_content", null)
				.containsEntry("moderation_case_id", null);
		}
		finally {
			this.jdbc.update("delete from moderation_cases where id = ?", liveCase);
		}
	}

	@Test
	void endedInvitationsLoseTheirDestinationUnlessTheirSchoolIsHeld() {
		UUID school = this.personas.newSchool("Retention invitations");
		UUID heldSchool = this.personas.newSchool("Retention invitations held");
		UUID inviter = this.personas.createUser("retention-inviter", "ACTIVE");
		UUID child = this.personas.newStudent(school, "Invited Kid");
		UUID heldChild = this.personas.newStudent(heldSchool, "Invited Held Kid");
		UUID old = invitation(school, child, inviter, 400);
		UUID live = invitation(school, child, inviter, -5);
		UUID oldInHeldSchool = invitation(heldSchool, heldChild, inviter, 400);
		hold("SCHOOL", heldSchool);
		retentionOn();
		assertThat(this.invitations.purgeExpired()).isGreaterThanOrEqualTo(1);
		assertThat(destination(old)).isNull();
		assertThat(this.jdbc.queryForObject("select guardian_name from invitations where id = ?", String.class, old)).isNull();
		assertThat(destination(live)).isNotNull();
		assertThat(destination(oldInHeldSchool)).isNotNull();
	}

	/** An invitation that expired {@code expiredDaysAgo} ago (negative: still live). */
	private UUID invitation(UUID school, UUID child, UUID inviter, int expiredDaysAgo) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into invitations (id, invitation_type, school_id, student_id, relationship_type, guardian_name, channel,
				                         destination_e164, token_hash, status, invited_by, expires_at)
				values (?, 'GUARDIAN_LINK', ?, ?, 'MOTHER', 'Typed Name', 'SMS', ?, ?, 'SENT', ?, ?)""", id, school, child,
				Personas.newPhone(), UUID.randomUUID().toString(), inviter, daysAgo(expiredDaysAgo));
		return id;
	}

	private String destination(UUID invitation) {
		return this.jdbc.queryForObject("select destination_e164 from invitations where id = ?", String.class, invitation);
	}

	@Test
	void theModerationPurgeKeepsTheCasesOfAHeldSchool() {
		UUID school = this.personas.newSchool("Retention moderation");
		UUID heldSchool = this.personas.newSchool("Retention moderation held");
		UUID open = Ids.newId();
		UUID kept = Ids.newId();
		Timestamp resolved = Timestamp.from(Instant.now().minus(Duration.ofDays(365 * 3 + 2)));
		for (Object[] row : new Object[][] { { open, school }, { kept, heldSchool } }) {
			this.jdbc.update("""
					insert into moderation_cases (id, school_id, queue, target_type, target_id, status, decision, resolved_at)
					values (?, ?, 'SCHOOL', 'POST', ?, 'RESOLVED', 'NO_ACTION', ?)""", row[0], row[1], Ids.newId(), resolved);
		}
		hold("SCHOOL", heldSchool);
		try {
			this.moderation.purgeExpired();
			assertThat(exists("moderation_cases", open)).isFalse();
			assertThat(exists("moderation_cases", kept)).isTrue();
		}
		finally {
			this.jdbc.update("delete from moderation_cases where id in (?, ?)", open, kept);
		}
	}

}
