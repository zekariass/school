/**
 * School payouts (decision D46, Spec_Review): the platform's merchant account collects what families pay in the app for a school (fees,
 * M31b, through the payment core of M22), and platform finance pays each school out by a bank transfer made <b>outside</b> the system and
 * recorded here (the pattern of the tutor payouts, D60). The rules are in this package's {@code README.md}.
 * <ul>
 * <li><b>Settlement ledger</b> per school ({@code school_settlement_entries}, append-only): a credit for every verified in-app payment of
 * a school payable (from {@link com.nemaz.school.payments.PaymentSucceeded}, idempotent per payment), the platform's processing cost on
 * it, their reversal when the payment core marks the payment REVERSED, and PAYOUT / PAYOUT_RETURNED. Cash and manual payments never
 * enter. A credit is available only after the hold period.</li>
 * <li><b>Payout accounts</b>: a school's bank account, registered by its finance people ({@code school.fees.manage}), the number sealed
 * and shown masked, verified by platform finance ({@code platform.school_payouts.manage}), never by who registered it.</li>
 * <li><b>Payouts</b>: created by platform finance from the available balance up to a cut-off (the statement lists every entry it
 * covers), approved (a second, different person above a configurable amount), recorded as PAID with the bank reference or FAILED.</li>
 * <li><b>Ships off:</b> the setting {@code settlements.enabled} is false; nothing moves money automatically.</li>
 * </ul>
 */
@ApplicationModule(displayName = "Settlements")
package com.nemaz.school.settlements;

import org.springframework.modulith.ApplicationModule;
