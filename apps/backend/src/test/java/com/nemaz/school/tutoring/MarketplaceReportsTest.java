package com.nemaz.school.tutoring;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.analytics.MarketplaceFigures;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;

import tools.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

/**
 * M49 reports (docs/Tutor_Marketplace.md section 10): money summed live from the ledgers against a fixture with known numbers (commission
 * net of a refunded lesson's reversal, the provider's cost converted with the configured exchange rate, the processing estimate, the
 * contribution), the filters, the daily counts through the analytics module, the CSV and the audit. The fixture lives in March 2021 so no
 * other test's rows fall in its range.
 */
@IntegrationTest
class MarketplaceReportsTest extends BookingTestSupport {

	static final String REPORTS = "/api/v1/platform/tutoring/reports";

	static final String RANGE = "?from=2021-03-01&to=2021-03-31&countryCode=ET";

	@Autowired
	MarketplaceFigures figures;

	@AfterEach
	void wipeReportFixture() {
		for (String key : List.of("classroom.cost.fx.ETB", "tutoring.processing_cost_bps")) {
			try {
				this.settings.clear(key, SettingScope.platform(), this.personas.platformAdmin().userId());
			}
			catch (com.nemaz.school.common.error.ApiException ex) {
				// nothing to clear
			}
		}
		this.tx.executeWithoutResult((status) -> {
			this.jdbc.execute("set local session_replication_role = replica");
			this.jdbc.update("delete from tutor_wallet_entries");
			this.jdbc.update("delete from tutor_payout_requests");
			this.jdbc.update("delete from tutor_payout_accounts");
			this.jdbc.update("delete from tutor_payout_methods where code like 'M49_%'");
			this.jdbc.update("delete from analytics_marketplace_daily where day between date '2021-03-01' and date '2021-03-31'");
		});
	}

	private static Timestamp at(String instant) {
		return Timestamp.from(Instant.parse(instant));
	}

	/** A paid, completed lesson of the tutor with its verified payment, both in the fixture month; the booking id. */
	private UUID lesson(Tutor tutor, Persona family, long price, String day) {
		UUID booking = Ids.newId();
		UUID payment = Ids.newId();
		Timestamp start = at(day + "T09:00:00Z");
		this.jdbc.update("""
				insert into tutoring_bookings (id, booked_by, tutor_id, media_format, starts_at, ends_at, time_zone, buffer_minutes, duration_minutes, price_minor,
				                               currency_code, country_code, status, hold_expires_at, created_at)
				values (?, ?, ?, 'VIDEO', ?, ?, 'UTC', 0, 60, ?, 'ETB', 'ET', 'HELD', ?, ?)""", booking, family.userId(), tutor.id(), start,
				at(day + "T10:00:00Z"), price, at(day + "T08:00:00Z"), at(day + "T07:00:00Z"));
		this.jdbc.update("""
				insert into payments (id, payable_type, payable_id, country_code, payer_id, provider_code, amount_minor, currency_code, status,
				                      verification_status, merchant_reference, idempotency_key, initiated_at, expires_at, completed_at)
				values (?, 'TUTORING_BOOKING', ?, 'ET', ?, 'SIMULATED', ?, 'ETB', 'SUCCEEDED', 'VERIFIED', ?, ?, ?, ?, ?)""", payment, booking, family.userId(),
				price, "m49ref" + payment.toString().replace("-", ""), "m49-" + payment, at(day + "T07:00:00Z"), at(day + "T08:00:00Z"), at(day + "T07:05:00Z"));
		this.jdbc.update("""
				update tutoring_bookings set status = 'CONFIRMED', payment_id = ?, commission_bps = 1500, confirmed_at = ? where id = ?""", payment,
				at(day + "T07:05:00Z"), booking);
		this.jdbc.update("update tutoring_bookings set status = 'COMPLETED', completed_at = ?, settlement = 'TUTOR_PRESENT' where id = ?", at(day + "T10:15:00Z"),
				booking);
		return booking;
	}

