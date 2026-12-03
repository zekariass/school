package com.nemaz.school.grading;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * What an official document may print (M41, report cards and transcripts): <b>published</b> results only, one student at a time.
 * Nothing here is an access check: the caller has already decided who may prepare or read the document, and must never turn
 * these answers into a list of students ordered by anything.
 * <p>
 * <b>Rank (D26, D50).</b> A standing answers one student's own place in their class, computed by the grading module's rules
 * (competition ranking; the all-subjects rule of the school), <b>whatever the school's on-screen rank visibility is</b>, because
 * an owner decision prints the rank on the transcript even where it is hidden on screens (D50). A caller that prints a rank
 * must have such a decision; otherwise it asks {@link #familiesSeeRank} first.
 */
public interface PublishedResults {

	/** The student's published period results in the school, oldest first. */
	List<StudentPeriod> studentPeriods(UUID schoolId, UUID studentId);

	/** The student's published subject results of the given periods (every class of them). */
	List<SubjectResult> subjectResults(UUID schoolId, UUID studentId, Collection<UUID> academicPeriodIds);

	/** The students with a published period result in the class and period. */
	List<UUID> studentsWithResults(UUID schoolId, UUID classId, UUID academicPeriodId);

	/** The student's place in the class for one period; empty when the student does not qualify or has no published result. */
	Optional<Standing> periodStanding(UUID schoolId, UUID classId, UUID academicPeriodId, UUID studentId);

	/**
	 * The student's place in the class by the mean of their period averages over all of the given periods; only students who
	 * qualify in <b>every</b> one of them are ranked.
	 */
	Optional<Standing> combinedStanding(UUID schoolId, UUID classId, List<UUID> academicPeriodIds, UUID studentId);

	/** Whether the school lets students and guardians see their own rank on screens ({@code grading.rank.visibility} OWN). */
	boolean familiesSeeRank(UUID schoolId);

	/** One published period result of one class. {@code promotionDecision} is NONE, PROMOTED, REPEAT or CONDITIONAL. */
	record StudentPeriod(UUID classId, boolean homeroom, UUID academicYearId, UUID academicPeriodId, int periodSequence, BigDecimal totalScore,
			BigDecimal averageScore, String conductLabel, String promotionDecision, String homeroomComment, Instant publishedAt) {

		@Override
		public String toString() {
			return "StudentPeriod[period=" + this.academicPeriodId + "]";
		}

	}

	/** One published subject result; {@code score} is out of 100 (the teacher's override when there is one) and may be null. */
	record SubjectResult(UUID classId, UUID academicPeriodId, UUID subjectId, String subjectName, String subjectCode, BigDecimal score,
			String teacherComment) {

		@Override
		public String toString() {
			return "SubjectResult[period=" + this.academicPeriodId + ", subject=" + this.subjectId + "]";
		}

	}

	/** A competition rank (1, 2, 2, 4) and the number of students ranked. */
	record Standing(int rank, int size) {

		@Override
		public String toString() {
			return "Standing[redacted]";
		}

	}

}
