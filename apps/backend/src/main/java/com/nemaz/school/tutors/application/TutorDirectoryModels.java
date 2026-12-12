package com.nemaz.school.tutors.application;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.tutors.application.TutorModels.LanguageView;
import com.nemaz.school.tutors.application.TutorModels.QualificationType;
import com.nemaz.school.tutors.application.TutorServiceModels.PriceView;
import com.nemaz.school.tutors.application.TutorServiceModels.ServiceDelivery;
import com.nemaz.school.tutors.application.TutorServiceModels.ServiceMedia;
import com.nemaz.school.tutors.application.TutorServiceModels.TeachingType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * The requests and views of the tutor directory (M26): the tutor's directory settings, locations and weekly availability, and
 * what a family sees (search cards, a profile, the reference lists). Names are unique across the OpenAPI document.
 *
 * <p>
 * <b>Nothing here carries contact data.</b> No view has a phone number, an e-mail address, a street address, a coordinate, an
 * identity document, a verification note or a reason: {@code TutorDirectorySchemaTest} fails when a field of that kind appears.
 */
public final class TutorDirectoryModels {

	private TutorDirectoryModels() {
	}

	// --- enumerations ----------------------------------------------------------------------------

	/** How often a rate applies. The rate is informational: the platform takes no part in lesson payments. */
	@Schema(name = "TutorRateUnit")
	public enum RateUnit {

		HOUR, SESSION, WEEK, MONTH

	}

	/** The age bands of a learner (the same bands the inquiry of M27 will use). */
	@Schema(name = "TutorAgeGroup")
	public enum AgeGroup {

		PRIMARY, LOWER_SECONDARY, UPPER_SECONDARY, ADULT

	}

	@Schema(name = "TutorDeliveryMode", description = "IN_PERSON or ONLINE (with the tutor's own tools)")
	public enum DeliveryMode {

		IN_PERSON, ONLINE

	}

	/** The factors the order of a search is made of. There is no other factor and no paid placement. */
	@Schema(name = "TutorOrderingFactor")
	public enum OrderingFactor {

		/** How well the words of the search match the tutor's name, headline and subjects (without words: all equal). */
		RELEVANCE,
		/** The week of the tutor's latest change to their listing (a week at a time, so small edits do not reorder). */
		RECENT_ACTIVITY,
		/** Tutors that are equal on the two factors above are rotated every day, so nobody is always first. */
		DAILY_ROTATION

	}

	/** Why a tutor is not in the directory (for the tutor's own preview). */
	@Schema(name = "TutorHiddenReason")
	public enum HiddenReason {

		DIRECTORY_OFF, NOT_VERIFIED, SUSPENDED, LISTING_NOT_APPROVED, ACCOUNT_INACTIVE,
		/** The tutor never started a trial or paid (the listing subscription of M27). */
		NO_SUBSCRIPTION,
		/** The trial or the paid period and its grace ended: paying lists the tutor again. */
		SUBSCRIPTION_ENDED

	}

	// --- tutor: directory settings ---------------------------------------------------------------

	@Schema(name = "TutorDirectorySettingsRequest", description = """
			Delivery, learners and rate of the listing; absent fields stay. A rate is all three of rateFromMinor, rateUnit and currencyCode \
			(clearRate removes it); the rate is informational. teachesOnline and teachesInPerson cannot both be false""")
	public record DirectorySettingsRequest(Boolean teachesOnline, Boolean teachesInPerson, @Min(1) @Max(200) Integer serviceRadiusKm,
			Boolean clearServiceRadius, @Size(max = 4, message = "validation.tooMany") List<AgeGroup> ageGroups, Boolean clearAgeGroups,
			@Min(0) @Max(1_000_000_000L) Long rateFromMinor, RateUnit rateUnit, @Size(min = 3, max = 3, message = "validation.invalid") String currencyCode,
			Boolean clearRate, Boolean acceptingLearners) {
	}

	@Schema(name = "TutorLocationRequest", description = "An area (a city, sub-city or woreda of the tutor's country) and an optional neighbourhood name of at most 80 characters. Never an address")
	public record LocationRequest(@NotNull(message = "validation.required") UUID areaId,
			@Size(max = 80, message = "validation.tooLong") String neighbourhood, Boolean primary) {
	}

	@Schema(name = "TutorLocationsRequest", description = "The whole list of places (at most 5, each area once); exactly one is the primary one (the first when none is marked)")
	public record LocationsRequest(@NotNull(message = "validation.required") @Size(max = 5, message = "validation.tooMany") List<@Valid LocationRequest> locations) {
	}

