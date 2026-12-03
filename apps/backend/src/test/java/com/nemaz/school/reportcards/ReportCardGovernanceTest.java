package com.nemaz.school.reportcards;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;
import com.nemaz.school.reportcards.application.ReportCardsRetention;
import com.nemaz.school.tenancy.SettingScope;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/** Export, erasure and retention of issued documents (M21a hooks). */
@IntegrationTest
class ReportCardGovernanceTest extends ReportCardTestSupport {

	@Autowired
	List<PersonalDataHook> hooks;

	@Autowired
	ReportCardsRetention retention;

	private PersonalDataHook hook() {
		return this.hooks.stream().filter((h) -> h.module().equals("reportcards")).findFirst().orElseThrow();
	}

	private ErasureResult erase(UUID user, Set<UUID> held) {
		return this.tx.execute((status) -> hook().erase(new ErasureContext(UUID.randomUUID(), user, this.personas.platformAdmin().userId(), held)));
	}

	private int documentsOf(UUID student) {
		return this.jdbc.queryForObject("select count(*) from school_documents where student_id = ?", Integer.class, student);
	}

	@Test
	void theExportIsThePersonsOwnAndTheErasureRemovesDocumentsAndFiles() throws Exception {
		Rc rc = schoolWithTerm1("rc-gov");
		G g = rc.g();
		JsonNode result = issueCards(g, g.admin(), false);
		UUID card = cardOf(result, g.a1());
		UUID mediaId = UUID.fromString(document(g, card).get("mediaId").asString());
		issueCards(g, g.admin(), true);
		call(HttpMethod.POST, schoolUrl(g) + "/transcript-requests", g.gA1(), map("studentId", g.a1(), "purpose", "OTHER"), 201);

		String export = this.json.writeValueAsString(hook().export(new DataSubject(g.a1())));
		assertThat(export).contains(card.toString(), "SUPERSEDED", "ISSUED", mediaId.toString())
			.doesNotContain(g.a2().toString(), g.admin().userId().toString(), cardOf(result, g.a2()).toString());
		assertThat(this.json.writeValueAsString(hook().export(new DataSubject(g.gA1().userId())))).contains("OPEN").doesNotContain(g.a1().toString());

		ErasureResult kept = erase(g.a1(), Set.of(g.schoolId()));
		assertThat(kept.retained()).contains(RetainedReason.LEGAL_HOLD);
		assertThat(documentsOf(g.a1())).isEqualTo(2);
		this.jdbc.update("update media set legal_hold = true where id = ?", mediaId);
		assertThat(erase(g.a1(), Set.of()).retained()).contains(RetainedReason.LEGAL_HOLD);
		assertThat(documentsOf(g.a1())).isEqualTo(2);
		this.jdbc.update("update media set legal_hold = false where id = ?", mediaId);

		erase(g.a1(), Set.of());
		assertThat(documentsOf(g.a1())).isZero();
		assertThat(this.jdbc.queryForObject("select count(*) from transcript_requests where student_id = ?", Integer.class, g.a1())).isZero();
		assertThat(this.jdbc.queryForObject("select status from media where id = ?", String.class, mediaId)).isEqualTo("DELETED");
		// the classmate's card is untouched, and a second run finds nothing
		assertThat(documentsOf(g.a2())).isEqualTo(2);
		assertThat(erase(g.a1(), Set.of()).retained()).isEmpty();
		// the hatch was the transaction's own: afterwards the database refuses again
		org.assertj.core.api.Assertions.assertThatThrownBy(() -> this.jdbc.update("delete from school_documents where student_id = ?", g.a2()))
			.isInstanceOf(org.springframework.dao.DataAccessException.class);
	}

	@Test
	void retentionRemovesTheDocumentsOfFormerStudentsOnlyWhenSwitchedOn() throws Exception {
		Rc rc = schoolWithTerm1("rc-retention");
		G g = rc.g();
		issueCards(g, g.admin(), false);
		this.jdbc.update("update school_students set status = 'TRANSFERRED', left_on = date '1990-01-01' where school_id = ? and student_id = ?",
				g.schoolId(), g.a1());
		this.retention.purgeExpired();
		assertThat(documentsOf(g.a1())).isEqualTo(1);
		this.settings.set("governance.retention.enabled", SettingScope.platform(), this.json.valueToTree(true),
				this.personas.platformAdmin().userId());
		try {
			this.retention.purgeExpired();
			assertThat(documentsOf(g.a1())).isZero();
			assertThat(documentsOf(g.a2())).isEqualTo(1);
		}
		finally {
			this.settings.clear("governance.retention.enabled", SettingScope.platform(), this.personas.platformAdmin().userId());
		}
	}

}