	private void entry(Tutor tutor, UUID booking, String type, long amount, Boolean fromReleased, String when) {
		this.jdbc.update("""
				insert into tutor_wallet_entries (tutor_id, booking_id, entry_type, amount_minor, currency_code, from_released, created_at)
				values (?, ?, ?, ?, 'ETB', ?, ?)""", tutor.id(), booking, type, amount, fromReleased, at(when));
	}

	/** The fixture of the month: two lessons (one refunded), a payout and the classroom's cost of the first lesson. */
	private Tutor fixture() {
		Tutor tutor = tutor("report-tutor");
		Persona family = adult("report-family");
		UUID a = lesson(tutor, family, 20_000, "2021-03-10");
		entry(tutor, a, "EARNING_PENDING", 17_000, null, "2021-03-10T10:20:00Z");
		entry(tutor, a, "COMMISSION", 3_000, null, "2021-03-10T10:20:00Z");
		entry(tutor, a, "EARNING_RELEASED", 17_000, null, "2021-03-13T10:20:00Z");
		UUID b = lesson(tutor, family, 10_000, "2021-03-11");
		entry(tutor, b, "EARNING_PENDING", 8_500, null, "2021-03-11T10:20:00Z");
		entry(tutor, b, "COMMISSION", 1_500, null, "2021-03-11T10:20:00Z");
		// disputed and refunded before release: the earning and the commission are taken back
		entry(tutor, b, "REVERSAL", 8_500, false, "2021-03-12T12:00:00Z");
		entry(tutor, b, "COMMISSION_REVERSAL", 1_500, null, "2021-03-12T12:00:00Z");
		UUID paymentB = this.jdbc.queryForObject("select payment_id from tutoring_bookings where id = ?", UUID.class, b);
		UUID finance = admin("report-finance").userId();
		this.jdbc.update("""
				insert into tutoring_refunds (booking_id, payment_id, amount_minor, currency_code, reason_code, status, requested_at, approved_by, approved_at,
				                              recorded_by, recorded_at, return_reference)
				values (?, ?, 10000, 'ETB', 'DISPUTE_UPHELD', 'RECORDED', ?, ?, ?, ?, ?, 'RET-1')""", b, paymentB, at("2021-03-12T12:00:00Z"), finance,
				at("2021-03-12T13:00:00Z"), finance, at("2021-03-14T09:00:00Z"));
		// a payout of 5,000 paid in the month
		this.jdbc.update("insert into tutor_payout_methods (code, country_code, kind, name) values ('M49_REPORT_BANK', 'ET', 'BANK', 'Report bank') on conflict do nothing");
		UUID account = Ids.newId();
		this.jdbc.update("""
				insert into tutor_payout_accounts (id, tutor_id, method_code, country_code, holder_name, account_envelope, account_last4, status, verified_by, verified_at)
				values (?, ?, 'M49_REPORT_BANK', 'ET', 'Report Tutor', 'v1.test.nonce.sealed-number-placeholder', '0000', 'VERIFIED', ?, now())""", account,
				tutor.id(), finance);
		UUID payout = Ids.newId();
		Persona other = admin("report-second");
		this.jdbc.update("""
				insert into tutor_payout_requests (id, tutor_id, account_id, country_code, amount_minor, currency_code, second_approval_required, status, requested_at,
				                                   approved_by, approved_at, paid_by, paid_at, transfer_reference)
				values (?, ?, ?, 'ET', 5000, 'ETB', false, 'REQUESTED', ?, ?, ?, null, null, null)""", payout, tutor.id(), account, at("2021-03-15T09:00:00Z"),
				finance, at("2021-03-15T10:00:00Z"));
		this.jdbc.update("update tutor_payout_requests set status = 'APPROVED' where id = ?", payout);
		this.jdbc.update("update tutor_payout_requests set status = 'PAID', paid_by = ?, paid_at = ?, transfer_reference = 'TRX-R' where id = ?", other.userId(),
				at("2021-03-20T09:00:00Z"), payout);
		this.jdbc.update("""
				insert into tutor_wallet_entries (tutor_id, payout_request_id, entry_type, amount_minor, currency_code, created_at)
				values (?, ?, 'PAYOUT', 5000, 'ETB', ?)""", tutor.id(), payout, at("2021-03-20T09:00:00Z"));
		// the classroom of lesson A: two seats, 0.18 USD estimated in all, reconciled
		UUID room = Ids.newId();
		this.jdbc.update("""
				insert into classroom_rooms (id, owner_type, owner_id, provider, media_format, status, created_at)
				values (?, 'TUTORING_BOOKING', ?, 'SIMULATED', 'VIDEO', 'OPEN', ?)""", room, a, at("2021-03-10T08:55:00Z"));
		for (long cost : new long[] { 100_000, 80_000 }) {
			UUID seat = Ids.newId();
			this.jdbc.update("insert into classroom_seats (id, room_id, role, seat_ref) values (?, ?, 'LEARNER', ?)", seat, room,
					"seat" + seat.toString().replace("-", ""));
			this.jdbc.update("""
					insert into classroom_usage (seat_id, room_id, audio_seconds, video_seconds, estimated_cost_micro_usd, reconciled, computed_at, reconciled_at)
					values (?, ?, 0, 3000, ?, true, now(), now())""", seat, room, cost);
		}
		return tutor;
	}

