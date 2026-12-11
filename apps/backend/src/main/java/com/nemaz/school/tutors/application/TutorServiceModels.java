package com.nemaz.school.tutors.application;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.tutors.application.TutorDirectoryModels.AgeGroup;
import com.nemaz.school.tutors.application.TutorDirectoryModels.LocationView;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * The requests and views of the tutor's services (M44, docs/Tutor_Marketplace.md 4.1): what a tutor offers individually (online or at
 * home), its prices and the days they are off. Names are unique across the OpenAPI document.
 *
 * <p>
 * The description and the travel description are words families read, so they are reviewed with the listing
 * ({@link ListingRevision#textChanged}); prices, lengths and the other numbers only move the activity time.
 */
public final class TutorServiceModels {

	private TutorServiceModels() {
	}

	@Schema(name = "TutorServiceDelivery", description = "ONLINE (the platform's classroom) or HOME (at the learner's home: no money passes through the platform)")
	public enum ServiceDelivery {

		ONLINE, HOME

	}

	@Schema(name = "TutorServiceMedia", description = "The online classroom with VIDEO (audio and video) or AUDIO only; HOME services have none")
	public enum ServiceMedia {

		VIDEO, AUDIO

	}

	@Schema(name = "TutorServiceStatus", description = "ACTIVE services are offered; PAUSED ones are kept but not shown or bookable")
	public enum ServiceStatus {

		ACTIVE, PAUSED

	}

	@Schema(name = "TutorTeachingType", description = "INDIVIDUAL lessons; GROUP classes are offered in sections (a later milestone): a search for them returns nothing yet")
	public enum TeachingType {

		INDIVIDUAL, GROUP

	}

	// --- requests --------------------------------------------------------------------------------

	@Schema(name = "TutorServicePriceRequest", description = "The price of one lesson length (minutes from the platform's list, GET /tutors/me/services) in minor units of the tutor's country currency")
	public record PriceRequest(@NotNull(message = "validation.required") @Min(5) @Max(480) Integer durationMinutes,
			@NotNull(message = "validation.required") @Min(0) @Max(1_000_000_000_000L) Long priceMinor) {
	}

	@Schema(name = "TutorServiceCreateRequest", description = """
			Offer individual lessons online or at home (one service per delivery mode). ONLINE needs mediaFormat; HOME needs at least one of the \
			tutor's own places (locationIds) and may carry a travel description. subjectIds are a subset of the tutor's listed subjects, prices \
			at least one (an ONLINE price below the price floor is 422 tutoring.price_below_floor with the floor). The service starts ACTIVE""")
	public record ServiceCreateRequest(@NotNull(message = "validation.required") ServiceDelivery deliveryMode, ServiceMedia mediaFormat,
			@Size(max = 1000, message = "validation.tooLong") String description,
			@NotNull(message = "validation.required") @Size(min = 1, max = 20, message = "validation.tooMany") List<UUID> subjectIds,
			@Size(max = 4, message = "validation.tooMany") List<AgeGroup> ageGroups, @Min(0) @Max(720) Integer minNoticeHours,
			@Min(1) @Max(180) Integer bookingHorizonDays, @Min(0) @Max(120) Integer bufferMinutes,
			@Size(max = 5, message = "validation.tooMany") List<UUID> locationIds, @Size(max = 200, message = "validation.tooLong") String travelDescription,
			@NotNull(message = "validation.required") @Size(min = 1, max = 8, message = "validation.tooMany") List<@Valid PriceRequest> prices) {
	}

	@Schema(name = "TutorServiceUpdateRequest", description = """
			Change a service; absent fields stay. subjectIds, locationIds and prices replace the whole list. clearDescription, clearTravelDescription \
			and clearAgeGroups remove the value. The delivery mode and the media format of a service never change (offer another service)""")
	public record ServiceUpdateRequest(@Size(max = 1000, message = "validation.tooLong") String description, Boolean clearDescription,
			@Size(min = 1, max = 20, message = "validation.tooMany") List<UUID> subjectIds,
			@Size(max = 4, message = "validation.tooMany") List<AgeGroup> ageGroups, Boolean clearAgeGroups, @Min(0) @Max(720) Integer minNoticeHours,
			@Min(1) @Max(180) Integer bookingHorizonDays, @Min(0) @Max(120) Integer bufferMinutes,
			@Size(min = 1, max = 5, message = "validation.tooMany") List<UUID> locationIds,
			@Size(max = 200, message = "validation.tooLong") String travelDescription, Boolean clearTravelDescription,
			@Size(min = 1, max = 8, message = "validation.tooMany") List<@Valid PriceRequest> prices) {
	}

	@Schema(name = "TutorTimeOffRequest", description = """
			A day or a range of days off (startsOn to endsOn inclusive, at most a year) in the given time zone (the tutor's by default), or, for one \
			day, a time window (startTime and endTime together). No reason is stored""")
	public record TimeOffRequest(@NotNull(message = "validation.required") LocalDate startsOn, @NotNull(message = "validation.required") LocalDate endsOn,
			LocalTime startTime, LocalTime endTime, @Size(max = 64, message = "validation.tooLong") String timeZone) {
	}

	@Schema(name = "TutoringPriceBelowFloorProblem", description = """
			The 422 problem details of tutoring.price_below_floor: the usual members plus the floor that was missed (floorMinor, in minor units of \
			currencyCode, for the length durationMinutes). Sent when an online price is below the platform's price floor""")
	public record PriceBelowFloorProblem(String type, String title, int status, String detail, String instance, String code, String requestId, long floorMinor,
			int durationMinutes, String currencyCode) {
	}

	// --- views of the tutor's own services -------------------------------------------------------

	@Schema(name = "TutorServicePriceView")
	public record PriceView(int durationMinutes, long priceMinor, String currencyCode) {
	}

	@Schema(name = "TutorServiceSubjectRef", description = "A listed subject of the tutor that the service covers")
	public record SubjectRef(UUID id, String name) {
	}

	@Schema(name = "TutorServiceView", description = "One of the tutor's own services with its prices")
	public record ServiceView(UUID id, ServiceDelivery deliveryMode, ServiceMedia mediaFormat, String description, ServiceStatus status,
			List<SubjectRef> subjects, List<AgeGroup> ageGroups, int minNoticeHours, int bookingHorizonDays, int bufferMinutes, List<LocationView> locations,
			String travelDescription, List<PriceView> prices) {
	}

	@Schema(name = "TutorPriceFloorView", description = "The least price of an online lesson of this media format and length (minor units of currencyCode)")
	public record FloorView(ServiceMedia mediaFormat, int durationMinutes, long floorMinor) {
	}

	@Schema(name = "TutoringPriceFloorPreview", description = """
			The price floor of a sample online lesson with the settings in force for the country (docs 6.2): the inputs, the estimated classroom \\
			cost of one session (millionths of the cost currency) and the least price per learner in minor units of the country's currency, \\
			rounded up. floorMinor is absent with unavailableReason COMMISSION_OFF (no floor: the platform carries the cost), FX_RATE_MISSING \\
			(online prices in the currency are refused until classroom.cost.fx.<currency> is set) or UNREACHABLE""")
	public record FloorPreview(String countryCode, String currencyCode, int minorUnits, ServiceMedia mediaFormat, int minutes, int payingLearners,
			long ratePerMinuteMicro, int safetyFactorPct, int commissionBps, boolean commissionEnabled, String costCurrency,
			java.math.BigDecimal exchangeRate, long costMicro, Long floorMinor, String unavailableReason) {
	}

	@Schema(name = "TutorServicesView", description = """
			The tutor's services and what they need to set them up: the lesson lengths the platform allows, the currency of prices, whether home \
			services are open, whether the marketplace is open for booking, and the price floors (empty when the platform takes no commission; \
			floorsUnavailable = true when a floor applies but the exchange rate of the currency is not set, so online prices are refused)""")
	public record ServicesView(List<ServiceView> services, List<Integer> durations, String currencyCode, boolean homeEnabled, boolean bookingOpen,
			List<FloorView> floors, boolean floorsUnavailable) {
	}

	@Schema(name = "TutorTimeOffView")
	public record TimeOffView(UUID id, LocalDate startsOn, LocalDate endsOn, LocalTime startTime, LocalTime endTime, String timeZone) {
	}

	@Schema(name = "TutorTimeOffList", description = "The tutor's days off from today on (earlier ones are not listed), at most 100")
	public record TimeOffList(List<TimeOffView> items) {
	}

}
