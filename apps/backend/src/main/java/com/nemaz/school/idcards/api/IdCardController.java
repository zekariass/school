package com.nemaz.school.idcards.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.pagination.CursorPage;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.idcards.application.IdCardModels.IdCardSheet;
import com.nemaz.school.idcards.application.IdCardModels.IdCardSheetRequest;
import com.nemaz.school.idcards.application.IdCardModels.IdCardView;
import com.nemaz.school.idcards.application.IdCardModels.IssueIdCardRequest;
import com.nemaz.school.idcards.application.IdCardModels.IssuedIdCard;
import com.nemaz.school.idcards.application.IdCardModels.IdCardPrintedRequest;
import com.nemaz.school.idcards.application.IdCardModels.IdCardPrintedResult;
import com.nemaz.school.idcards.application.IdCardModels.ReissueIdCardRequest;
import com.nemaz.school.idcards.application.IdCardModels.RevokeIdCardRequest;
import com.nemaz.school.idcards.application.IdCardModels.SetIdCardPhotoRequest;
import com.nemaz.school.idcards.application.IdCardModels.SubjectType;
import com.nemaz.school.idcards.application.IdCardService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The ID cards of students and staff (M35). The QR of a new card is in the answer of the issue (or of the batch) only, with
 * {@code Cache-Control: no-store}; these calls are deliberately <b>not</b> {@code @Idempotent} (the idempotency store would keep
 * the answer, token included, for 24 hours): never send an {@code Idempotency-Key}. Students are addressed by UUID, never by
 * student number. All of it needs {@code school.idcards.manage} and the feature {@code idcards}; the student and the guardians
 * read their own cards through {@code /me}.
 */
@RestController
@Tag(name = "id-cards")
public class IdCardController {

	private static final String SCHOOL = "/api/v1/schools/{schoolId}";

	private final IdCardService cards;

	IdCardController(IdCardService cards) {
		this.cards = cards;
	}

	// --- students -------------------------------------------------------------------------------

	@PostMapping(SCHOOL + "/students/{studentId}/id-cards")
	@Operation(operationId = "issueStudentIdCard",
			summary = "Issues the student's ID card: the template (default the newest active one), the photo (a READY ID_PHOTO media of this school, default the previous photo) and, when the template shows a QR, a new attendance credential whose token is qrPayload: a random 128-bit value, never the student number, in this answer ONLY (Cache-Control: no-store). 409 idcard.card_exists while the student has a live card (reissue instead), 409 idcard.person_not_active, 409 idcard.template_required. school.idcards.manage")
	public ResponseEntity<IssuedIdCard> issueStudent(@PathVariable UUID schoolId, @PathVariable UUID studentId,
			@Valid @RequestBody(required = false) IssueIdCardRequest r) {
		return noStore(HttpStatus.CREATED, this.cards.issueForStudent(CurrentUser.require(), schoolId, studentId, r));
	}

	@PostMapping(SCHOOL + "/students/{studentId}/id-cards/reissue")
	@Operation(operationId = "reissueStudentIdCard",
			summary = "Replaces the student's live card: it ends as REPLACED with the reason (LOST, DAMAGED, REPLACED by default, SUSPECTED_COPY, OTHER) together with its credential, and a new card is issued, in one transaction (qrPayload once, no-store). Same access as issuing")
	public ResponseEntity<IssuedIdCard> reissueStudent(@PathVariable UUID schoolId, @PathVariable UUID studentId,
			@Valid @RequestBody(required = false) ReissueIdCardRequest r) {
		return noStore(HttpStatus.CREATED, this.cards.reissueForStudent(CurrentUser.require(), schoolId, studentId, r));
	}

	@PostMapping(SCHOOL + "/students/{studentId}/id-cards/revoke")
	@Operation(operationId = "revokeStudentIdCard",
			summary = "Revokes the student's live card and its credential with a reason: its next scan is refused (REJECTED_REVOKED) and logged. 404 idcard.card_not_found when there is none. school.idcards.manage")
	public IdCardView revokeStudent(@PathVariable UUID schoolId, @PathVariable UUID studentId, @Valid @RequestBody RevokeIdCardRequest r) {
		return this.cards.revokeForStudent(CurrentUser.require(), schoolId, studentId, r);
	}

	@GetMapping(SCHOOL + "/students/{studentId}/id-cards")
	@Operation(operationId = "listStudentIdCards",
			summary = "The student's cards, newest first (at most 20), never the QR. school.idcards.manage; the student and guardians use GET /me/id-cards and GET /me/children/{id}/id-cards")
	public List<IdCardView> listStudent(@PathVariable UUID schoolId, @PathVariable UUID studentId) {
		return this.cards.ofStudent(CurrentUser.require(), schoolId, studentId);
	}

	// --- staff ----------------------------------------------------------------------------------

