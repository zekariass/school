package com.nemaz.school.tutors.api;

import java.time.Instant;
import java.time.LocalTime;
import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.tutors.application.TutorDirectoryModels.AgeGroup;
import com.nemaz.school.tutors.application.TutorDirectoryModels.AreaOptions;
import com.nemaz.school.tutors.application.TutorDirectoryModels.BookableSlots;
import com.nemaz.school.tutors.application.TutorDirectoryModels.CurriculumOptions;
import com.nemaz.school.tutors.application.TutorDirectoryModels.DeliveryMode;
import com.nemaz.school.tutors.application.TutorDirectoryModels.DirectoryCapabilities;
import com.nemaz.school.tutors.application.TutorDirectoryModels.DirectoryProfile;
import com.nemaz.school.tutors.application.TutorDirectoryModels.DirectoryReview;
import com.nemaz.school.tutors.application.TutorDirectoryModels.RateUnit;
import com.nemaz.school.tutors.application.TutorDirectoryModels.SearchResult;
import com.nemaz.school.tutors.application.TutorDirectoryService;
import com.nemaz.school.tutors.application.TutorDirectoryService.SearchQuery;
import com.nemaz.school.tutors.application.TutorServiceModels.ServiceDelivery;
import com.nemaz.school.tutors.application.TutorServiceModels.ServiceMedia;
import com.nemaz.school.tutors.application.TutorServiceModels.TeachingType;
import com.nemaz.school.tutors.application.TutorSlotService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The tutor directory as families see it (M26). Signed-in verified adults only; a student's or a managed account gets 404
 * {@code tutor.directory_not_found} on every call (there is no directory for students), an adult that is not verified 403
 * {@code tutor.directory_not_available}, and a country where the directory is off 403 {@code tutor.directory_disabled}. Answers
 * never carry a phone number, e-mail address, address, document or note. The only free text of a request is {@code q}, a search
 * word matched against names, headlines and subject names (no contact field is searchable).
 */
@RestController
@RequestMapping("/api/v1/tutor-directory")
@Tag(name = "tutor-directory")
public class TutorDirectoryController {

	private final TutorDirectoryService directory;

	private final TutorSlotService slots;

	TutorDirectoryController(TutorDirectoryService directory, TutorSlotService slots) {
		this.directory = directory;
		this.slots = slots;
	}

	@GetMapping("/capabilities")
	@Operation(operationId = "getTutorDirectoryCapabilities",
			summary = "Whether the directory is open in the caller's country and whether the caller may use it, with how results are ordered. enabled=false: show nothing. 404 for a student's account")
	public DirectoryCapabilities capabilities() {
		return this.directory.capabilities(CurrentUser.require());
	}

	@GetMapping("/search")
	@Operation(operationId = "searchTutorDirectory", summary = """
			Search the verified, listed tutors of the caller's country. Filters (all optional, all must hold): q (words of a name, headline or \
			subject), subjectId and levelId (curriculum), language, areaId (the area and everything inside it), mode (IN_PERSON or ONLINE), ageGroup, \
			minRate and maxRate in minor units of currencyCode (default: the country's currency) and rateUnit (the informational rate), day (ISO, 1 = Monday), \
			acceptingOnly. Service filters, all on one active service of the tutor: teachingType (INDIVIDUAL; GROUP matches nothing yet), deliveryMode \
			(ONLINE or HOME; with areaId the places of the home services), mediaFormat (VIDEO or AUDIO), duration (minutes), minPrice and maxPrice \
			(a lesson's price in minor units of currencyCode: at the chosen duration, else normalised to 60 minutes), timeFrom and timeTo (HH:mm, \
			together, a window of the tutor's weekly pattern in the tutor's own time, on day when given). Cards carry the services offered, the \
			starting price and the media formats. \
			Ordered by relevance of q, then the week of the tutor's latest change, then a daily rotation: never by payment (see ordering). Keyset \
			paging, at most 20 a page, no total. Limited to 60 searches an hour and 300 a day. 400 tutor.search_invalid""")
	public SearchResult search(@RequestParam(required = false) String q, @RequestParam(required = false) UUID subjectId,
			@RequestParam(required = false) UUID levelId, @RequestParam(required = false) String language, @RequestParam(required = false) UUID areaId,
			@RequestParam(required = false) DeliveryMode mode, @RequestParam(required = false) AgeGroup ageGroup, @RequestParam(required = false) Long minRate,
			@RequestParam(required = false) Long maxRate, @RequestParam(required = false) String currencyCode, @RequestParam(required = false) RateUnit rateUnit,
			@RequestParam(required = false) Integer day, @RequestParam(required = false) Boolean acceptingOnly, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit, @RequestParam(required = false) TeachingType teachingType,
			@RequestParam(required = false) ServiceDelivery deliveryMode, @RequestParam(required = false) ServiceMedia mediaFormat,
			@RequestParam(required = false) Integer duration, @RequestParam(required = false) Long minPrice, @RequestParam(required = false) Long maxPrice,
			@RequestParam(required = false) @DateTimeFormat(pattern = "HH:mm") LocalTime timeFrom,
			@RequestParam(required = false) @DateTimeFormat(pattern = "HH:mm") LocalTime timeTo) {
		return this.directory.search(CurrentUser.require(), new SearchQuery(q, subjectId, levelId, language, areaId, mode, ageGroup, minRate, maxRate,
				currencyCode, rateUnit, day, acceptingOnly, cursor, limit, teachingType, deliveryMode, mediaFormat, duration, minPrice, maxPrice, timeFrom,
				timeTo));
	}

