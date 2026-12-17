package com.nemaz.school.tutors;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tutors.application.TutorRetention;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * M21a rules for the listing subscription: the export holds the tutor's own runs and invoices (and nobody else's, and no provider
 * data); erasure ends the live run, voids an open invoice and keeps paid invoices and finished runs as accounting records with no link to
 * the person; the retention purge never touches them.
 */
@IntegrationTest
class TutorListingGovernanceTest extends TutorListingTestSupport {

	@Autowired
	List<PersonalDataHook> hooks;

	@Autowired
	TutorRetention retention;

	@AfterEach
	void retentionOff() {
		try {
			this.settings.clear("governance.retention.enabled", SettingScope.platform(), this.personas.platformAdmin().userId());
		}
		catch (RuntimeException ex) {
			// not set
		}
		this.caches.getCache("school-configuration").clear();
	}

	private PersonalDataHook hook() {
		return this.hooks.stream().filter((h) -> h.module().equals("tutors")).findFirst().orElseThrow();
	}

	private ErasureContext context(Persona p) {
		return new ErasureContext(Ids.newId(), p.userId(), p.userId(), Set.of());
	}

	@Test
	void theExportHoldsOnlyTheTutorsOwnRunsAndInvoices() throws Exception {
		price(100_000);
		Persona tutor = approved("gov-export");
		Persona other = approved("gov-other");
		pay(tutor);
		UUID open = id(invoice(tutor, 201), "id");
		pay(other);
		String ownNumber = this.jdbc.queryForObject("select invoice_no from platform_invoices where id = ?", String.class, open);
		String otherNumber = this.jdbc.queryForObject("select invoice_no from platform_invoices where tutor_id = ?", String.class, other.userId());
		ExportSection section = hook().export(new DataSubject(tutor.userId()));
		@SuppressWarnings("unchecked")
		List<java.util.Map<String, Object>> invoices = (List<java.util.Map<String, Object>>) section.data().get("listingInvoices");
		@SuppressWarnings("unchecked")
		List<java.util.Map<String, Object>> runs = (List<java.util.Map<String, Object>>) section.data().get("listingSubscriptions");
		assertThat(invoices).hasSize(2);
		assertThat(runs).hasSize(1);
		assertThat(invoices).extracting((i) -> i.get("status")).containsExactlyInAnyOrder("PAID", "ISSUED");
		String text = section.data().toString();
		assertThat(text).contains(ownNumber).doesNotContain(otherNumber).doesNotContain(other.userId().toString());
		// ids and amounts of the person's own: no provider reference, no checkout address, no payload
		assertThat(text).doesNotContain("checkout").doesNotContain("providerReference").doesNotContain("SIMULATED").doesNotContain("merchant");
	}

	@Test
	void erasureEndsTheRunVoidsAnOpenInvoiceAndKeepsThePaidOnesWithoutTheLinkToThePerson() throws Exception {
		price(100_000);
		Persona tutor = approved("gov-erase");
		UUID paid = id(invoice(tutor, 201), "id");
		payInvoice(tutor, paid);
		UUID open = id(invoice(tutor, 201), "id");
		assertThat(count("select count(*) from subscriptions where tutor_id = ? and status = 'ACTIVE'", tutor.userId())).isEqualTo(1);

		ErasureResult result = hook().erase(context(tutor));
		assertThat(result.outcome()).isEqualTo(ErasureResult.Outcome.ERASED);
		assertThat(count("select count(*) from tutor_profiles where user_id = ?", tutor.userId())).isZero();
		// the accounting stays, anonymised: the paid invoice with its amount and number, the finished run, the open invoice void
		assertThat(this.jdbc.queryForObject("select tutor_id from platform_invoices where id = ?", UUID.class, paid)).isNull();
		assertThat(this.jdbc.queryForObject("select amount_minor from platform_invoices where id = ?", Long.class, paid)).isEqualTo(100_000);
		assertThat(invoiceStatus(paid)).isEqualTo("PAID");
		assertThat(invoiceStatus(open)).isEqualTo("VOID");
		assertThat(this.jdbc.queryForObject("select void_reason_code from platform_invoices where id = ?", String.class, open)).isEqualTo("ERASED");
		assertThat(count("select count(*) from subscriptions where subscriber_type = 'TUTOR' and tutor_id = ?", tutor.userId())).isZero();
		assertThat(this.jdbc.queryForObject("select status from subscriptions where id = (select subscription_id from platform_invoices where id = ?)", String.class,
				paid)).isEqualTo("CANCELLED");
		assertThat(this.events.of(TutorListingChanged.class).stream().anyMatch((e) -> e.tutorId().equals(tutor.userId())
				&& e.reason() == TutorListingChanged.Reason.ERASED && !e.contactable())).isTrue();
		// nothing of it can be paid or read any more, and a second erasure finds nothing
		assertThat(code(startPayment(tutor, open, 404))).isEqualTo("payment.payable_not_found");
		assertThat(hook().erase(context(tutor)).outcome()).isEqualTo(ErasureResult.Outcome.NOTHING_HELD);
		// the platform still lists the invoice without a subscriber
		JsonNode listed = call(HttpMethod.GET, BILLING + "/invoices/" + paid, admin(), null, 200);
		assertThat(listed.has("subscriberId")).isFalse();
	}

	@Test
	void theRetentionPurgeNeverTouchesPlatformInvoicesOrRuns() throws Exception {
		price(100_000);
		Persona tutor = approved("gov-retention");
		pay(tutor);
		this.settings.set("governance.retention.enabled", SettingScope.platform(), this.json.valueToTree(true), this.personas.platformAdmin().userId());
		this.caches.getCache("school-configuration").clear();
		// the accounting tables refuse edits: age the rows the way a purge would meet them, through the test hatch
		this.tx.executeWithoutResult((status) -> {
			this.jdbc.execute("set local session_replication_role = replica");
			this.jdbc.update("update platform_invoices set issued_at = now() - interval '5000 days' where tutor_id = ?", tutor.userId());
		});
		this.retention.purgeExpired();
		assertThat(count("select count(*) from platform_invoices where tutor_id = ?", tutor.userId())).isEqualTo(1);
		assertThat(count("select count(*) from subscriptions where tutor_id = ?", tutor.userId())).isEqualTo(1);
		assertThat(count("select count(*) from platform_invoice_payments")).isEqualTo(1);
	}

}
