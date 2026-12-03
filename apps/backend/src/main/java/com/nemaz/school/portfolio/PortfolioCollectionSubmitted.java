package com.nemaz.school.portfolio;

import java.util.UUID;

/** A collection was submitted (or resubmitted) for a teacher's approval. Published in that transaction; ids only, never the collection's text. */
public record PortfolioCollectionSubmitted(UUID collectionId, UUID schoolId, UUID approvalId) {
}
