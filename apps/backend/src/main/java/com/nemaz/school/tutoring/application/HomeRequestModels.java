package com.nemaz.school.tutoring.application;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * The requests and views of the home tutorials (M48, docs/Tutor_Marketplace.md 4.3 and 5). Names are unique across the OpenAPI document.
 * <b>Nothing here carries an address except {@link AddressView}</b>, the answer of the one endpoint that reads it; a request view says
 * only that an address was given. A tutor's view of a learner is a first name, an age band and a grade, never anything else.
 */
public final class HomeRequestModels {

	private HomeRequestModels() {
	}

	@Schema(name = "TutoringHomeRequestStatus", description = """
			REQUESTED (waiting for the tutor), ACCEPTED (the family then gives the address), DECLINED, PROPOSED (the tutor proposed other times; the \\
			family answers), COMPLETED or CANCELLED (also what an unanswered request becomes: reasonCode EXPIRED, closedBy SYSTEM)""")
	public enum HomeStatus {

		REQUESTED, ACCEPTED, DECLINED, PROPOSED, COMPLETED, CANCELLED

	}

	@Schema(name = "TutoringHomeReasonCode", description = "Why a request was declined or cancelled: a code, never text (EXPIRED is the system's)")
	public enum ReasonCode {

		NOT_AVAILABLE, OUTSIDE_AREA, SUBJECT_NOT_OFFERED, TIMES_DONT_FIT, CHANGED_MIND, FOUND_ANOTHER_TUTOR, UNAVAILABLE, OTHER, EXPIRED

	}

	@Schema(name = "TutoringHomeClosedBy")
	public enum ClosedBy {

		FAMILY, TUTOR, SYSTEM

	}

	@Schema(name = "TutoringHomeAgeBand", description = "A learner's age as the tutor sees it: a band, never a birthday or a year")
	public enum AgeBand {

		UNDER_6, FROM_6_TO_9, FROM_10_TO_13, FROM_14_TO_17, ADULT, UNKNOWN

	}

	@Schema(name = "TutoringHomeTimeOption", description = "A lesson time: the instant it starts and its length in minutes (one of the lengths the platform allows, GET /tutor-directory/capabilities)")
	public record TimeOption(@NotNull(message = "validation.required") Instant startsAt,
			@NotNull(message = "validation.required") @Min(value = 5, message = "validation.invalid") @Max(value = 480, message = "validation.invalid") Integer durationMinutes) {
	}

	@Schema(name = "TutoringHomeTime")
	public record TimeView(Instant startsAt, Instant endsAt, int durationMinutes) {
	}

	@Schema(name = "TutoringHomeRequestCreate", description = """
			Ask a tutor to come to the learner's home. tutorId and serviceId (the tutor's ACTIVE HOME service), learnerId (the caller's own learner; a \\
			linked child needs a link that allows booking and paying), areaId (the administrative area the family lives in: it must be one of the \\
			service's places or inside one), one to five preferred times and optional requirements (plain text, at most 1000 characters; never an \\
			address: that is given only after the tutor accepts)""")
	public record HomeRequestCreate(@NotNull(message = "validation.required") UUID tutorId, @NotNull(message = "validation.required") UUID serviceId,
			@NotNull(message = "validation.required") UUID learnerId, @NotNull(message = "validation.required") UUID areaId,
			@NotNull(message = "validation.required") @Size(min = 1, max = 5, message = "validation.invalid") List<@Valid TimeOption> preferredTimes,
			@Size(max = 2000, message = "validation.tooLong") String requirements) {

		@Override
		public String toString() {
			return "HomeRequestCreate[redacted]";
		}

	}

	@Schema(name = "TutoringHomeRequestCreated", description = "The answer of the create call: ids and state only (it is kept by the idempotency store for 24 hours, so no name and no text); read the request with GET")
	public record HomeRequestCreated(UUID id, HomeStatus status, Instant expiresAt) {
	}

	@Schema(name = "TutoringHomeAnswerRequest", description = "Accept: the lessons agreed, a subset of the offered times (exact instants and lengths); absent means all of them")
	public record AnswerRequest(@Size(min = 1, max = 5, message = "validation.invalid") List<@Valid TimeOption> agreedTimes) {
	}

	@Schema(name = "TutoringHomeProposeRequest", description = "The tutor proposes other times: one to five, in the same limits as the family's (notice, horizon, lengths)")
	public record ProposeRequest(@NotNull(message = "validation.required") @Size(min = 1, max = 5, message = "validation.invalid") List<@Valid TimeOption> proposedTimes) {
	}

