**As built: two extras, the "quiz given" notice and the attempt named by the phone's exam screens (branch `extras/quiz-notice-phone-attempt`).** No migration beyond the repeatable notification-type seed, no API or dependency change.

## Quiz given

- `POST .../quizzes/{quizId}/open` publishes `grading.QuizOpened` (ids only). `GradingNotifications` sends `QUIZ_GIVEN` (LEARNING, in-app and push, deferred in quiet hours, can be switched off) once per quiz and person, to the students ACTIVE in the class and the school, with the school's name only. `data.path` is `/quizzes`.
- Nothing for an exam sitting (scheduling does not publish the event, and the listener skips a quiz with a sitting) or for a quiz already over.
- **Guardians are not told:** the family read rules show a guardian a quiz only once its marks are published, which `RESULTS_PUBLISHED` already announces.
- Web opens `/quizzes`; the phone opens a student's `/quizzes/mine` in the named school, anybody else stays home. A student who joins the class later is not told.
- The Amharic texts need a native speaker.

## Phone exams

- A take-back, save, hand-in and signals send `attemptId`, as on the web; a start from the introduction sends none.
- 409 `exam.attempt_changed`, 404 `exam.attempt_not_found`, or a page or session of another attempt ends the run: nothing more is sent, the paper is dropped, the device key is kept, and a closing note says why.
- Not checked on a device or simulator.
