package com.nemaz.school.portfolio.application;

import java.util.Optional;

import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioStatus;
import com.nemaz.school.portfolio.application.PortfolioWorkflow.Move;

/**
 * The status state machine of a collection (rule book P10), in the style of {@link PortfolioWorkflow}: the moves of an item
 * (submit, approve, request changes, reject, archive, unarchive) are the same and are answered by it; a collection adds one move,
 * <b>reopen</b>, because its approval covers the title, the description and the choice of items: a student who wants to change an
 * APPROVED collection takes it back to DRAFT (it leaves the guardians' view until a teacher approves it again).
 * <pre>
 * DRAFT --submit--> SUBMITTED --approve--> APPROVED --archive--> ARCHIVED --unarchive--> APPROVED
 * CHANGES_REQUESTED --submit--> SUBMITTED;  SUBMITTED --request changes--> CHANGES_REQUESTED;  SUBMITTED --reject--> REJECTED (end)
 * APPROVED --reopen--> DRAFT
 * </pre>
 * Who may make a move is {@link PortfolioCollectionService}'s business; this class only says whether the move exists.
 */
public final class PortfolioCollectionWorkflow {

	/** The moves of a collection: those of an item, and REOPEN. */
	public enum CollectionMove {

		SUBMIT, APPROVE, REQUEST_CHANGES, REJECT, ARCHIVE, UNARCHIVE, REOPEN

	}

	private PortfolioCollectionWorkflow() {
	}

	/** The status {@code move} leads to from {@code from}, empty when the move is not legal there. */
	public static Optional<PortfolioStatus> next(PortfolioStatus from, CollectionMove move) {
		return switch (move) {
			case SUBMIT -> PortfolioWorkflow.next(from, Move.SUBMIT);
			case APPROVE -> PortfolioWorkflow.next(from, Move.APPROVE);
			case REQUEST_CHANGES -> PortfolioWorkflow.next(from, Move.REQUEST_CHANGES);
			case REJECT -> PortfolioWorkflow.next(from, Move.REJECT);
			case ARCHIVE -> PortfolioWorkflow.next(from, Move.ARCHIVE);
			case UNARCHIVE -> PortfolioWorkflow.next(from, Move.UNARCHIVE);
			case REOPEN -> (from == PortfolioStatus.APPROVED) ? Optional.of(PortfolioStatus.DRAFT) : Optional.empty();
		};
	}

	/** The target of a move that must be legal; 409 {@code portfolio.invalid_state} otherwise. */
	static PortfolioStatus require(PortfolioStatus from, CollectionMove move) {
		return next(from, move).orElseThrow(() -> com.nemaz.school.common.error.ApiException.conflict("portfolio.invalid_state"));
	}

}