	@GetMapping("/tutors/{tutorId}")
	@Operation(operationId = "getTutorDirectoryProfile", summary = """
			The public profile of one verified, listed tutor of the caller's country (the approved listing; no contact data). 404 \
			tutor.directory_not_found for anybody who is not in the directory, whatever the reason""")
	public DirectoryProfile profile(@PathVariable UUID tutorId) {
		return this.directory.profile(CurrentUser.require(), tutorId);
	}

	@GetMapping("/tutors/{tutorId}/reviews")
	@Operation(operationId = "listTutorDirectoryReviews", summary = """
			The published reviews of one listed tutor, newest first (keyset paging; same audience and 404 as the profile): the author's role \
			label, the learner's grade or age band, the subject, the rating, the words and the tutor's one reply. An empty page while reviews are \
			off in the caller's country or the tutor has fewer published reviews than the platform's minimum (M50)""")
	public CursorPage<DirectoryReview> reviews(@PathVariable UUID tutorId, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return this.directory.reviews(CurrentUser.require(), tutorId, cursor, limit);
	}

	@GetMapping("/tutors/{tutorId}/services/{serviceId}/slots")
	@Operation(operationId = "getTutorBookableSlots", summary = """
			When one service of a listed tutor can be booked for one lesson length (duration, from the service's prices) in [from, to) (ISO instants, \
			at most 14 days): the tutor's weekly windows in the tutor's own time zone (answered as timeZone), minus days off, the minimum notice, \
			the booking horizon, the buffer and the tutor's other lessons; instants in UTC. Nothing is reserved. Same audience as the profile; \
			limited to 300 calls an hour. 400 tutoring.slots_range_invalid, 404 tutor.directory_not_found / tutor.service_not_found""")
	public BookableSlots bookableSlots(@PathVariable UUID tutorId, @PathVariable UUID serviceId, @RequestParam int duration,
			@RequestParam Instant from, @RequestParam Instant to) {
		return this.slots.slots(CurrentUser.require(), tutorId, serviceId, duration, from, to);
	}

	@GetMapping("/areas")
	@Operation(operationId = "listTutorDirectoryAreas",
			summary = "The areas of the caller's country to filter or place a tutor by: the top level, or the children of parentId (at most 200)")
	public AreaOptions areas(@RequestParam(required = false) UUID parentId) {
		return this.directory.areas(CurrentUser.require(), parentId);
	}

	@GetMapping("/curriculum")
	@Operation(operationId = "listTutorDirectoryCurriculum",
			summary = "The subjects and levels of the national curriculum offered today in the caller's country (empty when none is published)")
	public CurriculumOptions curriculum() {
		return this.directory.curriculum(CurrentUser.require());
	}

}
