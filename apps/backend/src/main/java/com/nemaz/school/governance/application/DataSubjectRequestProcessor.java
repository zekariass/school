package com.nemaz.school.governance.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.LegalHolds;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;
import com.nemaz.school.governance.application.DataSubjectRequestService.Row;
import com.nemaz.school.governance.application.RequestModels.ModuleOutcome;
import com.nemaz.school.governance.application.RequestModels.RequestType;
import com.nemaz.school.governance.application.RequestModels.Status;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs approved erasures and expires old exports ({@code governance.process-requests}). Does nothing while
 * {@code governance.requests.enabled} is off. For each APPROVED erasure, each hook runs in its own transaction, in
 * {@link PersonalDataHook#order()} (identity last), after reading the holds under the shared hold lock: a hold on the person or
 * on one of their schools turns the request HELD before anything more is erased. A hook that fails is recorded as FAILED
 * (exception class only in the log) and the request stays APPROVED: the next run repeats the hooks that did not finish (hooks
 * are idempotent). When every hook has run, the modules on the pending list are recorded as NOT_SUPPORTED and the request ends
 * COMPLETED, or PARTIALLY_COMPLETED when a module cannot erase yet or something was kept for a legal hold or an active role (the
 * operator finishes by hand). Data kept by a standing rule (a legal record, moderation evidence, a safeguarding record) does not
 * make an erasure partial.
 */
@Component
public class DataSubjectRequestProcessor {

	private static final Logger log = LoggerFactory.getLogger(DataSubjectRequestProcessor.class);

	private static final int BATCH = 20;

	private final JdbcClient jdbc;

	private final DataSubjectRequestService requests;

	private final SchoolRecords records;

	private final LegalHolds holds;

	private final ObjectProvider<PersonalDataHook> hooks;

	private final AuditLog audit;

	private final TransactionTemplate tx;

	private final Clock clock;

	DataSubjectRequestProcessor(JdbcClient jdbc, DataSubjectRequestService requests, SchoolRecords records, LegalHolds holds,
			ObjectProvider<PersonalDataHook> hooks, AuditLog audit, TransactionTemplate tx, Clock clock) {
		this.jdbc = jdbc;
		this.requests = requests;
		this.records = records;
		this.holds = holds;
		this.hooks = hooks;
		this.audit = audit;
		this.tx = tx;
		this.clock = clock;
	}

	@Scheduled(cron = "0 */10 * * * *", zone = "UTC")
	@SchedulerLock(name = "governance.process-requests", lockAtMostFor = "PT30M")
	public Integer processJob() {
		return processPending();
	}

	/** One pass: returns how many requests were finished (completed, expired or held). */
	public Integer processPending() {
		if (!this.requests.enabled()) {
			return 0;
		}
		int done = expireExports();
		List<UUID> approved = this.jdbc.sql("""
				select id from data_subject_requests where status = 'APPROVED' and request_type = 'ERASURE'
				order by created_at, id limit :n""")
			.param("n", BATCH)
			.query(UUID.class)
			.list();
		for (UUID id : approved) {
			try {
				if (process(id)) {
					done++;
				}
			}
			catch (RuntimeException ex) {
				log.warn("Data-subject erasure did not finish: {}", ex.getClass().getName());
			}
		}
		return done;
	}

	private int expireExports() {
		Instant now = this.clock.instant();
		Integer n = this.tx.execute((status) -> this.jdbc.sql("""
				update data_subject_requests set status = 'EXPIRED', completed_at = :now, expires_at = null, updated_at = :now,
				  version = version + 1
				where status = 'READY' and expires_at <= :now""")
			.param("now", Timestamp.from(now))
			.update());
		return (n != null) ? n : 0;
	}

	/** Runs the hooks of one approved erasure; true when it finished (or was held). */
	boolean process(UUID id) {
		Row row = this.tx.execute((status) -> {
			Row locked = this.requests.lock(id).orElse(null);
			if (locked == null || locked.status() != Status.APPROVED || locked.type() != RequestType.ERASURE) {
				return null;
			}
			this.jdbc.sql("update data_subject_requests set attempts = attempts + 1, updated_at = :now where id = :id")
				.param("now", Timestamp.from(this.clock.instant()))
				.param("id", id)
				.update();
			return locked;
		});
		if (row == null) {
			return false;
		}
		Set<UUID> schools = this.records.of(row.subject());
		List<PersonalDataHook> ordered = this.hooks.orderedStream()
			.sorted(Comparator.comparingInt(PersonalDataHook::order).thenComparing(PersonalDataHook::module))
			.toList();
		Set<String> finished = finishedModules(id);
		for (PersonalDataHook hook : ordered) {
			if (finished.contains(hook.module())) {
				continue;
			}
			Boolean ran;
			try {
				ran = this.tx.execute((status) -> {
					LegalHolds.Snapshot snapshot = this.holds.inForce();
					if (snapshot.userHeld(row.subject()) || schools.stream().anyMatch(snapshot::schoolHeld)
							|| this.holds.isUserHeld(row.subject())) {
						this.requests.setStatus(id, Status.HELD, null, false);
						this.audit.record(AuditEntry.of("governance.request.held", AuditOutcome.SUCCESS)
							.target("data_subject_request", id)
							.metadata("type", "ERASURE"));
						return false;
					}
					ErasureResult result = hook.erase(new ErasureContext(id, row.subject(), row.requestedBy(), snapshot.schools()));
					outcome(id, hook.module(), ModuleOutcome.valueOf(result.outcome().name()), result.retained());
					return true;
				});
			}
			catch (RuntimeException ex) {
				this.tx.executeWithoutResult((status) -> outcome(id, hook.module(), ModuleOutcome.FAILED, Set.of()));
				log.warn("Erasure hook of module {} failed: {}", hook.module(), ex.getClass().getName());
				return false;
			}
			if (!Boolean.TRUE.equals(ran)) {
				return true;
			}
		}
		this.tx.executeWithoutResult((status) -> complete(id));
		return true;
	}

	private Set<String> finishedModules(UUID id) {
		return new HashSet<>(this.jdbc.sql("select module from data_subject_request_outcomes where request_id = :id and outcome <> 'FAILED'")
			.param("id", id)
			.query(String.class)
			.list());
	}

	private void outcome(UUID id, String module, ModuleOutcome outcome, Set<RetainedReason> reasons) {
		this.jdbc.sql("""
				insert into data_subject_request_outcomes (request_id, module, outcome, retained_reasons, updated_at)
				values (:id, :module, :outcome, :reasons, :now)
				on conflict (request_id, module) do update set outcome = excluded.outcome, retained_reasons = excluded.retained_reasons,
				  updated_at = excluded.updated_at""")
			.param("id", id)
			.param("module", module)
			.param("outcome", outcome.name())
			.param("reasons", reasons.stream().map(Enum::name).sorted().toArray(String[]::new))
			.param("now", Timestamp.from(this.clock.instant()))
			.update();
	}

	private void complete(UUID id) {
		for (String module : PendingModules.PENDING.keySet()) {
			outcome(id, module, ModuleOutcome.NOT_SUPPORTED, Set.of());
		}
		List<String> outcomes = this.jdbc.sql("select outcome from data_subject_request_outcomes where request_id = :id")
			.param("id", id)
			.query(String.class)
			.list();
		Set<ModuleOutcome> kinds = EnumSet.noneOf(ModuleOutcome.class);
		outcomes.forEach((o) -> kinds.add(ModuleOutcome.valueOf(o)));
		// kept by a standing rule (a legal record, moderation evidence, a safeguarding record) is a complete erasure; kept because
		// a module cannot erase yet, a hold or an active role is not
		Boolean blocked = this.jdbc.sql("""
				select exists (select 1 from data_subject_request_outcomes where request_id = :id
				  and retained_reasons && array['LEGAL_HOLD', 'ACTIVE_ROLE']::text[])""")
			.param("id", id)
			.query(Boolean.class)
			.single();
		boolean partial = kinds.contains(ModuleOutcome.NOT_SUPPORTED) || Boolean.TRUE.equals(blocked);
		this.requests.setStatus(id, partial ? Status.PARTIALLY_COMPLETED : Status.COMPLETED, null, true);
		AuditEntry entry = AuditEntry.of("governance.request.complete", AuditOutcome.SUCCESS)
			.target("data_subject_request", id)
			.metadata("status", partial ? "PARTIALLY_COMPLETED" : "COMPLETED");
		for (ModuleOutcome kind : ModuleOutcome.values()) {
			long count = outcomes.stream().filter(kind.name()::equals).count();
			if (count > 0) {
				entry.metadata(kind.name().toLowerCase(java.util.Locale.ROOT), count);
			}
		}
		this.audit.record(entry);
	}

}
