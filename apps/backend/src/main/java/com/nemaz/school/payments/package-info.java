/**
 * Payment core (Implementation Plan M22a, Database_Design §4.26, spec §61, decisions D30, D37, D42): a provider-neutral way to
 * collect money for a <em>payable</em> that another module owns (a school fee invoice in M31b, a tutor listing in M27, a school
 * plan in M31). The full rules for those modules are in this package's {@code README.md}.
 * <ul>
 * <li><b>Owners</b> implement {@link com.nemaz.school.payments.PayableSource} for their payable types (what the payer owes now,
 * and whether this payer may pay it) and listen to {@link com.nemaz.school.payments.PaymentSucceeded} (idempotently, by
 * payment id). The amount and currency always come from the owner, never from a client.</li>
 * <li><b>Providers</b> are adapters behind the internal {@code PaymentProvider} port, enabled per country by data
 * ({@code country_payment_providers}); banks and wallets are rows of {@code payment_methods}. No country, provider or method
 * is named in code. The {@code CHAPA} and {@code ARIFPAY} adapters (M22b) exist only when switched on with their credentials;
 * the {@code SIMULATED} adapter runs in the local and test profiles only (the deployed profiles refuse it). A school payable
 * uses the providers of the school's own country ({@code tenancy.CountryResolver}).</li>
 * <li><b>Success (D30):</b> a payment becomes SUCCEEDED only when the provider's own status query, made by the server,
 * reports success with the payment's amount, currency and references; a webhook (after a valid signature, once per event id)
 * or the payer's return from checkout only triggers that query, and a database CHECK refuses SUCCEEDED without
 * verification.</li>
 * <li><b>Off by default:</b> the feature {@code payments} (default off) gates every school payable, and no country has an
 * enabled provider.</li>
 * </ul>
 */
@ApplicationModule(displayName = "Payments")
package com.nemaz.school.payments;

import org.springframework.modulith.ApplicationModule;
