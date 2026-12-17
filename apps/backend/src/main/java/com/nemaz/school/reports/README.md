# Background reports (`reports`, U-34)

A report that is too large to answer within a request is prepared by a worker and downloaded afterwards. The module owns the job
table (`report_jobs`, Database_Design 4.19), the worker, the download rules and the web "Downloads" panel's API. It knows **no
report**: the module that owns a report registers one `ReportSource` bean.

## Rules every change keeps

1. **A job is its requester's alone.** Every read, cancel and removal of a job is filtered by `requested_by`; anybody else (an
   administrator of the same school, the platform) gets 404 `report.job_not_found`. The file is media purpose `REPORT_EXPORT`
   written by `MediaService.storeGeneratedFile` (no upload, no scan: no byte came from a client) and read only through
   `ReportExportPolicy`: the requester, a COMPLETED job that has not expired, **and the report's own `requireAccess` passing again at
   every read** (a revoked role takes the file away: 404). The owner's own right is switched off (`ownerAlwaysReads`), nobody may
   delete the file through the media API (`canManage` is false; the job's DELETE does it), signed links live two minutes
   (`school.reports.signed-url-lifetime`) and the answer carries `Cache-Control: no-store` (`cacheSignedUrls`). Every read is audited
   (`media.read`).
2. **The same checks as the synchronous endpoint.** `ReportSource.requireAccess` calls the owning module's own access class, in the
   same order, with the same 404/403 answers. It runs when the job is asked for, when the worker starts it (as the requester with the
   grants read at that moment, and only for an ACTIVE account: a lost permission is `report.access_lost`) and at every download.
3. **One active job per person and report type** (partial unique index `ux_report_jobs_active`, 409 `report.already_running`),
   20 starts an hour per person (`report-job-start`, fails closed, 503 `rate_limit.unavailable`).
4. **Parameters are ids, ISO dates, years and short codes only** (`ReportParameters`): a name or a free text cannot be stored. The
   source's `normalize` completes them with explicit values (a missing `from` becomes the date), so the job says exactly what was asked.
5. **Leases, not locks** (the roster import's pattern). `ReportJobWorker.run` takes the lease with one conditional update (QUEUED, or
   RUNNING with a lease that ran out); a heartbeat every 500 rows or 5 seconds renews it, writes the progress and reads the person's
   cancellation. Completion is one transaction that only the lease owner can finish (the file is stored in it and removed with it when it
   does not commit). `ReportJobMaintenance.resubmitStuck` (every minute) queues lost jobs again, fails them with `report.worker_lost`
   after `maxAttempts` (3) and ends cancellations nobody saw. Work runs on its own pool (two threads), not the shared event executor.
6. **Expiry.** `expires_at` is set when the file is ready (default `school.reports.retention` = 7 days). `expireFiles` (every ten
   minutes, ShedLock `reports.expire-files`) makes the job EXPIRED and discards the media (the media module removes the object);
   `purgeHistory` removes the rows of finished jobs after `historyRetention` (90 days).
7. **No content anywhere but the file.** A failure is a stable code (`failure_code`); the log line has the job id and the exception
   class; audit rows carry the type, the school, row counts and codes (`report.job.requested|completed|failed|cancelled|expired|removed`);
   the notifications `REPORT_READY` and `REPORT_FAILED` have no argument. Request records and `ReportRequest`/`Job` redact `toString`.
8. **Governance.** `ReportDataSubject` exports the person's own jobs (type, status, dates, row count, parameters) and erases them with
   their files; a job of a school under a legal hold is kept.

## Adding a report

Implement `ReportSource` in the module that owns the report (see its Javadoc for the checklist) and nothing else:

```java
@Component
class MyReportSource implements ReportSource {
    public String type() { return "MY_REPORT"; }          // ^[A-Z][A-Z0-9_]{1,63}$, unique
    public ReportScope scope() { return ReportScope.SCHOOL; }   // or PLATFORM
    public List<Param> parameters() { return List.of(Param.optional("from", Param.Kind.DATE)); }
    public void requireAccess(CurrentUser user, UUID schoolId, Map<String, String> p) { /* the endpoint's own access class */ }
    public Map<String, String> normalize(CurrentUser user, UUID schoolId, Map<String, String> p) { /* defaults, meaning */ }
    public void generate(ReportRequest request, ReportWriter writer) { /* header(), then row() in keyset pages */ }
}
```

Write the rows through `ReportWriter` in keyset pages (a couple of thousand rows at a time), never the whole result. Make the synchronous endpoint call
the same method with a `CsvReportWriter` over a `ByteArrayOutputStream` so the two files cannot differ, and refuse its row after
`ReportCaps.syncRows()` (50,000, `school.reports.sync-row-cap`) with `new ApiException(HttpStatus.CONTENT_TOO_LARGE, code)` carrying
`.with(ReportSource.TOO_LARGE_MEMBER, type)`. Record the export's audit row in `generate` (with `background: true`) as the endpoint does.
Add the type's name to the web catalog (`reports.types.<TYPE>`, en and am), a case for it in `AuthorizationMatrixTest` and, if the
report is large, a test that the job's file equals the synchronous one for a small fixture.

Reports wired today: `FEE_ARREARS`, `FEE_CASH_BOOK`, `FEE_RECEIPT_REGISTER` (fees), `ATTENDANCE_SUMMARY`, `PERIOD_ATTENDANCE`
(attendance), `PAYMENT_RECONCILIATION` (payments, platform scope). Not wired, by design: the fee collection summary and a student's
statement (their rows cannot reach the cap), the staff attendance exports, the points and announcement exports (waiting for a need).

## Configuration

`school.reports.*` (`ReportProperties`): `retention` P7D, `history-retention` P90D, `max-rows` 1,000,000 (a job beyond it fails
`report.too_large`), `starts-per-hour` 20, `lease-duration` PT3M, `stuck-after` PT5M, `max-attempts` 3,
`signed-url-lifetime` PT2M, `max-listed` 50, `sync-row-cap` 50000. Jobs write a temporary file (`java.io.tmpdir`, owner-only) that is
deleted when the job ends; on a deployment keep that directory on a disk with room for the largest report (about 100 bytes a row).
