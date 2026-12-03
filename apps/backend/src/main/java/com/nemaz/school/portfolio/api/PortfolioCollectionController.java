package com.nemaz.school.portfolio.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.portfolio.application.PortfolioCollectionQueries;
import com.nemaz.school.portfolio.application.PortfolioCollectionService;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioCollectionRequest;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioCollectionUpdateRequest;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioCollectionView;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioHistoryEntry;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioNoteRequest;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioReviewRequest;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioStatus;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Collections (rule book P10): a student's curated set of their own items, approved by a teacher before the family sees it. Every
 * endpoint answers 403 {@code portfolio.full_disabled} while the school has not been given the full portfolio
 * ({@code portfolio.full.enabled}), after the 404 for callers who cannot see the school.
 */
@RestController
@Tag(name = "portfolio")
public class PortfolioCollectionController {

	private static final String SCHOOL = "/api/v1/schools/{schoolId}";

	private static final String BASE = SCHOOL + "/portfolio/collections";

	private final PortfolioCollectionService collections;

	private final PortfolioCollectionQueries queries;

	PortfolioCollectionController(PortfolioCollectionService collections, PortfolioCollectionQueries queries) {
		this.collections = collections;
		this.queries = queries;
	}

	@PostMapping(BASE)
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createPortfolioCollection",
			summary = "A student creates a collection (a term, a project, a learning goal) of their own items, as a DRAFT. Only an ACTIVE student of the school while portfolio.student_create.enabled (403 portfolio.student_only / portfolio.student_create_disabled) and the full portfolio is on (403 portfolio.full_disabled). visibility STUDENT_TEACHER or GUARDIANS (400 portfolio.collection_visibility_invalid for wider). At most 50 items, all the student's own (400 portfolio.collection_item_invalid). 429 portfolio.rate_limited")
	public PortfolioCollectionView create(@PathVariable UUID schoolId, @Valid @RequestBody PortfolioCollectionRequest request) {
		return this.collections.create(CurrentUser.require(), schoolId, request);
	}

	@GetMapping(BASE + "/{collectionId}")
	@Operation(operationId = "getPortfolioCollection",
			summary = "One collection as the caller may see it: its student in every status, its reviewers in every status but DRAFT, the student's own guardians (live link) only while it is APPROVED and guardian-visible. Nobody else: 404 portfolio.collection_not_found. items are only the items the caller may see through the item's own rules (consent withholding included); itemCount counts only those")
	public PortfolioCollectionView get(@PathVariable UUID schoolId, @PathVariable UUID collectionId) {
		return this.queries.get(CurrentUser.require(), schoolId, collectionId);
	}

	@PatchMapping(BASE + "/{collectionId}")
	@Operation(operationId = "updatePortfolioCollection",
			summary = "Edits a DRAFT or CHANGES_REQUESTED collection (its student only; 409 portfolio.invalid_state otherwise, reopen an APPROVED one first). itemIds replaces the items")
	public PortfolioCollectionView update(@PathVariable UUID schoolId, @PathVariable UUID collectionId,
			@Valid @RequestBody PortfolioCollectionUpdateRequest request) {
		return this.collections.update(CurrentUser.require(), schoolId, collectionId, request);
	}

	@DeleteMapping(BASE + "/{collectionId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "deletePortfolioCollection",
			summary = "Deletes a collection (soft; its text is erased, its items are dropped from it, the history stays): the student's own DRAFT, SUBMITTED or CHANGES_REQUESTED one, or any non-draft one by a reviewer. The items themselves are never touched. 403 portfolio.delete_not_allowed for the others")
	public void delete(@PathVariable UUID schoolId, @PathVariable UUID collectionId) {
		this.collections.delete(CurrentUser.require(), schoolId, collectionId);
	}

	@PostMapping(BASE + "/{collectionId}/submit")
	@Operation(operationId = "submitPortfolioCollection",
			summary = "Sends a DRAFT collection, or a CHANGES_REQUESTED one again, to the teachers for approval (its student). At least one item (400 portfolio.collection_items_required). Appends a SUBMITTED row to the history; the reviewing teachers are told. 409 portfolio.invalid_state")
	public PortfolioCollectionView submit(@PathVariable UUID schoolId, @PathVariable UUID collectionId) {
		return this.collections.submit(CurrentUser.require(), schoolId, collectionId);
	}

	@PostMapping(BASE + "/{collectionId}/review")
	@Operation(operationId = "reviewPortfolioCollection",
			summary = "Decides on a SUBMITTED collection (its reviewers: the class's LEAD and CO_TEACHERs, its SUBJECT_TEACHER when the subject matches, class managers, holders of school.portfolios.review): APPROVE, REQUEST_CHANGES or REJECT (a note is required). May lower the audience, never raise it. 403 portfolio.review_not_allowed, 409 portfolio.invalid_state")
	public PortfolioCollectionView review(@PathVariable UUID schoolId, @PathVariable UUID collectionId,
			@Valid @RequestBody PortfolioReviewRequest request) {
		return this.collections.review(CurrentUser.require(), schoolId, collectionId, request);
	}

	@PostMapping(BASE + "/{collectionId}/reopen")
	@Operation(operationId = "reopenPortfolioCollection",
			summary = "Takes an APPROVED collection back to DRAFT so that its student can change it; it leaves the family's view until a teacher approves it again")
	public PortfolioCollectionView reopen(@PathVariable UUID schoolId, @PathVariable UUID collectionId) {
		return this.collections.reopen(CurrentUser.require(), schoolId, collectionId);
	}

	@PostMapping(BASE + "/{collectionId}/archive")
	@Operation(operationId = "archivePortfolioCollection", summary = "Archives an APPROVED collection (its student or a reviewer): hidden from the family")
	public PortfolioCollectionView archive(@PathVariable UUID schoolId, @PathVariable UUID collectionId,
			@Valid @RequestBody(required = false) PortfolioNoteRequest request) {
		return this.collections.archive(CurrentUser.require(), schoolId, collectionId, (request != null) ? request.note() : null);
	}

	@PostMapping(BASE + "/{collectionId}/unarchive")
	@Operation(operationId = "unarchivePortfolioCollection", summary = "Brings an ARCHIVED collection back to APPROVED (reviewers only)")
	public PortfolioCollectionView unarchive(@PathVariable UUID schoolId, @PathVariable UUID collectionId,
			@Valid @RequestBody(required = false) PortfolioNoteRequest request) {
		return this.collections.unarchive(CurrentUser.require(), schoolId, collectionId, (request != null) ? request.note() : null);
	}

	@GetMapping(BASE + "/{collectionId}/history")
	@Operation(operationId = "getPortfolioCollectionHistory",
			summary = "The status history (append-only), oldest first, with the reviewers' notes. For the student and the reviewers only (403 portfolio.history_not_allowed for the others who see the collection)")
	public List<PortfolioHistoryEntry> history(@PathVariable UUID schoolId, @PathVariable UUID collectionId) {
		return this.queries.history(CurrentUser.require(), schoolId, collectionId);
	}

	@GetMapping(SCHOOL + "/students/{studentId}/portfolio/collections")
	@Operation(operationId = "listStudentPortfolioCollections",
			summary = "A student's collections, newest first, without their items (open one for those): for the student, their own guardians (live link; APPROVED and guardian-visible ones only), their teachers, class managers and holders of school.portfolios.review; 404 student.not_found for everybody else. Optional status filter")
	public CursorPage<PortfolioCollectionView> ofStudent(@PathVariable UUID schoolId, @PathVariable UUID studentId,
			@RequestParam(required = false) PortfolioStatus status, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return this.queries.ofStudent(CurrentUser.require(), schoolId, studentId, status, cursor, limit);
	}

	@GetMapping(SCHOOL + "/classes/{classId}/portfolio/collections/review-queue")
	@Operation(operationId = "listPortfolioCollectionReviewQueue",
			summary = "SUBMITTED collections of the class, oldest first (the submission time), for its reviewers only. 403 portfolio.review_not_allowed for other people who see the class, 404 for those who cannot")
	public CursorPage<PortfolioCollectionView> reviewQueue(@PathVariable UUID schoolId, @PathVariable UUID classId,
			@RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
		return this.queries.reviewQueue(CurrentUser.require(), schoolId, classId, cursor, limit);
	}

}
