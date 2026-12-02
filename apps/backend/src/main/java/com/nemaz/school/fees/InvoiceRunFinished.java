package com.nemaz.school.fees;

import java.util.UUID;

/** A real (not dry) invoice run finished. Counts only; the exceptions are listed in the app. Published in the finishing transaction. */
public record InvoiceRunFinished(UUID runId, UUID schoolId, int invoicesCreated, int invoicesSkipped, int exceptions) {
}
