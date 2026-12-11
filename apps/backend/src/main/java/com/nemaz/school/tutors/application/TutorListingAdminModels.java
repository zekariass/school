package com.nemaz.school.tutors.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.billing.PlatformInvoice;
import com.nemaz.school.subscriptions.SubscriptionStatus;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Platform operations' view of tutor listing runs and their three acts (M49). Ids, codes, dates; the operator's note only in the history. */
public final class TutorListingAdminModels {

	private TutorListingAdminModels() {
	}

	@Schema(name = "TutorDirectoryVisibility", description = """
			What a tutor's listing is in the directory now (docs section 5): DRAFT, PENDING_REVIEW, VISIBLE, GRACE (shown in the grace after a \\
			missed payment), HIDDEN_UNPAID (approved and verified but no live run), REJECTED, SUSPENDED (the profile, the listing or the run)""")
	public enum DirectoryVisibility {

		DRAFT, PENDING_REVIEW, VISIBLE, GRACE, HIDDEN_UNPAID, REJECTED, SUSPENDED

	}

	@Schema(name = "TutorListingAction", description = "What platform operations did to a run")
	public enum ListingAction {

		EXTEND, SUSPEND, REINSTATE

	}

	@Schema(name = "TutorListingActionReason", description = "Why (a closed list; details in the note)")
	public enum ActionReason {

		GOODWILL, SERVICE_OUTAGE, PAYMENT_PROBLEM, BILLING_ERROR, POLICY_VIOLATION, UNDER_REVIEW, RESOLVED, OTHER

	}

	@Schema(name = "TutorListingRun", description = """
			A tutor's listing run for platform operations: ids, the country, the plan code, the status and dates, the profile's verification \\
			and listing status and the directory visibility they give together (renewal is always manual: nothing renews by itself)""")
	public record ListingRunView(UUID subscriptionId, UUID tutorId, String countryCode, String planCode, SubscriptionStatus status, Instant periodStart,
			Instant periodEnd, Instant trialEndsAt, Instant graceEndsAt, Instant createdAt, String verificationStatus, String listingStatus,
			DirectoryVisibility visibility) {
	}

	@Schema(name = "TutorListingActionEntry", description = "One act of platform operations on a run, with its reason code and note")
	public record ListingActionView(UUID id, UUID subscriptionId, ListingAction action, String reasonCode, String note, Integer days, String statusBefore,
			String statusAfter, Instant periodEndBefore, Instant periodEndAfter, UUID actedBy, Instant actedAt) {

		@Override
		public String toString() {
			return "ListingActionView[id=" + this.id + ", action=" + this.action + ", reasonCode=" + this.reasonCode + ", note=<redacted>]";
		}

	}

	@Schema(name = "TutorListingHistory", description = "One tutor's runs (newest first), invoices (the latest 50) and the acts of platform operations")
	public record ListingHistoryView(UUID tutorId, List<ListingRunView> runs, List<PlatformInvoice> invoices, List<ListingActionView> actions) {

		public ListingHistoryView {
			runs = List.copyOf(runs);
			invoices = List.copyOf(invoices);
			actions = List.copyOf(actions);
		}

	}

	@Schema(name = "TutorListingExtendRequest", description = "Extend a live run by 1 to 366 days, with a reason code and an optional note (at most 500 characters)")
	public record ListingExtendRequest(@NotNull(message = "validation.required") @Min(1) @Max(366) Integer days,
			@NotNull(message = "validation.required") ActionReason reasonCode, @Size(max = 2000, message = "validation.length") String note) {

		@Override
		public String toString() {
			return "ListingExtendRequest[days=" + this.days + ", reasonCode=" + this.reasonCode + ", note=<redacted>]";
		}

	}

	@Schema(name = "TutorListingActionRequest", description = "A reason code and an optional note (at most 500 characters, plain text)")
	public record ListingActionRequest(@NotNull(message = "validation.required") ActionReason reasonCode,
			@Size(max = 2000, message = "validation.length") String note) {

		@Override
		public String toString() {
			return "ListingActionRequest[reasonCode=" + this.reasonCode + ", note=<redacted>]";
		}

	}

}
