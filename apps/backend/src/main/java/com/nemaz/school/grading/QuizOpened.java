package com.nemaz.school.grading;

import java.util.UUID;

/**
 * A teacher opened a quiz to its class. Published in the opening transaction, ids only (never a title or a question). Not
 * published when a quiz is given as an exam sitting (M42): the sitting's code and time are the teacher's to announce.
 */
public record QuizOpened(UUID schoolId, UUID classId, UUID quizId) {
}
