package com.nemaz.school.library.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.curriculum.ObjectiveTag;
import com.nemaz.school.library.application.LibraryAccess;
import com.nemaz.school.library.application.LibraryModels.AccessRequest;
import com.nemaz.school.library.application.LibraryModels.Capabilities;
import com.nemaz.school.library.application.LibraryModels.ObjectivesRequest;
import com.nemaz.school.library.application.LibraryModels.ResourceRequest;
import com.nemaz.school.library.application.LibraryModels.ResourceUpdate;
import com.nemaz.school.library.application.LibraryModels.ResourceView;
import com.nemaz.school.library.application.LibraryModels.RuleView;
import com.nemaz.school.library.application.LibraryModels.TakedownRequest;
import com.nemaz.school.library.application.LibraryResourceQueries;
import com.nemaz.school.library.application.LibraryResourceQueries.Filters;
import com.nemaz.school.library.application.LibraryResourceService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The resources of a school's digital library (M19). Reading is open to the school's members and answers only what the one
 * library predicate lets the caller read; contributing needs ACTIVE school staff or {@code school.library.manage}; a caller who
 * cannot see the school gets 404, a member without the right 403, and a school without the library 403
 * {@code library.feature_disabled} (the flag ships off).
 */
@RestController
@RequestMapping("/api/v1/schools/{schoolId}/library")
@Tag(name = "library")
public class LibraryResourceController {

	private final LibraryAccess access;

	private final LibraryResourceQueries queries;

	private final LibraryResourceService resources;

	LibraryResourceController(LibraryAccess access, LibraryResourceQueries queries, LibraryResourceService resources) {
		this.access = access;
		this.queries = queries;
		this.resources = resources;
	}

	/** Publishing may carry the rights attestation. */
	public record PublishRequest(Boolean rightsConfirmed) {
	}

	@GetMapping("/capabilities")
	@Operation(operationId = "getLibraryCapabilities",
			summary = "What the signed-in person may do in this school's library: contribute (school staff, managers), manage, share publicly, and the vocabularies. 404 for a stranger, 403 library.feature_disabled while the library is off")
	public Capabilities capabilities(@PathVariable UUID schoolId) {
		return this.access.capabilities(CurrentUser.require(), schoolId);
	}

	@GetMapping("/resources")
	@Operation(operationId = "listLibraryResources",
			summary = "Browse the library: only the resources the caller may read (audience rules, status, takedown), newest first, keyset paged. Filters: q (title text, 2 to 100 characters, trigram match), gradeLevelId, subjectId, categoryId, resourceType, languageCode, objectiveId (curriculum objective; at most 200 resources), mine, status (default PUBLISHED; drafts, archived and taken-down resources show only to their creator and managers). Lists carry no curriculum objectives: read one resource for them")
	public CursorPage<ResourceView> list(@PathVariable UUID schoolId, @RequestParam(required = false) String q,
			@RequestParam(required = false) UUID gradeLevelId, @RequestParam(required = false) UUID subjectId,
			@RequestParam(required = false) UUID categoryId, @RequestParam(required = false) String resourceType,
			@RequestParam(required = false) String languageCode, @RequestParam(required = false) UUID objectiveId,
			@RequestParam(required = false, defaultValue = "false") boolean mine, @RequestParam(required = false) String status,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		CurrentUser user = CurrentUser.require();
		this.access.requireMember(user, schoolId);
		return this.queries.list(user, schoolId, new Filters(q, gradeLevelId, subjectId, categoryId, resourceType, languageCode,
				objectiveId, mine, status, cursor, limit));
	}

