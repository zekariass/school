/**
 * Report cards and transcripts (Implementation Plan M41, Database_Design §4.32, spec §134.3, Spec_Review D27, D42 and D50), shipped
 * switched off (feature {@code reportcards}, permissions {@code school.reportcards.issue} and {@code .sign}). The rules are in the
 * module README; the essentials:
 * <ul>
 * <li><b>Published results only</b>, through {@code grading.PublishedResults}.</li>
 * <li><b>Immutable documents:</b> a snapshot and its hash are written once (a database trigger refuses edits); a correction is a new
 * document that supersedes the old one, or a revocation.</li>
 * <li><b>The PDF</b> is rendered from the snapshot at issue and stored as media of purpose {@code REPORT}, readable only through its
 * document ({@code DocumentMediaPolicy}); the school signs and stamps the printout by hand.</li>
 * <li><b>Verification</b> is a public lookup of a random token that is stored only as a keyed hash; it answers the kind of
 * document, the school, the issue date and the status, nothing about the student. Printed fee receipts share it
 * ({@code ReceiptCodes}, {@code VerifiableReceipts}).</li>
 * <li><b>Children's data</b> never goes to logs, audit metadata, events or notifications.</li>
 * </ul>
 */
@ApplicationModule(displayName = "Report cards")
package com.nemaz.school.reportcards;

import org.springframework.modulith.ApplicationModule;
