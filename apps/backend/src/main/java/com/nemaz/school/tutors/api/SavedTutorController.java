package com.nemaz.school.tutors.api;

import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.tutors.application.SavedTutorService;
import com.nemaz.school.tutors.application.TutorDirectoryModels.DirectoryCard;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The tutors a family saved (M44). The audience of the directory: a verified adult of the tutor's country; a student's or managed
 * account gets 404 {@code tutor.directory_not_found}, an adult who is not verified 403, a country where the directory is off 403
 * {@code tutor.directory_disabled}. The list holds only the tutors who are visible now.
 */
@RestController
@RequestMapping("/api/v1/tutoring/saved-tutors")
@Tag(name = "tutoring")
public class SavedTutorController {

	private final SavedTutorService saved;

	SavedTutorController(SavedTutorService saved) {
		this.saved = saved;
	}

	@GetMapping
	@Operation(operationId = "listSavedTutors", summary = """
			The caller's saved tutors that are in the directory now, most recently saved first, as directory cards (a tutor who stops being \
			visible drops out and comes back when visible again). Works for the owner after they lose verification (the rows are theirs; a student has none: 404). Keyset paging, at most 20 a page, no total""")
	public CursorPage<DirectoryCard> list(@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.saved.list(CurrentUser.require(), cursor, limit);
	}

	@PutMapping("/{tutorId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "saveTutor", summary = "Save a tutor who is in the directory (idempotent). 404 tutor.directory_not_found, 409 tutoring.saved_limit (at most 200)")
	public void save(@PathVariable UUID tutorId) {
		this.saved.save(CurrentUser.require(), tutorId);
	}

	@DeleteMapping("/{tutorId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "unsaveTutor", summary = "Remove a saved tutor (idempotent; works for a tutor who is no longer in the directory and for a person who lost verification)")
	public void unsave(@PathVariable UUID tutorId) {
		this.saved.unsave(CurrentUser.require(), tutorId);
	}

}
