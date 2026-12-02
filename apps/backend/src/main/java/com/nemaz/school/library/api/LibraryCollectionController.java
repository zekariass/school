package com.nemaz.school.library.api;

import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.library.application.LibraryCollectionService;
import com.nemaz.school.library.application.LibraryModels.CollectionDetail;
import com.nemaz.school.library.application.LibraryModels.CollectionItemsRequest;
import com.nemaz.school.library.application.LibraryModels.CollectionRequest;
import com.nemaz.school.library.application.LibraryModels.CollectionView;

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
 * Collections of library resources. A collection never widens access: whoever opens it sees only the resources the library's one
 * predicate lets them read.
 */
@RestController
@RequestMapping("/api/v1/schools/{schoolId}/library/collections")
@Tag(name = "library")
public class LibraryCollectionController {

	private final LibraryCollectionService collections;

	LibraryCollectionController(LibraryCollectionService collections) {
		this.collections = collections;
	}

	@GetMapping
	@Operation(operationId = "listLibraryCollections",
			summary = "The caller's own collections and the school-visible ones, newest first, keyset paged; resourceCount counts only what the caller can read")
	public CursorPage<CollectionView> list(@PathVariable UUID schoolId, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return this.collections.list(CurrentUser.require(), schoolId, cursor, limit);
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createLibraryCollection", summary = "Create a collection (school staff and library managers), PRIVATE by default")
	public CollectionView create(@PathVariable UUID schoolId, @RequestBody CollectionRequest request) {
		return this.collections.create(CurrentUser.require(), schoolId, request);
	}

	@GetMapping("/{collectionId}")
	@Operation(operationId = "getLibraryCollection",
			summary = "A collection with its resources in order: only those the caller can read; 404 library.collection_not_found for somebody else's private collection")
	public CollectionDetail get(@PathVariable UUID schoolId, @PathVariable UUID collectionId) {
		return this.collections.get(CurrentUser.require(), schoolId, collectionId);
	}

	@PatchMapping("/{collectionId}")
	@Operation(operationId = "updateLibraryCollection", summary = "Rename or change the visibility of one's own collection; a field left out stays")
	public CollectionView update(@PathVariable UUID schoolId, @PathVariable UUID collectionId, @RequestBody CollectionRequest request) {
		return this.collections.update(CurrentUser.require(), schoolId, collectionId, request);
	}

	@DeleteMapping("/{collectionId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "deleteLibraryCollection", summary = "Delete one's own collection (a library manager may also delete a school-visible one); the resources stay")
	public void delete(@PathVariable UUID schoolId, @PathVariable UUID collectionId) {
		this.collections.delete(CurrentUser.require(), schoolId, collectionId);
	}

	@PutMapping("/{collectionId}/items")
	@Operation(operationId = "setLibraryCollectionItems",
			summary = "Make the collection's resources exactly these, in this order (at most 200; each one the owner can read in this school). 422 library.item_invalid / too_many_items")
	public CollectionDetail setItems(@PathVariable UUID schoolId, @PathVariable UUID collectionId, @RequestBody CollectionItemsRequest request) {
		return this.collections.setItems(CurrentUser.require(), schoolId, collectionId, request);
	}

}