	@Schema(name = "TutoringHomeReasonRequest", description = "Decline or cancel: a reason code (required when a tutor declines)")
	public record ReasonRequest(ReasonCode reasonCode) {
	}

	@Schema(name = "TutoringHomeAddressRequest", description = """
			The address the tutor is to come to, as the family writes it (plain text, 5 to 300 characters). Only after the tutor accepted; it is sealed \\
			(AES-GCM) and readable only by the accepted tutor and the requesting adult until the retention window ends""")
	public record AddressRequest(@NotNull(message = "validation.required") @Size(max = 600, message = "validation.tooLong") String address) {

		@Override
		public String toString() {
			return "AddressRequest[redacted]";
		}

	}

	@Schema(name = "TutoringHomeAddress", description = """
			The address (the only place it is ever returned; Cache-Control: no-store), until when it can be read by the caller (the tutor's window ends \
			shortly after the last agreed lesson, the family's at the end of the retention period) and, for the tutor only, the given name of the adult \
			who asked (read live; it appears nowhere else for a tutor)""")
	public record AddressView(UUID requestId, String address, Instant readableUntil, String requesterName) {

		@Override
		public String toString() {
			return "AddressView[redacted]";
		}

	}

	@Schema(name = "TutoringHomeFamilyLearner", description = "The learner as the family sees them: null name and age when a linked child's link does not allow it now")
	public record FamilyLearner(UUID id, LearnerModels.LearnerKind kind, String firstName, Integer ageYears, boolean available) {
	}

	@Schema(name = "TutoringHomeTutorLearner", description = """
			The learner as the tutor sees them, and nothing more: first name, age band and grade (gradeLabel of a linked child, grade for an added \\
			one). Absent when the request ended without an acceptance, or when a linked child's link is no longer valid""")
	public record TutorLearner(String firstName, AgeBand ageBand, String gradeLabel, Map<String, String> grade) {
	}

	@Schema(name = "TutoringHomeFamilyCapabilities", description = "What the family may do with the request now (the API checks again)")
	public record FamilyCapabilities(boolean canAcceptProposal, boolean canDecline, boolean canCancel, boolean canGiveAddress, boolean canReadAddress) {
	}

	@Schema(name = "TutoringHomeTutorCapabilities", description = "What the tutor may do with the request now (the API checks again)")
	public record TutorCapabilities(boolean canAccept, boolean canDecline, boolean canPropose, boolean canComplete, boolean canCancel, boolean canReadAddress) {
	}

	@Schema(name = "TutoringHomeRequest", description = """
			A request as the family sees it. addressGiven says only that an address was given (never what it is). areaName is the name of the \\
			family's area in the language of the request (Accept-Language, else English; null when the area has no name). Times are instants; \\
			timeZone is the tutor's zone, the one the lessons are shown in""")
	public record FamilyHomeRequest(UUID id, HomeStatus status, UUID tutorId, String tutorName, UUID serviceId, FamilyLearner learner, UUID areaId, String areaName, String timeZone,
			String requirements, List<TimeView> preferredTimes, List<TimeView> proposedTimes, List<TimeView> agreedTimes, Instant expiresAt, ReasonCode reasonCode,
			ClosedBy closedBy, boolean addressGiven, Instant readableUntil, Instant createdAt, int version, FamilyCapabilities capabilities) {

		@Override
		public String toString() {
			return "FamilyHomeRequest[" + this.id + "]";
		}

	}

	@Schema(name = "TutoringHomeTutorRequest", description = """
			A request as the tutor sees it: the learner's first name, age band and grade, the family's area (id and name in the language of the \\
			request), the requirements text and the times. \\
			Never who the family is, the learner's id or the address (read it with the address endpoint after accepting)""")
	public record TutorHomeRequest(UUID id, HomeStatus status, TutorLearner learner, UUID areaId, String areaName, String timeZone, String requirements, List<TimeView> preferredTimes,
			List<TimeView> proposedTimes, List<TimeView> agreedTimes, Instant expiresAt, ReasonCode reasonCode, ClosedBy closedBy, boolean addressShared,
			Instant readableUntil, Instant createdAt, int version, TutorCapabilities capabilities) {

		@Override
		public String toString() {
			return "TutorHomeRequest[" + this.id + "]";
		}

	}

}
