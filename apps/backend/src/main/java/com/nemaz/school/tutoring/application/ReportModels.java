package com.nemaz.school.tutoring.application;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

/** The marketplace's finance and operations report (M49, docs/Tutor_Marketplace.md section 10): counts and sums, never a person. */
public final class ReportModels {

	private ReportModels() {
	}

	@Schema(name = "TutoringTeachingType", description = "INDIVIDUAL lessons or GROUP classes")
	public enum TeachingType {

		INDIVIDUAL, GROUP

	}

	@Schema(name = "TutoringDeliveryMode", description = "ONLINE (through the platform, with money) or HOME (no money passes through the platform)")
	public enum DeliveryMode {

		ONLINE, HOME

	}

	@Schema(name = "TutoringReportCount", description = """
			A daily count summed over the range (a snapshot: its latest day), from the analytics store: metric, dimension code (e.g. \\
			INDIVIDUAL_ONLINE, GROUP_VIDEO, a run status) and the count; sum is the total seconds for classroom time""")
	public record CountLine(String metric, String dimension, long count, Long sum, String description) {
	}

	@Schema(name = "TutoringReportMoney", description = """
			Money of one currency over the range, read live from the ledgers and tables (SQL sums; minor units). familyPayments: verified \\
			payments received; commissionMinor: commission credited less commission reversed (no commission on refunded lessons); \\
			earningsAccruedMinor: tutors' net earnings credited in the range; tutorPendingMinor and tutorAvailableMinor: the tutors' balances at \\
			the end of the range; payoutsPaidCount: transfers recorded in the range, payoutsPaidMinor: their amount less transfers that came back in \\
			the range; payoutsPending: payout requests open now; refunds: refunds finance approved in the range, refundsRecordedMinor those \\
			recorded (returned) in the range; providerCost: the classroom provider's cost of the range's rooms converted with \\
			classroom.cost.fx.<currency> (null when no rate is set), estimated and the part reconciled with the provider's report; \\
			processingCostMinor: the payment providers' fee as an estimate (tutoring.processing_cost_bps); contributionMinor = commission − \\
			provider cost − processing cost (null without a rate)""")
	public record MoneyLine(String currencyCode, long familyPaymentsCount, long familyPaymentsMinor, long commissionMinor, long earningsAccruedMinor,
			long tutorPendingMinor, long tutorAvailableMinor, long payoutsPaidCount, long payoutsPaidMinor, long payoutsPendingCount, long payoutsPendingMinor,
			long refundsCount, long refundsMinor, long refundsRecordedMinor, Long providerCostEstimatedMinor, Long providerCostReconciledMinor,
			long processingCostMinor, Long contributionMinor, BigDecimal exchangeRate) {
	}

	@Schema(name = "TutoringReportClassroom", description = """
			Classroom use of the range's rooms, read live: provider cost in millionths of the cost currency (estimated and reconciled) and the \\
			monthly free minutes of the provider's plan (classroom.cost.included_minutes_*, shown for reference: costs are not reduced by them)""")
	public record ClassroomLine(String costCurrency, long estimatedCostMicro, long reconciledCostMicro, long includedMinutesVideo, long includedMinutesAudio) {
	}

	@Schema(name = "TutoringReport", description = """
			The marketplace report for a range of dates (at most 366 days), a country, a teaching type and a delivery mode. Counts come from the \\
			nightly aggregates (through yesterday); money is live. Nothing in it is about one person""")
	public record Report(LocalDate from, LocalDate to, String countryCode, TeachingType teachingType, DeliveryMode deliveryMode, Instant generatedAt,
			long visibleListings, List<CountLine> counts, List<MoneyLine> money, ClassroomLine classroom, int processingCostBps) {

		public Report {
			counts = List.copyOf(counts);
			money = List.copyOf(money);
		}

	}

}
