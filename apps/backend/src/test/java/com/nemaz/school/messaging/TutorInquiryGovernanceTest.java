package com.nemaz.school.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;
import com.nemaz.school.governance.RetentionPurge;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;

/**
 * Data governance of the tutor inquiries (M21a rules, Messaging_Rules R14.8): the export holds the person's own inquiries and only the
 * messages they wrote; an erasure removes every inquiry of the person with its conversation, except one a moderation case holds as
 * evidence; the retention purge removes closed inquiries after the period and nothing while retention is off.
 */
@IntegrationTest
class TutorInquiryGovernanceTest extends TutorInquiryTestSupport {

	@Autowired
	List<PersonalDataHook> hooks;

	@Autowired
	List<RetentionPurge> purges;

	private PersonalDataHook hook() {
		return this.hooks.stream().filter((h) -> h.module().equals("messaging")).findFirst().orElseThrow();
	}

	private RetentionPurge purge() {
		return this.purges.stream().filter((p) -> p.categories().containsKey("TUTOR_INQUIRIES_CLOSED")).findFirst().orElseThrow();
	}

	@Test
	void theExportHoldsTheOwnInquiriesAndOnlyTheOwnMessages() throws Exception {
		Persona tutor = listedTutor("gov-export-tutor");
		Persona family = adult("gov-export-family");
		UUID inquiry = inquire(family, tutor, "MY-OWN question");
		sendTo(tutor, inquiry, "THE-TUTORS answer", 201);
		String export = hook().export(new DataSubject(family.userId())).data().toString();
		assertThat(export).contains(inquiry.toString()).contains("MY-OWN question").doesNotContain("THE-TUTORS answer");
		String tutors = hook().export(new DataSubject(tutor.userId())).data().toString();
		assertThat(tutors).contains("THE-TUTORS answer").doesNotContain("MY-OWN question").doesNotContain("gov-export-family");
	}

	@Test
	void anErasureRemovesTheInquiriesButKeepsModerationEvidence() throws Exception {
		Persona tutor = listedTutor("gov-erase-tutor");
		Persona family = adult("gov-erase-family");
		UUID kept = inquire(family, tutor, "Reported question");
		UUID reported = this.jdbc.queryForObject("select id from messages where conversation_id = ?", UUID.class, conversationOf(kept));
		call(org.springframework.http.HttpMethod.POST, "/api/v1/moderation/reports", tutor,
				body("targetType", "MESSAGE", "targetId", reported, "reasonCode", "SPAM"), 201);
		call(org.springframework.http.HttpMethod.POST, API + "/" + kept + "/close", family, null, 200);
		Persona other = listedTutor("gov-erase-other");
		UUID gone = inquire(family, other, "Plain question");
		UUID goneConversation = conversationOf(gone);
		ErasureResult result = hook().erase(new ErasureContext(UUID.randomUUID(), family.userId(), family.userId(), Set.of()));
		assertThat(result.retained()).containsExactly(RetainedReason.MODERATION_EVIDENCE);
		assertThat(this.jdbc.queryForObject("select count(*) from tutor_inquiries where id = ?", Integer.class, gone)).isZero();
		assertThat(this.jdbc.queryForObject("select count(*) from conversations where id = ?", Integer.class, goneConversation)).isZero();
		assertThat(this.jdbc.queryForObject("select count(*) from messages where conversation_id = ?", Integer.class, goneConversation)).isZero();
		assertThat(this.jdbc.queryForObject("select count(*) from tutor_inquiries where id = ?", Integer.class, kept)).isEqualTo(1);
		// idempotent
		hook().erase(new ErasureContext(UUID.randomUUID(), family.userId(), family.userId(), Set.of()));
	}

	@Test
	void theRetentionPurgeRemovesClosedInquiriesAfterThePeriodOnlyWhileRetentionIsOn() throws Exception {
		Persona tutor = listedTutor("gov-purge-tutor");
		Persona family = adult("gov-purge-family");
		UUID inquiry = inquire(family, tutor, "Old question");
		call(org.springframework.http.HttpMethod.POST, API + "/" + inquiry + "/close", family, null, 200);
		this.jdbc.update("update tutor_inquiries set closed_at = now() - interval '400 days' where id = ?", inquiry);
		purge().purgeExpired();
		assertThat(this.jdbc.queryForObject("select count(*) from tutor_inquiries where id = ?", Integer.class, inquiry)).isEqualTo(1);
		this.settings.set("governance.retention.enabled", SettingScope.platform(), this.json.valueToTree(true), this.personas.platformAdmin().userId());
		try {
			assertThat(purge().purgeExpired()).isGreaterThanOrEqualTo(1);
			assertThat(this.jdbc.queryForObject("select count(*) from tutor_inquiries where id = ?", Integer.class, inquiry)).isZero();
		}
		finally {
			clear("governance.retention.enabled");
		}
	}

