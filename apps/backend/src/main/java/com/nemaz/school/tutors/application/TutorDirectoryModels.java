package com.nemaz.school.tutors.application;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.tutors.application.TutorModels.LanguageView;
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

	@Schema(name = "TutorDirectoryProfile", description = """
			The public profile of a verified, listed tutor, from the approved listing: display name, photo (a media id: read it with \
			GET /media/{id}/url), headline, bio, subjects, languages, area-level places, delivery, an informational rate and the weekly pattern. \
			Never a phone number, e-mail address, address, document or note""")
	public record DirectoryProfile(UUID tutorId, String displayName, UUID photoMediaId, boolean verified, String headline, String bio,
			Integer yearsExperience, List<DirectorySubject> subjects, List<LanguageView> languages, List<LocationView> locations, SettingsView settings,
			List<AvailabilityView> availability) {
	}

	@Schema(name = "TutorDirectoryCard", description = "One search result. relevance is 0 to 100 (0 without words); activeWeek is the first day of the week of the tutor's latest listing change")
	public record DirectoryCard(UUID tutorId, String displayName, UUID photoMediaId, boolean verified, String headline, Integer yearsExperience,
			List<String> subjects, List<String> languages, List<AreaRef> areas, boolean teachesOnline, boolean teachesInPerson, RateView rate,
			boolean acceptingLearners, int relevance, LocalDate activeWeek) {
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
			account is not a verified adult. A student's account gets 404 instead: there is no directory for students""")
	public record DirectoryCapabilities(boolean enabled, String countryCode, boolean mayUse, String reason, SearchOrdering ordering, int maxPageSize) {
	}

	@Schema(name = "TutorDirectoryPreview", description = "The tutor's own listing as families would see it, and whether (and, if not, why not) it is in the directory")
	public record DirectoryPreview(boolean visible, List<HiddenReason> hiddenReasons, DirectoryProfile profile) {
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
