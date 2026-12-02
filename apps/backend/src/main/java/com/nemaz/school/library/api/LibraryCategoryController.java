package com.nemaz.school.library.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.library.application.LibraryCategoryService;
import com.nemaz.school.library.application.LibraryModels.CategoryRequest;
import com.nemaz.school.library.application.LibraryModels.CategoryView;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The school's resource categories: members read, {@code school.library.manage} writes. */
@RestController
@RequestMapping("/api/v1/schools/{schoolId}/library/categories")
@Tag(name = "library")
public class LibraryCategoryController {

	private final LibraryCategoryService categories;

	LibraryCategoryController(LibraryCategoryService categories) {
		this.categories = categories;
	}

	@GetMapping
	@Operation(operationId = "listLibraryCategories", summary = "The school's categories as a flat list (parentId makes the tree), by sort order")
	public List<CategoryView> list(@PathVariable UUID schoolId) {
		return this.categories.list(CurrentUser.require(), schoolId);
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	@Operation(operationId = "createLibraryCategory",
			summary = "Add a category (school.library.manage): a name in at least one language, an optional parent. 422 library.category_name_invalid / category_parent_invalid / too_many_categories")
	public CategoryView create(@PathVariable UUID schoolId, @RequestBody CategoryRequest request) {
		return this.categories.create(CurrentUser.require(), schoolId, request);
	}

	@PatchMapping("/{categoryId}")
	@Operation(operationId = "updateLibraryCategory", summary = "Rename, move or reorder a category (school.library.manage); a field left out stays")
	public CategoryView update(@PathVariable UUID schoolId, @PathVariable UUID categoryId, @RequestBody CategoryRequest request) {
		return this.categories.update(CurrentUser.require(), schoolId, categoryId, request);
	}

	@DeleteMapping("/{categoryId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "deleteLibraryCategory",
			summary = "Delete a category nothing uses (school.library.manage); 409 library.category_in_use while resources or sub-categories use it")
	public void delete(@PathVariable UUID schoolId, @PathVariable UUID categoryId) {
		this.categories.delete(CurrentUser.require(), schoolId, categoryId);
	}

}