	@Schema(name = "TutorAvailabilitySlotRequest", description = "One weekly window (ISO day, 1 = Monday) in the tutor's time zone; end after start; windows of a day do not overlap")
	public record AvailabilitySlotRequest(@NotNull(message = "validation.required") @Min(1) @Max(7) Integer dayOfWeek,
			@NotNull(message = "validation.required") LocalTime startTime, @NotNull(message = "validation.required") LocalTime endTime,
			@Size(max = 64, message = "validation.tooLong") String timeZone, Boolean active) {
	}

	@Schema(name = "TutorAvailabilityRequest", description = "The whole weekly pattern (at most 28 windows). It is informational: nothing is reserved")
	public record AvailabilityRequest(@NotNull(message = "validation.required") @Size(max = 28, message = "validation.tooMany") List<@Valid AvailabilitySlotRequest> slots) {
	}

	@Schema(name = "TutorSubjectDetailsRequest", description = """
			The curriculum link and the level range of one listed subject (from GET /tutor-directory/curriculum). Absent fields stay; \
			clearCurriculum removes the link and the levels. The levels belong to the subject's curriculum version; levelToId needs levelFromId \
			and is not before it""")
	public record SubjectDetailsRequest(UUID curriculumSubjectId, UUID levelFromId, UUID levelToId, Boolean clearCurriculum) {
	}

	// --- shared views ----------------------------------------------------------------------------

	@Schema(name = "TutorAreaRef", description = "An administrative area: its id, level and names by language code")
	public record AreaRef(UUID id, int level, Map<String, String> name) {
	}

	@Schema(name = "TutorLocationView", description = "A place the tutor teaches: the area with its parents (nearest first) and an optional neighbourhood name")
	public record LocationView(UUID id, AreaRef area, List<AreaRef> parents, String neighbourhood, boolean primary) {
	}

	@Schema(name = "TutorAvailabilityView")
	public record AvailabilityView(UUID id, int dayOfWeek, LocalTime startTime, LocalTime endTime, String timeZone, boolean active) {
	}

	@Schema(name = "TutorCurriculumSubjectRef")
	public record CurriculumSubjectRef(UUID id, String code, Map<String, String> name) {
	}

	@Schema(name = "TutorLevelRef")
	public record LevelRef(UUID id, String code, Map<String, String> name, int sequence) {
	}

	@Schema(name = "TutorRateView", description = "An informational rate: the platform takes no part in lesson payments")
	public record RateView(long fromMinor, RateUnit unit, String currencyCode) {
	}

	@Schema(name = "TutorDirectorySettingsView", description = "Delivery, learners and rate of the tutor's listing")
	public record SettingsView(boolean teachesOnline, boolean teachesInPerson, Integer serviceRadiusKm, List<AgeGroup> ageGroups, RateView rate,
			boolean acceptingLearners) {
	}

	// --- what a family sees ----------------------------------------------------------------------

	@Schema(name = "TutorDirectorySubject", description = "A subject the tutor teaches, with the curriculum subject and level range when the tutor linked them")
	public record DirectorySubject(String name, CurriculumSubjectRef curriculumSubject, LevelRef levelFrom, LevelRef levelTo) {
	}

	@Schema(name = "TutorDirectoryQualification", description = """
			A qualification the platform VERIFIED, as the tutor wrote it: type, title, institution and year. Never the document, a status \
			or a note""")
	public record DirectoryQualification(QualificationType type, String title, String institution, Integer yearAwarded) {
	}

	/** Why a service cannot be booked now: a closed list of codes (nothing about the tutor's documents beyond the code). */
	@Schema(name = "TutorBookingUnavailableReason", description = """
			MARKETPLACE_OFF: the marketplace is not open for booking in the visitor's country. MINORS_REQUIREMENTS_MISSING: the service is open \
			to children and the tutor has not met what the country requires before teaching them. SERVICE_PAUSED and PAYMENTS_OFF are part of the \
			list for later milestones (a paused service is not on the profile; payments are not part of canBook yet) and are not returned now""")
	public enum BookingUnavailableReason {

		MARKETPLACE_OFF, MINORS_REQUIREMENTS_MISSING, SERVICE_PAUSED, PAYMENTS_OFF

	}