	@PostMapping(SCHOOL + "/staff/{staffId}/id-cards")
	@Operation(operationId = "issueStaffIdCard",
			summary = "Issues a staff member's card (staffId is the school_staff id): same rules and answer as for a student. 409 idcard.person_not_active for staff who are not ACTIVE. school.idcards.manage")
	public ResponseEntity<IssuedIdCard> issueStaff(@PathVariable UUID schoolId, @PathVariable UUID staffId,
			@Valid @RequestBody(required = false) IssueIdCardRequest r) {
		return noStore(HttpStatus.CREATED, this.cards.issueForStaff(CurrentUser.require(), schoolId, staffId, r));
	}

	@PostMapping(SCHOOL + "/staff/{staffId}/id-cards/reissue")
	@Operation(operationId = "reissueStaffIdCard", summary = "Replaces a staff member's live card (see the student call). school.idcards.manage")
	public ResponseEntity<IssuedIdCard> reissueStaff(@PathVariable UUID schoolId, @PathVariable UUID staffId,
			@Valid @RequestBody(required = false) ReissueIdCardRequest r) {
		return noStore(HttpStatus.CREATED, this.cards.reissueForStaff(CurrentUser.require(), schoolId, staffId, r));
	}

	@PostMapping(SCHOOL + "/staff/{staffId}/id-cards/revoke")
	@Operation(operationId = "revokeStaffIdCard", summary = "Revokes a staff member's live card and its credential. school.idcards.manage")
	public IdCardView revokeStaff(@PathVariable UUID schoolId, @PathVariable UUID staffId, @Valid @RequestBody RevokeIdCardRequest r) {
		return this.cards.revokeForStaff(CurrentUser.require(), schoolId, staffId, r);
	}

	@GetMapping(SCHOOL + "/staff/{staffId}/id-cards")
	@Operation(operationId = "listStaffIdCards", summary = "A staff member's cards, newest first (at most 20), never the QR. school.idcards.manage")
	public List<IdCardView> listStaff(@PathVariable UUID schoolId, @PathVariable UUID staffId) {
		return this.cards.ofStaff(CurrentUser.require(), schoolId, staffId);
	}

	// --- the school -----------------------------------------------------------------------------

	@PostMapping(SCHOOL + "/id-cards/sheet")
	@Operation(operationId = "issueIdCardSheet",
			summary = "Cards for a batch (the web prints them; a server-made PDF is not built): every ACTIVE student of classId (studentIds narrows it, at most 500 in all) without a live card gets one; with replaceExisting the others get a new one and the old ends as REPLACED; without it they are listed as skipped (ALREADY_ISSUED). Every qrPayload is in this answer ONLY (Cache-Control: no-store). 409 idcard.student_not_in_class for a listed student who is not in the class. school.idcards.manage")
	public ResponseEntity<IdCardSheet> sheet(@PathVariable UUID schoolId, @Valid @RequestBody IdCardSheetRequest r) {
		return noStore(HttpStatus.OK, this.cards.sheet(CurrentUser.require(), schoolId, r));
	}

	@PostMapping(SCHOOL + "/id-cards/printed")
	@Operation(operationId = "markIdCardsPrinted",
			summary = "Notes that cards were printed (live cards without a printed time get one). school.idcards.manage")
	public IdCardPrintedResult printed(@PathVariable UUID schoolId, @Valid @RequestBody IdCardPrintedRequest r) {
		return this.cards.markPrinted(CurrentUser.require(), schoolId, r);
	}

	@GetMapping(SCHOOL + "/id-cards")
	@Operation(operationId = "listIdCards",
			summary = "The school's cards, newest first, keyset paged: subjectType (STUDENT, STAFF) and state (ACTIVE, EXPIRED, REPLACED, REVOKED). Never the QR. school.idcards.manage")
	public CursorPage<IdCardView> list(@PathVariable UUID schoolId, @RequestParam(required = false) SubjectType subjectType,
			@RequestParam(required = false) String state, @RequestParam(required = false) String cursor,
			@RequestParam(required = false) Integer limit) {
		return this.cards.list(CurrentUser.require(), schoolId, subjectType, state, cursor, limit);
	}

	@GetMapping(SCHOOL + "/id-cards/{cardId}")
	@Operation(operationId = "getIdCard", summary = "One card, never the QR. 404 idcard.card_not_found. school.idcards.manage")
	public IdCardView get(@PathVariable UUID schoolId, @PathVariable UUID cardId) {
		return this.cards.get(CurrentUser.require(), schoolId, cardId);
	}

	@PutMapping(SCHOOL + "/id-cards/{cardId}/photo")
	@Operation(operationId = "setIdCardPhoto",
			summary = "Sets (or, with mediaId null, removes) the photo of a live card without touching its QR: a READY media of purpose ID_PHOTO uploaded for this school. 409 idcard.card_not_active. school.idcards.manage")
	public IdCardView setPhoto(@PathVariable UUID schoolId, @PathVariable UUID cardId, @Valid @RequestBody SetIdCardPhotoRequest r) {
		return this.cards.setPhoto(CurrentUser.require(), schoolId, cardId, r);
	}

	private static <T> ResponseEntity<T> noStore(HttpStatus status, T body) {
		return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).header("Pragma", "no-cache").body(body);
	}

}
