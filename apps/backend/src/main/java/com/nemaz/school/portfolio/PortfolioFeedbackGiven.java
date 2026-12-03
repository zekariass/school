package com.nemaz.school.portfolio;

import java.util.UUID;

/** A reviewing teacher gave formal feedback on an item. Published in that transaction; ids only, never the feedback or the rubric. */
public record PortfolioFeedbackGiven(UUID feedbackId, UUID itemId, UUID schoolId, UUID authorId) {
}