	@PostMapping("/resources")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createLibraryResource",
			summary = "Add a resource as a DRAFT (school staff and library managers). A file (mediaId of a READY LIBRARY upload in this school's context, never used by another resource) or a link (http or https), not both; VIDEO and LINK resources are links only (no hosted video). 422 library.title_invalid / resource_type_invalid / license_invalid / url_invalid / content_conflict / link_only_type / media_kind_invalid / type_mismatch / download_not_allowed / download_needs_file / grade_level_invalid / subject_invalid / category_invalid / language_invalid; 403 library.owner_type_denied; 409 library.media_in_use and media.scan_pending / media.quarantined")
	public ResourceView create(@PathVariable UUID schoolId, @RequestBody ResourceRequest request) {
		return this.resources.create(CurrentUser.require(), schoolId, request);
	}

	@GetMapping("/resources/{resourceId}")
	@Operation(operationId = "getLibraryResource",
			summary = "One resource with its curriculum objectives and what the caller may do with it; 404 library.resource_not_found for anything the caller may not read, whatever the reason")
	public ResourceView get(@PathVariable UUID schoolId, @PathVariable UUID resourceId) {
		CurrentUser user = CurrentUser.require();
		this.access.requireMember(user, schoolId);
		return this.queries.get(user, schoolId, resourceId);
	}

	@PatchMapping("/resources/{resourceId}")
	@Operation(operationId = "updateLibraryResource",
			summary = "Change a resource (its creator while still staff, or a manager). A new file, link or licence of a published resource needs rightsConfirmed true again (422 library.rights_required); a downloadable flag needs an open licence and a file. 409 library.version_conflict (expectedVersion), library.held_by_moderation; 403 library.edit_denied")
	public ResourceView update(@PathVariable UUID schoolId, @PathVariable UUID resourceId, @RequestBody ResourceUpdate request) {
		return this.resources.update(CurrentUser.require(), schoolId, resourceId, request);
	}

	@DeleteMapping("/resources/{resourceId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "deleteLibraryResource",
			summary = "Delete a resource with its file and objectives; when a moderation case concerns it the file and objectives are kept as evidence")
	public void delete(@PathVariable UUID schoolId, @PathVariable UUID resourceId) {
		this.resources.delete(CurrentUser.require(), schoolId, resourceId);
	}

	@PostMapping("/resources/{resourceId}/publish")
	@Operation(operationId = "publishLibraryResource",
			summary = "Publish a DRAFT or ARCHIVED resource to the audience of its access rules (none: only the owner and managers). Needs a file or link, a known licence and the rights attestation (rightsConfirmed true here or earlier), a READY file, and for an audio file a downloadable licence. 422 library.content_required / license_required / rights_required / audio_needs_download / public_needs_open_license; 409 library.status_conflict / file_not_ready")
	public ResourceView publish(@PathVariable UUID schoolId, @PathVariable UUID resourceId,
			@RequestBody(required = false) PublishRequest request) {
		return this.resources.publish(CurrentUser.require(), schoolId, resourceId, (request == null) ? null : request.rightsConfirmed());
	}

	@PostMapping("/resources/{resourceId}/unpublish")
	@Operation(operationId = "unpublishLibraryResource", summary = "Take a published resource back to DRAFT (409 library.status_conflict otherwise)")
	public ResourceView unpublish(@PathVariable UUID schoolId, @PathVariable UUID resourceId) {
		return this.resources.unpublish(CurrentUser.require(), schoolId, resourceId);
	}

	@PostMapping("/resources/{resourceId}/archive")
	@Operation(operationId = "archiveLibraryResource", summary = "Archive a resource: nobody but the owner and managers sees it; publish it again later")
	public ResourceView archive(@PathVariable UUID schoolId, @PathVariable UUID resourceId) {
		return this.resources.archive(CurrentUser.require(), schoolId, resourceId);
	}

	@PostMapping("/resources/{resourceId}/takedown")
	@Operation(operationId = "takeDownLibraryResource",
			summary = "A library manager takes a resource down with a reason (copyright, a complaint, a mistake): hidden from every audience, kept for its owner and managers (school.library.manage). 422 library.reason_required; 409 library.status_conflict")
	public ResourceView takeDown(@PathVariable UUID schoolId, @PathVariable UUID resourceId, @RequestBody TakedownRequest request) {
		return this.resources.takeDown(CurrentUser.require(), schoolId, resourceId, request);
	}

	@PostMapping("/resources/{resourceId}/reinstate")
	@Operation(operationId = "reinstateLibraryResource",
			summary = "A library manager lifts a takedown: the resource is PUBLISHED again (DRAFT when it was never published). 409 library.status_conflict")
	public ResourceView reinstate(@PathVariable UUID schoolId, @PathVariable UUID resourceId) {
		return this.resources.reinstate(CurrentUser.require(), schoolId, resourceId);
	}

	@GetMapping("/resources/{resourceId}/access")
	@Operation(operationId = "getLibraryResourceAccess",
			summary = "The access rules of a resource (its creator and managers only; 403 library.edit_denied for other readers)")
	public List<RuleView> access(@PathVariable UUID schoolId, @PathVariable UUID resourceId) {
		return this.resources.accessOf(CurrentUser.require(), schoolId, resourceId);
	}

	@PutMapping("/resources/{resourceId}/access")
	@Operation(operationId = "setLibraryResourceAccess",
			summary = "Replace the access rules (PUBLIC, SCHOOL, GRADE_LEVEL, CLASS, USER, each with audience roles STUDENT, TEACHER, GUARDIAN). Staff share with the classes they teach and those classes' grades; managers also with the school, the public and people. Any matching rule grants access; no rules means only the owner and managers. 403 library.audience_denied / access_managed; 422 library.rule_invalid / too_many_rules / audience_role_invalid / public_needs_open_license")
	public List<RuleView> setAccess(@PathVariable UUID schoolId, @PathVariable UUID resourceId, @RequestBody AccessRequest request) {
		return this.resources.setAccess(CurrentUser.require(), schoolId, resourceId, request);
	}

	@GetMapping("/resources/{resourceId}/objectives")
	@Operation(operationId = "getLibraryResourceObjectives",
			summary = "The curriculum objectives of a resource the caller may read (empty while the school has the curriculum off)")
	public List<ObjectiveTag> objectives(@PathVariable UUID schoolId, @PathVariable UUID resourceId) {
		return this.resources.objectives(CurrentUser.require(), schoolId, resourceId);
	}

	@PutMapping("/resources/{resourceId}/objectives")
	@Operation(operationId = "setLibraryResourceObjectives",
			summary = "Make the resource's curriculum objectives exactly these (its creator and managers; at most 50). 403 curriculum.tag_denied / curriculum.feature_disabled; 422 curriculum.objective_unavailable")
	public List<ObjectiveTag> setObjectives(@PathVariable UUID schoolId, @PathVariable UUID resourceId, @RequestBody ObjectivesRequest request) {
		return this.resources.setObjectives(CurrentUser.require(), schoolId, resourceId, request);
	}

}
