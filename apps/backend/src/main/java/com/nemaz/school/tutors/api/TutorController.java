package com.nemaz.school.tutors.api;

import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.tutors.application.TutorModels.AttachDocumentRequest;
import com.nemaz.school.tutors.application.TutorModels.Capabilities;
import com.nemaz.school.tutors.application.TutorModels.CreateProfileRequest;
import com.nemaz.school.tutors.application.TutorModels.LanguagesRequest;
import com.nemaz.school.tutors.application.TutorModels.ProfileView;
import com.nemaz.school.tutors.application.TutorModels.QualificationRequest;
import com.nemaz.school.tutors.application.TutorModels.QualificationUpdateRequest;
import com.nemaz.school.tutors.application.TutorModels.SubjectsRequest;
import com.nemaz.school.tutors.application.TutorModels.UpdateProfileRequest;
import com.nemaz.school.tutors.application.TutorModels.VerificationView;
import com.nemaz.school.tutors.application.TutorProfileService;
import com.nemaz.school.tutors.application.TutorTermsService;
import com.nemaz.school.tutors.application.TutorTermsService.AcceptRequest;
import com.nemaz.school.tutors.application.TutorTermsService.TermsView;
import com.nemaz.school.tutors.application.TutorVerificationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * A tutor's own onboarding (M25): profile, subjects, languages, qualifications, verification documents and the submission of the
 * listing. Everything is the caller's own ({@code /tutors/me}); an account without a profile, a student's included, gets 404
 * {@code tutor.profile_not_found}, and a country where the directory is off 403 {@code tutor.directory_disabled} (the
 * capabilities answer {@code enabled=false} instead). Nothing here reaches a student, a guardian or another tutor.
 */
@RestController
@RequestMapping("/api/v1/tutors")
@Tag(name = "tutors")
public class TutorController {

	private final TutorProfileService profiles;

	private final TutorVerificationService verification;

	private final TutorTermsService terms;

	TutorController(TutorProfileService profiles, TutorVerificationService verification, TutorTermsService terms) {
		this.profiles = profiles;
		this.verification = verification;
		this.terms = terms;
	}

	@GetMapping("/capabilities")
	@Operation(operationId = "getTutorCapabilities",
			summary = "Whether the tutor directory is on for the caller's country, whether the caller has a tutor profile and may create one. Always answers; enabled=false means: show nothing about tutors")
	public Capabilities capabilities() {
		return this.profiles.capabilities(CurrentUser.require());
	}

