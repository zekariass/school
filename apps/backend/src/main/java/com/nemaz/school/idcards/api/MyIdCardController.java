package com.nemaz.school.idcards.api;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.idcards.application.IdCardModels.IdCardView;
import com.nemaz.school.idcards.application.IdCardService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * The cards a student or a staff member holds, and the cards of a guardian's child (M35): read-only, never the QR (it exists only
 * in the answer of the issue), only for schools that have the feature {@code idcards}.
 */
@RestController
@Tag(name = "id-cards")
public class MyIdCardController {

	private final IdCardService cards;

	MyIdCardController(IdCardService cards) {
		this.cards = cards;
	}

	@GetMapping("/api/v1/me/id-cards")
	@Operation(operationId = "listMyIdCards",
			summary = "The caller's own cards (as a student or as a staff member), newest first, with their state: ACTIVE, EXPIRED, REPLACED or REVOKED. Never the QR")
	public List<IdCardView> mine() {
		return this.cards.mine(CurrentUser.require());
	}

	@GetMapping("/api/v1/me/children/{studentId}/id-cards")
	@Operation(operationId = "listChildIdCards",
			summary = "The cards of the guardian's own child (an ACTIVE, not custody-restricted link): never the QR. 404 student.not_found for anybody else, whatever the child's id")
	public List<IdCardView> ofChild(@PathVariable UUID studentId) {
		return this.cards.ofChild(CurrentUser.require(), studentId);
	}

}