	private static JsonNode money(JsonNode report, String currency) {
		for (JsonNode m : report.get("money")) {
			if (currency.equals(m.get("currencyCode").asString())) {
				return m;
			}
		}
		return null;
	}

	@Test
	void moneyIsSummedFromTheLedgersWithCommissionNetOfReversalsAndTheContribution() throws Exception {
		fixture();
		set("classroom.cost.fx.ETB", 60);
		set("tutoring.processing_cost_bps", 250);
		Persona finance = admin("report-reader");
		JsonNode report = call(HttpMethod.GET, REPORTS + RANGE, finance, null, 200);
		JsonNode etb = money(report, "ETB");
		assertThat(etb).isNotNull();
		assertThat(etb.get("familyPaymentsCount").asLong()).isEqualTo(2);
		assertThat(etb.get("familyPaymentsMinor").asLong()).isEqualTo(30_000);
		// 3,000 + 1,500 − 1,500: no commission on the refunded lesson
		assertThat(etb.get("commissionMinor").asLong()).isEqualTo(3_000);
		assertThat(etb.get("earningsAccruedMinor").asLong()).isEqualTo(17_000);
		assertThat(etb.get("tutorPendingMinor").asLong()).isZero();
		assertThat(etb.get("tutorAvailableMinor").asLong()).isEqualTo(12_000);
		assertThat(etb.get("payoutsPaidCount").asLong()).isEqualTo(1);
		assertThat(etb.get("payoutsPaidMinor").asLong()).isEqualTo(5_000);
		assertThat(etb.get("refundsCount").asLong()).isEqualTo(1);
		assertThat(etb.get("refundsMinor").asLong()).isEqualTo(10_000);
		assertThat(etb.get("refundsRecordedMinor").asLong()).isEqualTo(10_000);
		// 180,000 micro USD × 60 = 10.80 ETB = 1,080 minor; processing 2.5 % of 30,000 = 750
		assertThat(etb.get("providerCostEstimatedMinor").asLong()).isEqualTo(1_080);
		assertThat(etb.get("providerCostReconciledMinor").asLong()).isEqualTo(1_080);
		assertThat(etb.get("processingCostMinor").asLong()).isEqualTo(750);
		assertThat(etb.get("contributionMinor").asLong()).isEqualTo(3_000 - 1_080 - 750);
		assertThat(report.get("classroom").get("estimatedCostMicro").asLong()).isEqualTo(180_000);
		assertThat(count("select count(*) from audit_logs where action = 'tutoring.report.read' and actor_user_id = ?", finance.userId())).isEqualTo(1);
		// group classes only: nothing of these lessons; home tutorials carry no money at all
		JsonNode group = money(call(HttpMethod.GET, REPORTS + RANGE + "&teachingType=GROUP", finance, null, 200), "ETB");
		assertThat(group.get("commissionMinor").asLong()).isZero();
		assertThat(group.get("familyPaymentsMinor").asLong()).isZero();
		assertThat(call(HttpMethod.GET, REPORTS + RANGE + "&deliveryMode=HOME", finance, null, 200).get("money")).isEmpty();
		// another month holds none of it
		JsonNode april = money(call(HttpMethod.GET, REPORTS + "?from=2021-04-01&to=2021-04-30&countryCode=ET", finance, null, 200), "ETB");
		assertThat(april.get("commissionMinor").asLong()).isZero();
		assertThat(april.get("tutorAvailableMinor").asLong()).isEqualTo(12_000);
	}

