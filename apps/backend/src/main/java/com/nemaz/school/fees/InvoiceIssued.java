package com.nemaz.school.fees;

import java.util.UUID;

/** An invoice was issued (by a run). Published in the creating transaction; ids only: never an amount, a name or a line. */
public record InvoiceIssued(UUID invoiceId, UUID schoolId, UUID studentId, UUID runId) {
}
