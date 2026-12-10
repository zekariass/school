package com.nemaz.school.tutoring.api;

import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.tutoring.application.LearnerModels.LearnerCreateRequest;
import com.nemaz.school.tutoring.application.LearnerModels.LearnerList;
import com.nemaz.school.tutoring.application.LearnerModels.LearnerUpdateRequest;
import com.nemaz.school.tutoring.application.LearnerModels.LearnerView;
import com.nemaz.school.tutoring.application.LearnerService;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The learners of a booking adult (M44). Verified adults only: a student's or managed account gets 404 {@code tutoring.not_found},
 * an adult who is not verified 403 {@code tutoring.not_available}, a country where the marketplace is off 403 {@code tutoring.disabled}.
 * Everything is the caller's own; another adult's learner is 404 {@code tutoring.learner_not_found}.
 */
@RestController
@RequestMapping("/api/v1/tutoring/learners")
@Tag(name = "tutoring")
public class TutoringLearnerController {

	private final LearnerService learners;

	TutoringLearnerController(LearnerService learners) {
		this.learners = learners;
	}

	@GetMapping
	@Operation(operationId = "listTutoringLearners", summary = """
			The caller's learners: themself (SELF), the children they are linked to (LINKED, read live through the guardian link: a child whose \\
			link is no longer active is not listed) and the children they added (OWN). First name, age and grade only""")
	public LearnerList list() {
		return this.learners.list(CurrentUser.require());
	}

	@PostMapping
	@Idempotent
	@ResponseStatus(HttpStatus.CREATED)
	@Operation(operationId = "createTutoringLearner", summary = """
			Add a learner: SELF, LINKED (studentId of a child the caller holds an active link to) or OWN (first name of at most 40 characters, \\
			month and year of birth, optional grade level offered in the caller's country). At most 10. 400 tutoring.learner_invalid, 404 \\
			tutoring.learner_not_found, 409 tutoring.learner_exists (also the same first name and month of birth again) / tutoring.learner_limit. Idempotent by Idempotency-Key. \
			**A LINKED learner is answered with ids only** (id, kind, studentId, minor: no name, grade or age, because the answer is kept for 24 hours \
			by the idempotency store); read it with GET for the rest""")
	public LearnerView create(@Valid @RequestBody LearnerCreateRequest request) {
		return this.learners.create(CurrentUser.require(), request);
	}

	@GetMapping("/{learnerId}")
	@Operation(operationId = "getTutoringLearner", summary = "One of the caller's learners. 404 tutoring.learner_not_found for anybody else's, and for a linked child whose link is no longer active")
	public LearnerView get(@PathVariable UUID learnerId) {
		return this.learners.get(CurrentUser.require(), learnerId);
	}

	@PatchMapping("/{learnerId}")
	@Operation(operationId = "updateTutoringLearner", summary = "Change a child the caller added (OWN); a linked child and the adult themself are not edited here (400 tutoring.learner_not_editable). Absent fields stay")
	public LearnerView update(@PathVariable UUID learnerId, @Valid @RequestBody LearnerUpdateRequest request) {
		return this.learners.update(CurrentUser.require(), learnerId, request);
	}

	@DeleteMapping("/{learnerId}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	@Operation(operationId = "deleteTutoringLearner", summary = "Delete a learner; 409 tutoring.learner_has_bookings while the learner is part of a lesson that has not happened")
	public void delete(@PathVariable UUID learnerId) {
		this.learners.delete(CurrentUser.require(), learnerId);
	}

}
