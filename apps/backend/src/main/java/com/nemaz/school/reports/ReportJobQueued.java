package com.nemaz.school.reports;

import java.util.UUID;

/** A job is waiting for a worker (published in the transaction that created it; the listener takes the lease first). */
public record ReportJobQueued(UUID jobId) {
}
