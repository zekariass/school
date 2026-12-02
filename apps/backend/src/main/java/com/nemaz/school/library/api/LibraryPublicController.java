package com.nemaz.school.library.api;

import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.library.application.LibraryModels.ResourceView;
import com.nemaz.school.library.application.LibraryResourceQueries;
import com.nemaz.school.library.application.LibraryResourceQueries.Filters;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The resources a school shared with the public (a PUBLIC rule, which only a library manager can give and only under an open
 * licence). Any signed-in person who holds a role (student, staff, guardian) anywhere may read them, from schools that have the
 * library on; the predicate is the same one every other read uses.
 */
@RestController
@RequestMapping("/api/v1/library/public/resources")
@Tag(name = "library")
public class LibraryPublicController {

	private final LibraryResourceQueries queries;

	LibraryPublicController(LibraryResourceQueries queries) {
		this.queries = queries;
	}

	@GetMapping
	@Operation(operationId = "listPublicLibraryResources",
			summary = "Published resources shared with the public by any school that has the library on, newest first, keyset paged. Filters: q, resourceType, languageCode, categoryId, gradeLevelId and subjectId (ids of the owning school)")
	public CursorPage<ResourceView> list(@RequestParam(required = false) String q, @RequestParam(required = false) UUID gradeLevelId,
			@RequestParam(required = false) UUID subjectId, @RequestParam(required = false) UUID categoryId,
			@RequestParam(required = false) String resourceType, @RequestParam(required = false) String languageCode,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.queries.listPublic(CurrentUser.require(), new Filters(q, gradeLevelId, subjectId, categoryId, resourceType,
				languageCode, null, false, null, cursor, limit));
	}

	@GetMapping("/{resourceId}")
	@Operation(operationId = "getPublicLibraryResource", summary = "One publicly shared resource; 404 library.resource_not_found for anything else, whatever the reason")
	public ResourceView get(@PathVariable UUID resourceId) {
		return this.queries.getPublic(CurrentUser.require(), resourceId);
	}

}