	@Test
	void nothingOfATutorUnderACaseIsErasedOrPurged() throws Exception {
		Persona tutor = listedTutor("gov-case-tutor");
		Persona family = adult("gov-case-family");
		UUID inquiry = inquire(family, tutor, "A question");
		this.jdbc.update("insert into tutor_inquiry_flags (tutor_id, kind, window_start) values (?, 'CONTACT_DETAILS', current_date)", tutor.userId());
		// an open case about the tutor's profile (nothing decided yet): its evidence stays
		call(org.springframework.http.HttpMethod.POST, "/api/v1/moderation/reports", family,
				body("targetType", "TUTOR_PROFILE", "targetId", tutor.userId(), "reasonCode", "SAFETY_CONCERN"), 201);
		ErasureResult familyErased = hook().erase(new ErasureContext(UUID.randomUUID(), family.userId(), family.userId(), Set.of()));
		assertThat(familyErased.retained()).contains(RetainedReason.MODERATION_EVIDENCE);
		ErasureResult tutorErased = hook().erase(new ErasureContext(UUID.randomUUID(), tutor.userId(), tutor.userId(), Set.of()));
		assertThat(tutorErased.retained()).contains(RetainedReason.MODERATION_EVIDENCE);
		assertThat(this.jdbc.queryForObject("select count(*) from tutor_inquiries where id = ?", Integer.class, inquiry)).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select count(*) from tutor_inquiry_flags where tutor_id = ?", Integer.class, tutor.userId())).isEqualTo(1);
		PersonalDataHook tutors = this.hooks.stream().filter((h) -> h.module().equals("tutors")).findFirst().orElseThrow();
		assertThat(tutors.erase(new ErasureContext(UUID.randomUUID(), tutor.userId(), tutor.userId(), Set.of())).retained())
			.contains(RetainedReason.MODERATION_EVIDENCE);
		assertThat(this.jdbc.queryForObject("select count(*) from tutor_profiles where user_id = ?", Integer.class, tutor.userId())).isEqualTo(1);
		// nor does the retention purge remove a closed inquiry of that tutor
		call(org.springframework.http.HttpMethod.POST, API + "/" + inquiry + "/close", family, null, 200);
		this.jdbc.update("update tutor_inquiries set closed_at = now() - interval '400 days' where id = ?", inquiry);
		this.settings.set("governance.retention.enabled", SettingScope.platform(), this.json.valueToTree(true), this.personas.platformAdmin().userId());
		try {
			purge().purgeExpired();
			assertThat(this.jdbc.queryForObject("select count(*) from tutor_inquiries where id = ?", Integer.class, inquiry)).isEqualTo(1);
		}
		finally {
			clear("governance.retention.enabled");
		}
	}

	@Test
	void aReportResolvedWithoutActionHoldsNothing() throws Exception {
		Persona tutor = listedTutor("gov-noaction-tutor");
		Persona family = adult("gov-noaction-family");
		UUID inquiry = inquire(family, tutor, "A question");
		call(org.springframework.http.HttpMethod.POST, "/api/v1/moderation/reports", family,
				body("targetType", "TUTOR_PROFILE", "targetId", tutor.userId(), "reasonCode", "OTHER"), 201);
		UUID caseId = this.jdbc.queryForObject("select id from moderation_cases where target_id = ?", UUID.class, tutor.userId());
		call(org.springframework.http.HttpMethod.POST, "/api/v1/moderation/cases/" + caseId + "/decision", this.personas.platformModerator("gov-noaction-mod"),
				body("decision", "NO_ACTION", "reason", "Nothing wrong was found in the profile"), 200);
		await().atMost(java.time.Duration.ofSeconds(30)).untilAsserted(() -> assertThat(this.jdbc.queryForObject(
				"select moderation_case_id is null from tutor_profiles where user_id = ?", Boolean.class, tutor.userId())).isTrue());
		assertThat(hook().erase(new ErasureContext(UUID.randomUUID(), family.userId(), family.userId(), Set.of())).retained()).isEmpty();
		assertThat(this.jdbc.queryForObject("select count(*) from tutor_inquiries where id = ?", Integer.class, inquiry)).isZero();
		PersonalDataHook tutors = this.hooks.stream().filter((h) -> h.module().equals("tutors")).findFirst().orElseThrow();
		assertThat(tutors.erase(new ErasureContext(UUID.randomUUID(), tutor.userId(), tutor.userId(), Set.of())).retained()).isEmpty();
		assertThat(this.jdbc.queryForObject("select count(*) from tutor_profiles where user_id = ?", Integer.class, tutor.userId())).isZero();
	}

	@Test
	void aFamilyErasureKeepsOnlyTheConversationsBoundToACase() throws Exception {
		Persona reported = listedTutor("gov-bound-reported");
		Persona other = listedTutor("gov-bound-other");
		Persona family = adult("gov-bound-family");
		UUID bound = inquire(family, reported, "Question one");
		sendTo(reported, bound, "A reply the family reports", 201);
		UUID free = inquire(family, other, "Question two");
		UUID message = this.jdbc.queryForObject("select id from messages where conversation_id = ? order by seq desc limit 1", UUID.class, conversationOf(bound));
		call(org.springframework.http.HttpMethod.POST, "/api/v1/moderation/reports", family,
				body("targetType", "MESSAGE", "targetId", message, "reasonCode", "INAPPROPRIATE"), 201);
		UUID caseId = this.jdbc.queryForObject("select id from moderation_cases where target_id = ?", UUID.class, message);
		call(org.springframework.http.HttpMethod.POST, "/api/v1/moderation/cases/" + caseId + "/decision", this.personas.platformModerator("gov-bound-mod"),
				body("decision", "HIDE", "reason", "The reply was not appropriate"), 200);
		ErasureResult result = hook().erase(new ErasureContext(UUID.randomUUID(), family.userId(), family.userId(), Set.of()));
		assertThat(result.retained()).containsExactly(RetainedReason.MODERATION_EVIDENCE);
		assertThat(this.jdbc.queryForObject("select count(*) from tutor_inquiries where id = ?", Integer.class, bound)).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select count(*) from tutor_inquiries where id = ?", Integer.class, free)).isZero();
	}

}
