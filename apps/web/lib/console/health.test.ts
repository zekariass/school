import { describe, expect, it } from "vitest";
import { HEALTH_POLL_MS, attention, formatDuration, jobHealth, needsAttention, sortJobs } from "./health";
import type { HealthOverview, JobStatus } from "./platform-admin";

const job = (over: Partial<JobStatus>): JobStatus => ({ name: "a.job", running: false, runsTotal: 3, failuresTotal: 0, ...over });

const health = (over: Partial<HealthOverview> = {}): HealthOverview => ({
  generatedAt: "2026-12-01T10:00:00Z",
  readiness: { database: "UP", redis: "UP", objectStorage: "UP" },
  jobs: [job({ lastOutcome: "SUCCESS" })],
  eventPublications: { incomplete: 0 },
  failedDeliveries: [
    { channel: "PUSH", last24Hours: 0, last7Days: 0 },
    { channel: "EMAIL", last24Hours: 0, last7Days: 0 },
  ],
  imports: { failedLast7Days: 0 },
  sms: { last24Hours: [], openAlerts: [] },
  ...over,
});

describe("formatDuration", () => {
  it("picks a readable unit", () => {
    expect(formatDuration(850)).toBe("850 ms");
    expect(formatDuration(2400)).toBe("2.4 s");
    expect(formatDuration(42_000)).toBe("42 s");
    expect(formatDuration(185_000)).toBe("3 min 5 s");
    expect(formatDuration(3_720_000)).toBe("1 h 2 min");
    expect(formatDuration(undefined)).toBe("–");
    expect(formatDuration(-1)).toBe("–");
  });
});

describe("jobs", () => {
  it("tells a job that never ran from one that failed", () => {
    expect(jobHealth(job({}))).toBe("never");
    expect(jobHealth(job({ lastOutcome: "SUCCESS" }))).toBe("ok");
    expect(jobHealth(job({ lastOutcome: "FAILURE", lastErrorClass: "java.lang.IllegalStateException" }))).toBe("failing");
    expect(jobHealth(job({ running: true, lastOutcome: "FAILURE" }))).toBe("running");
  });

  it("lists failing jobs first, then by name", () => {
    const sorted = sortJobs([
      job({ name: "z.ok", lastOutcome: "SUCCESS" }),
      job({ name: "a.never" }),
      job({ name: "m.failing", lastOutcome: "FAILURE" }),
      job({ name: "b.ok", lastOutcome: "SUCCESS" }),
    ]);
    expect(sorted.map((j) => j.name)).toEqual(["m.failing", "b.ok", "z.ok", "a.never"]);
  });
});

describe("attention", () => {
  it("is quiet when everything is up and nothing is stuck", () => {
    expect(needsAttention(health())).toBe(false);
  });

  it("flags each kind of trouble", () => {
    expect(attention(health({ readiness: { database: "UP", redis: "DOWN", objectStorage: "UP" } })).notReady).toEqual(["redis"]);
    expect(needsAttention(health({ jobs: [job({ lastOutcome: "FAILURE" })] }))).toBe(true);
    expect(needsAttention(health({ eventPublications: { incomplete: 2, oldestIncompleteAt: "2026-12-01T09:00:00Z" } }))).toBe(true);
    expect(needsAttention(health({ imports: { failedLast7Days: 1 } }))).toBe(true);
    const alerted = health({ sms: { last24Hours: [], openAlerts: [{ kind: "BUDGET_DAILY", count: 2, lastSeenAt: "2026-12-10T06:00:00Z" }] } });
    expect(attention(alerted).openSmsAlerts).toBe(2);
    expect(needsAttention(alerted)).toBe(true);
    const failed = health({ failedDeliveries: [{ channel: "SMS", last24Hours: 2, last7Days: 5 }] });
    expect(attention(failed).failedDeliveries24h).toBe(2);
    expect(needsAttention(failed)).toBe(true);
    // Failures older than a day do not raise the flag by themselves.
    expect(needsAttention(health({ failedDeliveries: [{ channel: "SMS", last24Hours: 0, last7Days: 5 }] }))).toBe(false);
  });

  it("polls once a minute", () => {
    expect(HEALTH_POLL_MS).toBe(60_000);
  });
});