	@Test
	void withoutAnExchangeRateTheCostAndTheContributionAreUnknown() throws Exception {
		fixture();
		JsonNode etb = money(call(HttpMethod.GET, REPORTS + RANGE, admin("report-nofx"), null, 200), "ETB");
		// no classroom.cost.fx.ETB: never a constant rate, the figures are absent rather than wrong
		assertThat(absent(etb, "providerCostEstimatedMinor")).isTrue();
		assertThat(absent(etb, "contributionMinor")).isTrue();
		assertThat(etb.get("commissionMinor").asLong()).isEqualTo(3_000);
	}

	@Test
	void countsComeFromTheDailyAggregatesAndTheCsvIsAuditedAndRangesAreCapped() throws Exception {
		fixture();
		this.figures.recompute("ET", LocalDate.parse("2021-03-01"), LocalDate.parse("2021-03-31"));
		Persona finance = admin("report-counts");
		JsonNode report = call(HttpMethod.GET, REPORTS + RANGE, finance, null, 200);
		long bookingsPaid = 0;
		long videoSeconds = 0;
		for (JsonNode c : report.get("counts")) {
			if (c.get("metric").asString().equals("marketplace.bookings.paid")) {
				assertThat(c.get("dimension").asString()).isEqualTo("INDIVIDUAL_ONLINE");
				bookingsPaid += c.get("count").asLong();
			}
			if (c.get("metric").asString().equals("marketplace.classroom.seconds") && c.get("dimension").asString().equals("INDIVIDUAL_VIDEO")) {
				videoSeconds += c.get("sum").asLong();
			}
		}
		assertThat(bookingsPaid).isEqualTo(2);
		assertThat(videoSeconds).isEqualTo(6_000);
		// the stored rows are codes and numbers only
		assertThat(String.join("\n", this.jdbc.queryForList(
				"select metric || ' ' || dimension from analytics_marketplace_daily where day between date '2021-03-01' and date '2021-03-31'", String.class)))
			.doesNotContainPattern("[0-9a-f]{8}-[0-9a-f]{4}");
		// recomputing is idempotent (overwrite)
		this.figures.recompute("ET", LocalDate.parse("2021-03-01"), LocalDate.parse("2021-03-31"));
		assertThat(count("""
				select coalesce(sum(count), 0) from analytics_marketplace_daily where metric = 'marketplace.bookings.paid' and country_code = 'ET'
				   and day between date '2021-03-01' and date '2021-03-31'""")).isEqualTo(2);
		// a teaching-type filter keeps the group dimensions out
		JsonNode group = call(HttpMethod.GET, REPORTS + RANGE + "&teachingType=GROUP", finance, null, 200);
		assertThat(group.get("counts").toString()).doesNotContain("INDIVIDUAL_ONLINE", "INDIVIDUAL_VIDEO");
		// CSV
		var csv = perform(HttpMethod.GET, REPORTS + ".csv" + RANGE, finance, null).andReturn().getResponse();
		assertThat(csv.getStatus()).isEqualTo(200);
		assertThat(csv.getContentType()).startsWith("text/csv");
		assertThat(csv.getContentAsString()).startsWith("section,metric,dimension,currency,value").contains("money,commissionMinor,,ETB,3000");
		assertThat(count("select count(*) from audit_logs where action = 'tutoring.report.export' and actor_user_id = ?", finance.userId())).isEqualTo(1);
		// at most 366 days; the end before the start
		assertThat(code(call(HttpMethod.GET, REPORTS + "?from=2020-01-01&to=2021-03-31", finance, null, 400))).isEqualTo("tutoring.report_range_invalid");
		assertThat(code(call(HttpMethod.GET, REPORTS + "?from=2021-03-31&to=2021-03-01", finance, null, 400))).isEqualTo("tutoring.report_range_invalid");
	}

}
