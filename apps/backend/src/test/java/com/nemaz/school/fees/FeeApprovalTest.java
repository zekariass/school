package com.nemaz.school.fees;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.security.AccessScope;
import com.nemaz.school.support.Persona;

import tools.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/** The two-person rules of M31a: activating a billing schedule and approving a manual invoice run. */
@IntegrationTest
class FeeApprovalTest extends FeesTestSupport {

	private UUID structure(Fx f) throws Exception {
		UUID tuition = item(f, "Tuition", "TUITION", 100_000);
		return structure(f, "Grade 5", List.of(line(tuition, "MONTHLY", false)));
	}

	private UUID draftSchedule(Fx f, Persona creator, UUID structure) throws Exception {
		return id(call(HttpMethod.POST, f.api() + "/schedules", creator, Map.of("feeStructureId", structure, "cycle", "MONTHLY", "dayOfMonth", 1,
				"startsOn", today(f).toString()), 201));
	}

	private JsonNode auditOf(UUID school, String action) {
		return this.json.readTree(this.jdbc.queryForObject(
				"select metadata::text from audit_logs where school_id = ? and action = ? order by id desc limit 1", String.class, school, action));
	}

	@Test
	void theCreatorCannotActivateTheirOwnScheduleButAnotherManagerCan() throws Exception {
		Fx f = fees("fees-approval");
		UUID structure = structure(f);
		UUID schedule = draftSchedule(f, f.manager(), structure);
		assertThat(codeOf(HttpMethod.POST, f.api() + "/schedules/" + schedule + "/activate", f.manager(), null, 403)).isEqualTo("fee.second_person_required");
		assertThat(get(f.api() + "/schedules/" + schedule, f.admin()).get("status").asString()).isEqualTo("DRAFT");
		// a person without the right to manage fees cannot do it either: the bursar reads and records only
		UUID bursarId = this.personas.newStaff(f.schoolId(), "fees-approval-bursar", "SUPPORT_STAFF");
		this.personas.grant(bursarId, "SCHOOL_BURSAR", AccessScope.school(f.schoolId()));
		assertThat(statusOf(HttpMethod.POST, f.api() + "/schedules/" + schedule + "/activate", this.personas.personaFor("b", bursarId), null)).isEqualTo(403);
		JsonNode active = call(HttpMethod.POST, f.api() + "/schedules/" + schedule + "/activate", f.admin(), null, 200);
		assertThat(active.get("status").asString()).isEqualTo("ACTIVE");
		assertThat(active.get("activationMode").asString()).isEqualTo("SECOND_PERSON");
		assertThat(active.get("approvedBy").asString()).isEqualTo(f.admin().userId().toString());
		assertThat(active.get("createdBy").asString()).isEqualTo(f.manager().userId().toString());
		JsonNode audit = auditOf(f.schoolId(), "fees.schedule.activate");
		assertThat(audit.get("activationMode").asString()).isEqualTo("SECOND_PERSON");
		assertThat(audit.get("flagged").asBoolean()).isFalse();
		// an activated schedule cannot be edited, and activating it again is refused
		assertThat(codeOf(HttpMethod.PATCH, f.api() + "/schedules/" + schedule, f.admin(), Map.of("dueAfterDays", 3), 409)).isEqualTo("fee.schedule_not_draft");
		assertThat(codeOf(HttpMethod.POST, f.api() + "/schedules/" + schedule + "/activate", f.admin(), null, 409)).isEqualTo("fee.schedule_state");
		// the database itself refuses a second-person activation by the creator
		assertThat(this.jdbc.queryForObject("select count(*) from fee_billing_schedules where activation_mode = 'SECOND_PERSON' and approved_by = created_by",
				Integer.class)).isZero();
	}

	@Test
	void aOnePersonSchoolMayApproveItsOwnScheduleAndTheAuditSaysSo() throws Exception {
		Fx f = fees("fees-single");
		UUID structure = structure(f);
		setting(f.schoolId(), "fees.single_person_mode", true);
		UUID schedule = draftSchedule(f, f.admin(), structure);
		JsonNode active = call(HttpMethod.POST, f.api() + "/schedules/" + schedule + "/activate", f.admin(), null, 200);
		assertThat(active.get("activationMode").asString()).isEqualTo("SINGLE_PERSON");
		assertThat(active.get("approvedBy").asString()).isEqualTo(active.get("createdBy").asString());
		JsonNode audit = auditOf(f.schoolId(), "fees.schedule.activate");
		assertThat(audit.get("activationMode").asString()).isEqualTo("SINGLE_PERSON");
		assertThat(audit.get("flagged").asBoolean()).isTrue();
		// a different person still counts as a second person, even in single-person mode
		call(HttpMethod.POST, f.api() + "/schedules/" + schedule + "/end", f.admin(), null, 200);
		UUID second = draftSchedule(f, f.admin(), structure);
		assertThat(call(HttpMethod.POST, f.api() + "/schedules/" + second + "/activate", f.manager(), null, 200).get("activationMode").asString())
			.isEqualTo("SECOND_PERSON");
	}

