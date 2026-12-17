package com.nemaz.school.timetable.application;

import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.timetable.application.GeneratorModels.PenaltyView;
import com.nemaz.school.timetable.application.GenerationProblems.GenerationFailure;
import com.nemaz.school.timetable.application.GenerationProblems.Loaded;
import com.nemaz.school.timetable.application.GenerationStore.Job;
import com.nemaz.school.timetable.application.GenerationStore.StoredSummary;
import com.nemaz.school.timetable.application.GenerationStore.StoredUnplaced;
import com.nemaz.school.timetable.domain.TimetableSolver;
import com.nemaz.school.timetable.domain.TimetableSolver.Options;
import com.nemaz.school.timetable.domain.TimetableSolver.Penalty;
import com.nemaz.school.timetable.domain.TimetableSolver.Result;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs one queued generation job (M38). The event listener calls it on a background thread; it takes the job's lease first (QUEUED to
 * RUNNING, a compare-and-set), so a repeated delivery does nothing. Every step is its own short transaction (the search itself holds
 * none), the search reports progress (which also renews the lease and reads the cancel request), and the result is written in one
 * transaction that re-checks that the draft is still a DRAFT and unchanged. Any failure ends the job as FAILED with a code; nothing
 * propagates, so the event is never redelivered because of a bad run.
 */
@Component
class GenerationRunner {

	private static final Logger log = LoggerFactory.getLogger(GenerationRunner.class);

	private final GenerationStore store;

	private final GenerationProblems problems;

	private final GeneratorProperties properties;

	private final AuditLog audit;

	private final TransactionTemplate each;

	GenerationRunner(GenerationStore store, GenerationProblems problems, GeneratorProperties properties, AuditLog audit,
			PlatformTransactionManager transactions) {
		this.store = store;
		this.problems = problems;
		this.properties = properties;
		this.audit = audit;
		this.each = new TransactionTemplate(transactions);
		this.each.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
	}

	private <T> T inTransaction(Supplier<T> work) {
		return this.each.execute((status) -> work.get());
	}

	void run(UUID jobId) {
		Job job = this.store.find(jobId).orElse(null);
		if (job == null || !inTransaction(() -> this.store.claim(jobId, this.properties.lease()))) {
			return;
		}
		try {
			Loaded loaded = inTransaction(() -> this.problems.load(job.schoolId(), job.versionId(), job.options()));
			long[] lastWrite = { System.nanoTime() };
			Options options = new Options(job.options().timeLimitSeconds() * 1_000L, job.options().seed(), 0, 0, System::nanoTime,
					(phase, percent) -> {
						long now = System.nanoTime();
						if (now - lastWrite[0] < this.properties.progressInterval().toNanos()) {
							return true;
						}
						lastWrite[0] = now;
						return !inTransaction(() -> this.store.progress(jobId, phase, percent, this.properties.lease()));
					});
			Result result = TimetableSolver.solve(loaded.problem(), options);
			if (result.cancelled() || inTransaction(() -> this.store.progress(jobId, "save", 99, this.properties.lease()))) {
				inTransaction(() -> this.store.cancelled(jobId));
				record(job, "timetable.generation.cancel", AuditOutcome.SUCCESS, null, 0);
				return;
			}
			StoredSummary summary = summary(loaded, result, job.options().seed());
			inTransaction(() -> {
				int written = this.problems.apply(job.schoolId(), job.versionId(), job.options(), loaded, result.placements());
				if (this.store.complete(jobId, summary)) {
					record(job, "timetable.generation.complete", AuditOutcome.SUCCESS, null, written);
				}
				return null;
			});
		}
		catch (GenerationFailure ex) {
			fail(job, ex.code());
		}
		catch (ApiException ex) {
			// the version was deleted or published while the search ran
			fail(job, "timetable.version_not_found".equals(ex.code()) ? "version_not_draft" : "internal");
		}
		catch (DataIntegrityViolationException ex) {
			// a lesson placed by hand while the search ran took a slot the search wanted: the unique indexes refused the write
			fail(job, "draft_changed");
		}
		catch (RuntimeException ex) {
			log.error("The timetable generation job {} failed", jobId, ex);
			fail(job, "internal");
		}
	}

	private void fail(Job job, String code) {
		inTransaction(() -> {
			if (this.store.fail(job.id(), code)) {
				record(job, "timetable.generation.fail", AuditOutcome.FAILURE, code, 0);
			}
			return null;
		});
	}

	/** Ids, the code and counts only. */
	private void record(Job job, String action, AuditOutcome outcome, String code, int written) {
		AuditEntry entry = AuditEntry.of(action, outcome)
			.actor(job.requestedBy())
			.target("timetable_generation_job", job.id())
			.school(job.schoolId())
			.metadata("versionId", job.versionId().toString());
		if (code != null) {
			entry.metadata("code", code);
		}
		if (written > 0) {
			entry.metadata("lessons", written);
		}
		this.audit.record(entry);
	}

	static StoredSummary summary(Loaded loaded, Result r, long seed) {
		List<StoredUnplaced> unplaced = r.unplaced()
			.stream()
			.map((u) -> new StoredUnplaced(loaded.units().get(u.unit()).classId(), loaded.units().get(u.unit()).subjectId(),
					(u.teacher() >= 0) ? loaded.teacherIds().get(u.teacher()) : null, u.lessons(), u.reason().name(), u.a(), u.b()))
			.limit(500)
			.toList();
		return new StoredSummary(loaded.requiredLessons(), loaded.keptLessons(), r.placedLessons(), r.unplacedLessons(), r.splitDoubles(),
				loaded.lessonsWithoutTeacher(), loaded.skippedRequirements(), penalty(r.penalty()), r.initialPenalty().total(),
				r.elapsedMillis(), r.timeLimitReached(), seed, unplaced);
	}

	private static PenaltyView penalty(Penalty p) {
		return new PenaltyView(p.total(), p.classGaps(), p.teacherGaps(), p.spread(), p.teacherBalance());
	}

}