	@Schema(name = "TutorDirectoryService", description = """
			An individual service of the tutor as families read it: delivery mode, media format (online), the reviewed description, the \
			subjects and age groups it covers, the notice and the booking horizon, the areas and travel description (home), and a price per \
			lesson length. canBook is false while the marketplace is off or when the tutor has not met the requirements to teach children; it \
			says nothing about free times (see the slots endpoint)""")
	public record DirectoryService(UUID id, TeachingType teachingType, ServiceDelivery deliveryMode, ServiceMedia mediaFormat, String description,
			List<String> subjects, List<AgeGroup> ageGroups, int minNoticeHours, int bookingHorizonDays, List<LocationView> areas, String travelDescription,
			List<PriceView> prices, boolean canBook, BookingUnavailableReason bookingUnavailableReason) {
	}

	@Schema(name = "TutorDirectoryProfile", description = """
			saved says whether the caller saved the tutor; timeZone is the tutor's own zone (the zone of the availability windows, else the \
			country's), the one the slots endpoint answers in. The public profile of a verified, listed tutor, from the approved listing: display name, photo (a media id: read it with \
			GET /media/{id}/url), headline, bio, subjects, languages, area-level places, delivery, an informational rate, the weekly pattern, \
			the active services with their prices and the verified qualifications (type, title, institution, year). rating and recentlyBooked \
			are present only while reviews are on in the country and the tutor has enough published reviews or completed bookings (M50; \
			list the reviews with GET /tutor-directory/tutors/{tutorId}/reviews). Never a phone number, e-mail address, address, document or note""")
	public record DirectoryProfile(UUID tutorId, String displayName, UUID photoMediaId, boolean verified, String headline, String bio,
			Integer yearsExperience, List<DirectorySubject> subjects, List<LanguageView> languages, List<LocationView> locations, SettingsView settings,
			List<AvailabilityView> availability, List<DirectoryService> services, List<DirectoryQualification> qualifications, boolean saved,
			String timeZone, List<DirectoryGroupClass> groupClasses, DirectoryRating rating, Integer recentlyBooked) {
	}

	@Schema(name = "TutorDirectoryRating", description = """
			The average (one decimal, 1 to 5) and the number of the published reviews of a tutor. Present only at or above the platform's \
			minimum number of reviews and while reviews are on in the country (M50)""")
	public record DirectoryRating(double average, int count) {
	}

	@Schema(name = "TutorDirectoryReviewReply", description = "The tutor's one public reply to a review")
	public record DirectoryReviewReply(String body, Instant at) {

		@Override
		public String toString() {
			return "DirectoryReviewReply[text=redacted]";
		}

	}

	@Schema(name = "TutorDirectoryReview", description = """
			A published review of a tutor from the adult who paid for a completed lesson or class (M50): authorRole is PARENT or LEARNER (a \
			label, never a name), the learner's curriculum level (its names by language code in grade) or, without one, ageBand, \
			and the subject of the lesson; rating 1 to 5; body is plain text (never links or markup); edited says the author changed it once. \
			No name, no id of the author, the booking or the child""")
	public record DirectoryReview(UUID id, String authorRole, String ageBand, Map<String, String> grade, String subject, int rating,
			String body, Instant createdAt, boolean edited, DirectoryReviewReply reply) {

		@Override
		public String toString() {
			return "DirectoryReview[id=" + this.id + ", text=redacted]";
		}

	}

	@Schema(name = "TutorDirectoryGroupClass", description = """
			A group class of the tutor that takes enrolments now (M47): the published title, the price of one session, its length and the next \
			first session of a weekly time with places; open it with GET /tutoring/group-classes/{classId}""")
	public record DirectoryGroupClass(UUID classId, String title, long pricePerSessionMinor, String currencyCode, int sessionMinutes,
			java.time.Instant nextStartsAt) {
	}

	@Schema(name = "TutorDirectoryCardService", description = "A kind of lesson the tutor offers now: teaching type, delivery mode and media format (online)")
	public record CardService(TeachingType teachingType, ServiceDelivery deliveryMode, ServiceMedia mediaFormat) {
	}