	@PostMapping("/me")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "createTutorProfile", summary = """
			Create the caller's tutor profile. Needs an adult account (a plain, active, phone-verified account that is not and never was a student) \
			and the declaration adultConfirmed=true. 403 tutor.directory_disabled / tutor.not_eligible, 400 tutor.country_not_available / \
			tutor.adult_confirmation_required, 409 tutor.profile_exists""")
	public ProfileView create(@Valid @RequestBody CreateProfileRequest request) {
		return this.profiles.create(CurrentUser.require(), request);
	}

	@GetMapping("/me")
	@Operation(operationId = "getMyTutorProfile", summary = "The caller's own tutor profile with its subjects, languages and qualifications. 404 tutor.profile_not_found")
	public ProfileView mine() {
		return this.profiles.get(CurrentUser.require());
	}

	@PatchMapping("/me")
	@Operation(operationId = "updateMyTutorProfile", summary = """
			Change headline, bio, years of experience, photo (an AVATAR upload of the caller) or, before a first submission, the country. A change \
			of headline, bio or photo sends a LISTED listing back to review. 409 tutor.country_locked""")
	public ProfileView update(@Valid @RequestBody UpdateProfileRequest request) {
		return this.profiles.update(CurrentUser.require(), request);
	}

	@PutMapping("/me/subjects")
	@Operation(operationId = "replaceMyTutorSubjects", summary = "Replace the list of subjects (at most 20, unique ignoring case). 400 tutor.subject_invalid")
	public ProfileView subjects(@Valid @RequestBody SubjectsRequest request) {
		return this.profiles.replaceSubjects(CurrentUser.require(), request);
	}

	@PutMapping("/me/languages")
	@Operation(operationId = "replaceMyTutorLanguages", summary = "Replace the list of languages (at most 10, enabled languages only). 400 tutor.language_invalid")
	public ProfileView languages(@Valid @RequestBody LanguagesRequest request) {
		return this.profiles.replaceLanguages(CurrentUser.require(), request);
	}

	@PostMapping("/me/qualifications")
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@Operation(operationId = "addMyTutorQualification", summary = """
			Add a qualification (at most 20), optionally with its document (a READY VERIFICATION_DOC upload of the caller). A verified tutor goes \
			back to review (returnedToReview in the answer). 409 tutor.qualification_limit / tutor.document_in_use""")
	public ProfileView addQualification(@Valid @RequestBody QualificationRequest request) {
		return this.profiles.addQualification(CurrentUser.require(), request);
	}

	@PatchMapping("/me/qualifications/{qualificationId}")
	@Operation(operationId = "updateMyTutorQualification", summary = "Change a qualification (absent fields stay); its review status returns to PENDING and a verified tutor goes back to review")
	public ProfileView updateQualification(@PathVariable UUID qualificationId, @Valid @RequestBody QualificationUpdateRequest request) {
		return this.profiles.updateQualification(CurrentUser.require(), qualificationId, request);
	}

	@DeleteMapping("/me/qualifications/{qualificationId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "deleteMyTutorQualification", summary = "Remove a qualification; a verified tutor goes back to review")
	public void deleteQualification(@PathVariable UUID qualificationId) {
		this.profiles.deleteQualification(CurrentUser.require(), qualificationId);
	}

	@GetMapping("/me/verification")
	@Operation(operationId = "getMyTutorVerification",
			summary = "The country's verification requirements with the caller's documents, the open (or last) request, its status and reason code, and what is left to do. Never the reviewer's notes or identity")
	public VerificationView verification() {
		return this.verification.view(CurrentUser.require());
	}

	@PutMapping("/me/verification/documents/{requirementCode}")
	@Operation(operationId = "attachMyTutorDocument", summary = """
			Put a document (a READY VERIFICATION_DOC upload of the caller, uploaded into the caller's own account context) into the open request for one \
			requirement; a replaced document goes back to PENDING. 409 tutor.request_locked while the request waits for review, \
			media.scan_pending / media.quarantined for a file that is not READY, tutor.document_in_use; 403 tutor.suspended""")
	public VerificationView attach(@PathVariable String requirementCode, @Valid @RequestBody AttachDocumentRequest request) {
		return this.verification.attach(CurrentUser.require(), requirementCode, request.mediaId());
	}

	@DeleteMapping("/me/verification/documents/{requirementCode}")
	@Operation(operationId = "detachMyTutorDocument", summary = "Take the document of one requirement out of the open request (draft or asked-for-more only). 404 tutor.document_not_found, 409 tutor.request_locked")
	public VerificationView detach(@PathVariable String requirementCode) {
		return this.verification.detach(CurrentUser.require(), requirementCode);
	}

	@PostMapping("/me/verification/submit")
	@Operation(operationId = "submitMyTutorVerification", summary = """
			Send the open request to the platform's reviewers. Every mandatory requirement needs its document and no document may still be rejected. \
			409 tutor.nothing_to_submit / tutor.documents_missing / tutor.documents_rejected; rate limited""")
	public VerificationView submit() {
		return this.verification.submit(CurrentUser.require());
	}

	@PostMapping("/me/listing/submit")
	@Operation(operationId = "submitMyTutorListing", summary = """
			Send the listing text and photo for review (verified tutors only, headline and bio filled, the tutor terms in force accepted). \
			409 tutor.not_verified / tutor.listing_incomplete / tutor.listing_already_submitted / tutor.listing_not_draft / \
			tutor.terms_not_accepted / tutor.terms_unavailable""")
	public ProfileView submitListing() {
		return this.profiles.submitListing(CurrentUser.require());
	}

	@GetMapping("/me/terms")
	@Operation(operationId = "getMyTutorTerms", summary = """
			The tutor terms of the tutor's country in force (DRAFT text pending legal review) and whether the tutor accepted them. The \
			platform does not run, supervise, guarantee or take payment for lessons. 404 tutor.profile_not_found, 409 tutor.terms_unavailable""")
	public TermsView myTerms() {
		return this.terms.view(CurrentUser.require());
	}

	@PostMapping("/me/terms/accept")
	@Operation(operationId = "acceptMyTutorTerms", summary = """
			Accept the tutor terms in force (the versionId the tutor was shown). Needed before the listing can be submitted and while the \
			tutor is contactable. Idempotent. 409 consent.version_outdated when it is not the version in force, 409 tutor.terms_unavailable""")
	public TermsView acceptTerms(@Valid @RequestBody AcceptRequest request) {
		return this.terms.accept(CurrentUser.require(), request.versionId());
	}

}
