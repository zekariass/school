package com.nemaz.school.tutors;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The canary of the listing subscription: what a tutor writes (headline, bio, subjects) never reaches an invoice, a payment, an
 * audit row, an event or a notification; and a notification about the listing says nothing about money. Invoices and payments hold ids,
 * amounts, dates and codes only (no name, no phone, no provider body).
 */
@IntegrationTest
class TutorListingNoTextLeakTest extends TutorListingTestSupport {

	private static final String MARKER = "CANARY-LISTING";

	@Test
	void invoicesPaymentsAuditEventsAndNoticesCarryNoTextOfAPerson() throws Exception {
		price(123_456);
		Persona tutor = adult("leak-tutor");
		call(HttpMethod.POST, TUTORS + "/me", tutor, map("countryCode", COUNTRY, "adultConfirmed", true, "headline", MARKER + "-headline", "bio", MARKER + "-bio"), 201);
		acceptTerms(tutor);
		call(HttpMethod.PUT, TUTORS + "/me/subjects", tutor, map("subjects", List.of(MARKER + "-subject")), 200);
		UUID doc = readyDocument(tutor);
		attach(tutor, "NATIONAL_ID", doc, 200);
		UUID request = id(call(HttpMethod.POST, TUTORS + "/me/verification/submit", tutor, null, 200), "requestId");
		Persona reviewer = reviewer("leak-reviewer");
		call(HttpMethod.PUT, REVIEW + "/verification-requests/" + request + "/documents/NATIONAL_ID", reviewer, map("decision", "ACCEPTED"), 200);
		call(HttpMethod.POST, REVIEW + "/verification-requests/" + request + "/decision", reviewer, map("decision", "VERIFY"), 200);
		call(HttpMethod.POST, TUTORS + "/me/listing/submit", tutor, null, 200);
		approveListing(tutor);

		// every kind of action once: a payment, a renewal, a reversal, the grace, the end
		UUID first = id(invoice(tutor, 201), "id");
		payInvoice(tutor, first);
		UUID second = id(invoice(tutor, 201), "id");
		payInvoice(tutor, second);
		call(HttpMethod.POST, BILLING + "/invoices/" + second + "/void", admin(), map("reasonCode", "MISTAKE"), 200);
		this.clock.advance(Duration.ofDays(32));
		this.job.run();
		this.clock.advance(Duration.ofDays(8));
		this.job.run();

		List<String> places = new ArrayList<>();
		places.addAll(this.jdbc.queryForList("select row_to_json(i)::text from platform_invoices i where tutor_id = ?", String.class, tutor.userId()));
		places.addAll(this.jdbc.queryForList("select row_to_json(p)::text from payments p where payer_id = ?", String.class, tutor.userId()));
		places.addAll(this.jdbc.queryForList("select row_to_json(t)::text from payment_transactions t where payment_id in (select id from payments where payer_id = ?)",
				String.class, tutor.userId()));
		places.addAll(this.jdbc.queryForList("select row_to_json(s)::text from subscriptions s where tutor_id = ?", String.class, tutor.userId()));
		places.addAll(this.jdbc.queryForList("select row_to_json(x)::text from platform_invoice_payments x", String.class));
		places.addAll(this.jdbc.queryForList("select coalesce(metadata::text, '') || coalesce(changes::text, '') from audit_logs where action like 'billing.%' or action like 'tutor.listing.%'",
				String.class));
		places.addAll(this.jdbc.queryForList("select serialized_event from event_publication", String.class));
		places.addAll(this.jdbc.queryForList("select title || ' ' || coalesce(body, '') || ' ' || coalesce(data::text, '') from notifications where user_id = ?",
				String.class, tutor.userId()));
		JsonNode view = subscription(tutor);
		places.add(view.toString());
		places.add(call(HttpMethod.GET, SUBSCRIPTION + "/invoices", tutor, null, 200).toString());
		places.add(call(HttpMethod.GET, BILLING + "/invoices", admin(), null, 200).toString());
		assertThat(places).hasSizeGreaterThan(20).allSatisfy((text) -> assertThat(text).doesNotContain(MARKER));
		// the audit trail exists (so the search above looked at something)
		assertThat(count("select count(*) from audit_logs where action in ('billing.invoice.issue', 'billing.invoice.paid', 'billing.invoice.reverse', 'tutor.listing.paid', 'tutor.listing.lapse')"))
			.isGreaterThanOrEqualTo(6);
		// and no notice about the listing names an amount, a price or a plan
		List<String> notes = this.jdbc.queryForList(
				"select title || ' ' || coalesce(body, '') || ' ' || coalesce(data::text, '') from notifications where user_id = ? and type_code like 'TUTOR_LISTING_%'", String.class,
				tutor.userId());
		assertThat(notes).isNotEmpty().allSatisfy((text) -> assertThat(text).doesNotContain("123456").doesNotContain("1234").doesNotContain(PLAN).doesNotContain(CURRENCY));
		// the invoice and the payment name no person: no name, phone or e-mail column exists on them
		assertThat(this.jdbc.queryForList("""
				select column_name from information_schema.columns where table_name in ('platform_invoices', 'platform_invoice_payments', 'plan_prices')
				   and (column_name like '%name%' and column_name not in ('invoice_no') or column_name like '%phone%' or column_name like '%email%' or column_name like '%note%'
				        or column_name like '%payload%')""", String.class)).isEmpty();
	}

}
