package com.nemaz.school.tutors.api;

import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.tutors.application.TutorDirectoryModels.AgeGroup;
import com.nemaz.school.tutors.application.TutorDirectoryModels.AreaOptions;
import com.nemaz.school.tutors.application.TutorDirectoryModels.CurriculumOptions;
import com.nemaz.school.tutors.application.TutorDirectoryModels.DeliveryMode;
import com.nemaz.school.tutors.application.TutorDirectoryModels.DirectoryCapabilities;
import com.nemaz.school.tutors.application.TutorDirectoryModels.DirectoryProfile;
import com.nemaz.school.tutors.application.TutorDirectoryModels.RateUnit;
import com.nemaz.school.tutors.application.TutorDirectoryModels.SearchResult;
import com.nemaz.school.tutors.application.TutorDirectoryService;
import com.nemaz.school.tutors.application.TutorDirectoryService.SearchQuery;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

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

	TutorDirectoryController(TutorDirectoryService directory) {
		this.directory = directory;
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
			minRate and maxRate in minor units of currencyCode (default: the country's currency) and rateUnit, day (ISO, 1 = Monday), acceptingOnly. \
			Ordered by relevance of q, then the week of the tutor's latest change, then a daily rotation: never by payment (see ordering). Keyset \
			paging, at most 20 a page, no total. Limited to 60 searches an hour and 300 a day. 400 tutor.search_invalid""")
	public SearchResult search(@RequestParam(required = false) String q, @RequestParam(required = false) UUID subjectId,
			@RequestParam(required = false) UUID levelId, @RequestParam(required = false) String language, @RequestParam(required = false) UUID areaId,
			@RequestParam(required = false) DeliveryMode mode, @RequestParam(required = false) AgeGroup ageGroup, @RequestParam(required = false) Long minRate,
			@RequestParam(required = false) Long maxRate, @RequestParam(required = false) String currencyCode, @RequestParam(required = false) RateUnit rateUnit,
			@RequestParam(required = false) Integer day, @RequestParam(required = false) Boolean acceptingOnly, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return this.directory.search(CurrentUser.require(), new SearchQuery(q, subjectId, levelId, language, areaId, mode, ageGroup, minRate, maxRate,
				currencyCode, rateUnit, day, acceptingOnly, cursor, limit));
	}

	@GetMapping("/tutors/{tutorId}")
	@Operation(operationId = "getTutorDirectoryProfile", summary = """
			The public profile of one verified, listed tutor of the caller's country (the approved listing; no contact data). 404 \
			tutor.directory_not_found for anybody who is not in the directory, whatever the reason""")
	public DirectoryProfile profile(@PathVariable UUID tutorId) {
		return this.directory.profile(CurrentUser.require(), tutorId);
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
