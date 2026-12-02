package com.nemaz.school.portfolio;

import java.util.UUID;

/**
 * A collection was reviewed (APPROVED, CHANGES_REQUESTED or REJECTED). Published in that transaction; ids and the decision only,
 * never the collection's text or the reviewer's note.
 */
public record PortfolioCollectionReviewed(UUID collectionId, UUID schoolId, UUID studentId, UUID approvalId, String toStatus) {
}