	@Test
	void switchingSecondApprovalOffAlsoLetsTheCreatorActivateAndIsFlagged() throws Exception {
		Fx f = fees("fees-noapproval");
		UUID structure = structure(f);
		setting(f.schoolId(), "fees.second_approval", false);
		UUID schedule = draftSchedule(f, f.manager(), structure);
		JsonNode active = call(HttpMethod.POST, f.api() + "/schedules/" + schedule + "/activate", f.manager(), null, 200);
		assertThat(active.get("activationMode").asString()).isEqualTo("DISABLED");
		assertThat(auditOf(f.schoolId(), "fees.schedule.activate").get("flagged").asBoolean()).isTrue();
	}

	@Test
	void aScheduleNeedsAnActiveStructureItemsOfItsCycleAndAPeriodAhead() throws Exception {
		Fx f = fees("fees-schedule-rules");
		UUID structure = structure(f);
		// yearly items do not exist in this structure
		UUID yearly = id(call(HttpMethod.POST, f.api() + "/schedules", f.manager(),
				Map.of("feeStructureId", structure, "cycle", "YEARLY", "startsOn", today(f).toString()), 201));
		assertThat(codeOf(HttpMethod.POST, f.api() + "/schedules/" + yearly + "/activate", f.admin(), null, 409)).isEqualTo("fee.schedule_no_items");
		// one live schedule per structure and cycle
		assertThat(codeOf(HttpMethod.POST, f.api() + "/schedules", f.manager(),
				Map.of("feeStructureId", structure, "cycle", "YEARLY", "startsOn", today(f).toString()), 409)).isEqualTo("fee.schedule_exists");
		// a schedule that starts after the year ends has no period
		UUID late = id(call(HttpMethod.POST, f.api() + "/schedules", f.manager(),
				Map.of("feeStructureId", structure, "cycle", "MONTHLY", "startsOn", today(f).plusYears(5).toString()), 201));
		assertThat(codeOf(HttpMethod.POST, f.api() + "/schedules/" + late + "/activate", f.admin(), null, 409)).isEqualTo("fee.schedule_no_periods");
		// bad input
		assertThat(codeOf(HttpMethod.POST, f.api() + "/schedules", f.manager(),
				Map.of("feeStructureId", structure, "cycle", "ONCE", "dayOfMonth", 31, "startsOn", today(f).toString()), 400)).isEqualTo("fee.schedule_invalid");
		assertThat(codeOf(HttpMethod.POST, f.api() + "/schedules", f.manager(), Map.of("feeStructureId", structure, "cycle", "ONCE", "startsOn",
				today(f).toString(), "endsOn", today(f).minusDays(1).toString()), 400)).isEqualTo("fee.schedule_invalid");
		// a draft structure cannot be scheduled for activation
		UUID tuition = item(f, "Tuition2", "TUITION", 5);
		UUID draft = id(call(HttpMethod.POST, f.api() + "/structures", f.manager(), Map.of("name", "Draft", "academicYearId", f.yearId(),
				"items", List.of(line(tuition, "ONCE", false))), 201));
		UUID once = id(call(HttpMethod.POST, f.api() + "/schedules", f.manager(),
				Map.of("feeStructureId", draft, "cycle", "ONCE", "startsOn", today(f).toString()), 201));
		assertThat(codeOf(HttpMethod.POST, f.api() + "/schedules/" + once + "/activate", f.admin(), null, 409)).isEqualTo("fee.structure_not_active");
		// pause, resume and end
		call(HttpMethod.POST, f.api() + "/schedules/" + late + "/end", f.manager(), null, 200);
		UUID ok = draftSchedule(f, f.manager(), structure);
		call(HttpMethod.POST, f.api() + "/schedules/" + ok + "/activate", f.admin(), null, 200);
		assertThat(codeOf(HttpMethod.POST, f.api() + "/structures/" + structure + "/archive", f.manager(), null, 409)).isEqualTo("fee.structure_in_use");
		assertThat(call(HttpMethod.POST, f.api() + "/schedules/" + ok + "/pause", f.manager(), null, 200).get("status").asString()).isEqualTo("PAUSED");
		assertThat(call(HttpMethod.POST, f.api() + "/schedules/" + ok + "/pause", f.manager(), null, 409).get("code").asString()).isEqualTo("fee.schedule_state");
		JsonNode resumed = call(HttpMethod.POST, f.api() + "/schedules/" + ok + "/resume", f.manager(), null, 200);
		assertThat(resumed.get("status").asString()).isEqualTo("ACTIVE");
		assertThat(resumed.get("approvedBy").asString()).isEqualTo(f.admin().userId().toString());
		assertThat(call(HttpMethod.POST, f.api() + "/schedules/" + ok + "/end", f.manager(), null, 200).get("status").asString()).isEqualTo("ENDED");
		call(HttpMethod.POST, f.api() + "/schedules/" + ok + "/end", f.manager(), null, 200);
		assertThat(get(f.api() + "/schedules?status=ENDED", f.admin()).get("items")).hasSize(2);
	}

