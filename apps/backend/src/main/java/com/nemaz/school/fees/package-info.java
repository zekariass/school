/**
 * School fees, part 1 (Implementation Plan M31a, Database_Design §4.28 and §4.36, decisions D15, D16, D37, D42): fee items,
 * structures per grade and academic year, payment plans, assignments, discounts, billing schedules, automatic and manual invoice
 * runs, invoices and what guardians see of them; and part 2 (M31b): invoices as payables of the payment core
 * ({@code payments.PayableSource}), the settlement of in-app payments, cash, cheques and deposit slips with a second person,
 * append-only allocations and credits, and immutable receipts. Verified external transfers are M31c. The seam the payment side
 * uses inside this module is {@link com.nemaz.school.fees.InvoiceSettlement} (paid amounts set from allocation totals).
 * <ul>
 * <li><b>Ships switched off:</b> the {@code fees} feature flag defaults to off; every staff endpoint answers 403
 * {@code fee.feature_disabled} without it and the guardian endpoints answer empty lists.</li>
 * <li><b>Money:</b> integer minor units in the currency of the school's country ({@code tenancy.CountryResolver}), never a
 * literal. An invoice's paid amount is <em>recomputed from the allocation totals</em> the payment side hands to
 * {@code InvoiceSettlement.settle}, never changed by a delta.</li>
 * <li><b>Two people:</b> activating a billing schedule (and approving a manual invoice run) needs a different holder of
 * {@code school.fees.manage} unless the school switched {@code fees.single_person_mode} on (or {@code fees.second_approval}
 * off); a self-approval is flagged in the audit.</li>
 * <li><b>Idempotent invoicing:</b> {@code invoices.billing_key} with {@code unique (school_id, student_id, billing_key)}; the
 * scheduled job ({@code fees.schedule-run}) and manual runs can be repeated or run on two instances without a second invoice.</li>
 * <li><b>Who sees balances:</b> guardians with an ACTIVE, not custody-restricted link and {@code can_view_fees}; staff with
 * {@code school.fees.read}. Teachers and students never see them. Notifications carry the school name and the due date only,
 * never an amount or a child's name, and never reach a student account.</li>
 * </ul>
 */
@ApplicationModule(displayName = "Fees")
package com.nemaz.school.fees;

import org.springframework.modulith.ApplicationModule;