	@Schema(name = "TutorDirectoryCard", description = """
			One search result. relevance is 0 to 100 (0 without words); activeWeek is the first day of the week of the tutor's latest listing \
			change; services, startingPrice (the lowest price of an active service, with its length) and mediaFormats come from the active services. \
			subjectLevels are the subjects with the curriculum subject and the level range the tutor linked (as on the profile); availableDays are the ISO \
			days (1 = Monday) that have an active weekly window; saved says whether the caller saved the tutor; groupClassCount is the number of the \
			tutor's group classes that take enrolments now (M47). rating (average and count of published reviews) and recentlyBooked (completed \
			lessons and classes of the last 90 days) are present only while reviews are on in the country and at or above the platform's minimums \
			(M50): a tutor without them has no rating, not a zero. The order of the results never depends on either""")
	public record DirectoryCard(UUID tutorId, String displayName, UUID photoMediaId, boolean verified, String headline, Integer yearsExperience,
			List<String> subjects, List<String> languages, List<AreaRef> areas, boolean teachesOnline, boolean teachesInPerson, RateView rate,
			boolean acceptingLearners, int relevance, LocalDate activeWeek, List<CardService> services, PriceView startingPrice,
			List<ServiceMedia> mediaFormats, List<DirectorySubject> subjectLevels, List<Integer> availableDays, boolean saved, int groupClassCount,
			DirectoryRating rating, Integer recentlyBooked) {
	}

	@Schema(name = "TutorSearchOrdering", description = "How the results are ordered, shown with every page. paidPlacement is always false")
	public record SearchOrdering(List<OrderingFactor> factors, boolean paidPlacement) {
	}

	@Schema(name = "TutorSearchResult", description = "One page of the directory: the cards, the cursor of the next page and how they are ordered")
	public record SearchResult(List<DirectoryCard> items, String nextCursor, SearchOrdering ordering) {

		public SearchResult {
			items = List.copyOf(items);
		}

	}

	@Schema(name = "TutorDirectoryCapabilities", description = """
			Whether the caller may use the directory. enabled=false: show nothing. mayUse=false with a reason: the directory is open but the \
			account is not a verified adult. lessonDurations are the lesson lengths in minutes the platform allows (setting tutoring.durations, the \
			country's value wins). A student's account gets 404 instead: there is no directory for students""")
	public record DirectoryCapabilities(boolean enabled, String countryCode, boolean mayUse, String reason, SearchOrdering ordering, int maxPageSize,
			List<Integer> lessonDurations) {
	}

	@Schema(name = "TutorListingMode", description = "PAID: a live listing subscription is needed to be in the directory; FREE: it is not (no trial or invoice can be started)")
	public enum ListingMode {

		FREE, PAID

	}

	@Schema(name = "TutorDirectoryPreview", description = """
			The tutor's own listing as families would see it, and whether (and, if not, why not) it is in the directory. listingMode says \
			whether the directory asks for a listing subscription in the tutor's country (FREE: it does not)""")
	public record DirectoryPreview(boolean visible, List<HiddenReason> hiddenReasons, ListingMode listingMode, DirectoryProfile profile) {
	}

	// --- bookable slots --------------------------------------------------------------------------

	@Schema(name = "TutorBookableSlot", description = "One lesson the family can ask for: start and end instants (UTC)")
	public record BookableSlot(Instant startsAt, Instant endsAt) {
	}

	@Schema(name = "TutorBookableSlots", description = """
			The times at which one service can be booked for one lesson length in [from, to) (at most 14 days): the tutor's weekly windows in \
			the tutor's own time zone (timeZone, given so the family can show it), minus days off, the minimum notice, the booking horizon, \
			the buffer and the tutor's other lessons. Instants are UTC; show them in the family's zone and say which. Nothing is reserved""")
	public record BookableSlots(UUID tutorId, UUID serviceId, int durationMinutes, String timeZone, Instant from, Instant to, PriceView price,
			List<BookableSlot> slots) {
	}

	// --- reference lists -------------------------------------------------------------------------

	@Schema(name = "TutorAreaOption", description = "An area to choose: a place of the caller's country, with its parent")
	public record AreaOption(UUID id, UUID parentId, int level, String code, Map<String, String> name) {
	}

	@Schema(name = "TutorAreaOptions", description = "The areas of the caller's country: the top level, or the children of parentId. At most 200 per list")
	public record AreaOptions(String countryCode, List<AreaOption> areas) {
	}

	@Schema(name = "TutorCurriculumSubjectOption")
	public record CurriculumSubjectOption(UUID id, UUID versionId, String code, Map<String, String> name) {
	}

	@Schema(name = "TutorCurriculumLevelOption")
	public record CurriculumLevelOption(UUID id, UUID versionId, String code, Map<String, String> name, int sequence) {
	}

	@Schema(name = "TutorCurriculumOptions", description = "The subjects and levels of the national curriculum offered today in the caller's country (empty when none is published)")
	public record CurriculumOptions(String countryCode, List<CurriculumSubjectOption> subjects, List<CurriculumLevelOption> levels) {
	}

}