	@Test
	void aManualRunNeedsADryRunFirstAndASecondPersonsApproval() throws Exception {
		Fx f = fees("fees-manual");
		UUID structure = structure(f);
		UUID abel = student(f, "Abel");
		UUID bethlehem = student(f, "Bethlehem");
		assign(f, abel, structure);
		assign(f, bethlehem, structure);
		LocalDate today = today(f);
		Map<String, Object> real = Map.of("feeStructureId", structure, "billingCycle", "MONTHLY", "periodDate", today.toString(), "dryRun", false);
		// no dry run, a made-up one, or one for another period: refused
		assertThat(codeOf(HttpMethod.POST, f.api() + "/runs", f.manager(), real, 409)).isEqualTo("fee.run_dry_run_required");
		assertThat(codeOf(HttpMethod.POST, f.api() + "/runs", f.manager(), Map.of("feeStructureId", structure, "billingCycle", "MONTHLY",
				"periodDate", today.toString(), "dryRun", false, "dryRunId", UUID.randomUUID()), 409)).isEqualTo("fee.run_dry_run_required");
		JsonNode dryOtherMonth = call(HttpMethod.POST, f.api() + "/runs", f.manager(), Map.of("feeStructureId", structure, "billingCycle", "MONTHLY",
				"periodDate", today.plusMonths(1).toString(), "dryRun", true), 201);
		assertThat(codeOf(HttpMethod.POST, f.api() + "/runs", f.manager(), Map.of("feeStructureId", structure, "billingCycle", "MONTHLY",
				"periodDate", today.toString(), "dryRun", false, "dryRunId", id(dryOtherMonth)), 409)).isEqualTo("fee.run_dry_run_required");
		JsonNode dry = call(HttpMethod.POST, f.api() + "/runs", f.manager(), Map.of("feeStructureId", structure, "billingCycle", "MONTHLY",
				"periodDate", today.toString(), "dryRun", true), 201);
		assertThat(dry.get("invoicesCreated").asInt()).isEqualTo(2);
		assertThat(invoices(f.schoolId())).isZero();
		// the real run waits for a second person
		Map<String, Object> withDry = Map.of("feeStructureId", structure, "billingCycle", "MONTHLY", "periodDate", today.toString(), "dryRun", false,
				"dryRunId", id(dry));
		JsonNode queued = call(HttpMethod.POST, f.api() + "/runs", f.manager(), withDry, 201);
		assertThat(queued.get("awaitingApproval").asBoolean()).isTrue();
		assertThat(queued.get("status").asString()).isEqualTo("QUEUED");
		assertThat(invoices(f.schoolId())).isZero();
		UUID run = id(queued);
		// a second live run for the same period is refused; the requester cannot approve it
		assertThat(codeOf(HttpMethod.POST, f.api() + "/runs", f.admin(), Map.of("feeStructureId", structure, "billingCycle", "MONTHLY",
				"periodDate", today.toString(), "dryRun", false, "dryRunId", id(dry)), 409)).isEqualTo("fee.run_in_progress");
		assertThat(codeOf(HttpMethod.POST, f.api() + "/runs/" + run + "/approve", f.manager(), null, 403)).isEqualTo("fee.second_person_required");
		assertThat(invoices(f.schoolId())).isZero();
		JsonNode done = call(HttpMethod.POST, f.api() + "/runs/" + run + "/approve", f.admin(), null, 200);
		assertThat(done.get("status").asString()).isEqualTo("DONE");
		assertThat(done.get("invoicesCreated").asInt()).isEqualTo(2);
		assertThat(done.get("approvedBy").asString()).isEqualTo(f.admin().userId().toString());
		assertThat(done.get("approvalMode").asString()).isEqualTo("SECOND_PERSON");
		assertThat(done.get("awaitingApproval").asBoolean()).isFalse();
		assertThat(invoices(f.schoolId())).isEqualTo(2);
		assertThat(codeOf(HttpMethod.POST, f.api() + "/runs/" + run + "/approve", f.admin(), null, 409)).isEqualTo("fee.run_state_invalid");
		// a manual run of the same period again bills nobody twice, even with a fresh dry run and approval
		JsonNode again = call(HttpMethod.POST, f.api() + "/runs", f.manager(), Map.of("feeStructureId", structure, "billingCycle", "MONTHLY",
				"periodDate", today.toString(), "dryRun", true), 201);
		assertThat(again.get("invoicesCreated").asInt()).isZero();
		// a queued run can be cancelled
		JsonNode second = call(HttpMethod.POST, f.api() + "/runs", f.manager(), Map.of("feeStructureId", structure, "billingCycle", "MONTHLY",
				"periodDate", today.toString(), "dryRun", false, "dryRunId", id(again)), 201);
		assertThat(call(HttpMethod.POST, f.api() + "/runs/" + id(second) + "/cancel", f.admin(), null, 200).get("status").asString()).isEqualTo("CANCELLED");
		assertThat(invoices(f.schoolId())).isEqualTo(2);
		assertThat(this.jdbc.queryForObject("select count(*) from audit_logs where school_id = ? and action in ('fees.run.request', 'fees.run.approve', 'fees.run.complete')",
				Integer.class, f.schoolId())).isGreaterThanOrEqualTo(3);
	}

