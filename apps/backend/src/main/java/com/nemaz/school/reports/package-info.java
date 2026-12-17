/**
 * Background reports (U-34, Database_Design §4.19 {@code report_jobs}): a report that is too large to answer within a request
 * (above the row cap of its synchronous endpoint) is prepared by a worker and downloaded afterwards.
 * <ul>
 * <li>The module owns the job table, the worker and the download rules. It knows <b>no report</b>: the module that owns a report
 * registers a {@link com.nemaz.school.reports.ReportSource} bean (type code, the same permission check as the synchronous endpoint,
 * the rows). Adding a report is one bean in its own module; this module depends on none of them.</li>
 * <li>A job is {@code QUEUED}, {@code RUNNING}, then {@code COMPLETED}, {@code FAILED}, {@code CANCELLED} or {@code EXPIRED}. The
 * worker takes a lease first (the pattern of the roster import), so a redelivered event or a crashed instance never produces two
 * files; a lost worker's job starts again.</li>
 * <li>The file is media of purpose {@code REPORT_EXPORT} written by the platform ({@code MediaService.storeGeneratedFile}), readable
 * only by the person who asked and only while they still hold the report's permission (the source is asked again at every read).
 * Signed links are short and never cached. It is deleted when it expires (default 7 days) by a scheduled job.</li>
 * <li>Report content never reaches logs, audit metadata, events or notifications; the "report ready" notification has generic
 * text.</li>
 * </ul>
 */
@ApplicationModule(displayName = "Background reports")
package com.nemaz.school.reports;

import org.springframework.modulith.ApplicationModule;