	@Test
	void inSinglePersonModeARealManualRunStillNeedsItsDryRunButRunsAtOnce() throws Exception {
		Fx f = fees("fees-manual-single");
		UUID structure = structure(f);
		assign(f, student(f, "Abel"), structure);
		setting(f.schoolId(), "fees.single_person_mode", true);
		String today = today(f).toString();
		assertThat(codeOf(HttpMethod.POST, f.api() + "/runs", f.admin(), Map.of("feeStructureId", structure, "billingCycle", "MONTHLY", "periodDate", today,
				"dryRun", false), 409)).isEqualTo("fee.run_dry_run_required");
		JsonNode dry = call(HttpMethod.POST, f.api() + "/runs", f.admin(), Map.of("feeStructureId", structure, "billingCycle", "MONTHLY",
				"periodDate", today, "dryRun", true), 201);
		JsonNode done = call(HttpMethod.POST, f.api() + "/runs", f.admin(), Map.of("feeStructureId", structure, "billingCycle", "MONTHLY",
				"periodDate", today, "dryRun", false, "dryRunId", id(dry)), 201);
		assertThat(done.get("status").asString()).isEqualTo("DONE");
		assertThat(done.get("approvalMode").asString()).isEqualTo("SINGLE_PERSON");
		assertThat(invoices(f.schoolId())).isEqualTo(1);
		assertThat(auditOf(f.schoolId(), "fees.run.request").get("flagged").asBoolean()).isTrue();
	}

	@Test
	void aDryRunOfAnotherSchoolOrAStaleOneDoesNotCount() throws Exception {
		Fx f = fees("fees-dry-stale");
		UUID structure = structure(f);
		assign(f, student(f, "Abel"), structure);
		String today = today(f).toString();
		JsonNode dry = call(HttpMethod.POST, f.api() + "/runs", f.manager(), Map.of("feeStructureId", structure, "billingCycle", "MONTHLY",
				"periodDate", today, "dryRun", true), 201);
		// the dry run is older than 24 hours
		this.jdbc.update("update invoice_runs set created_at = now() - interval '2 days' where id = ?", id(dry));
		assertThat(codeOf(HttpMethod.POST, f.api() + "/runs", f.manager(), Map.of("feeStructureId", structure, "billingCycle", "MONTHLY",
				"periodDate", today, "dryRun", false, "dryRunId", id(dry)), 409)).isEqualTo("fee.run_dry_run_required");
		// another school cannot read or approve a run of this one
		Fx other = fees("fees-dry-other");
		assertThat(statusOf(HttpMethod.GET, other.api() + "/runs/" + id(dry), other.admin(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.POST, other.api() + "/runs/" + id(dry) + "/approve", other.admin(), null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.GET, f.api() + "/runs/" + id(dry), other.admin(), null)).isEqualTo(404);
	}

}
