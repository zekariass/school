/**
 * Production delivery of SMS: sign-in codes first (and invitation and notice texts), through providers a platform administrator
 * configures in the database. Provider neutral and testable without a provider account.
 * <ul>
 * <li><b>Routing is data.</b> {@code sms_country_config} says per country whether sign-in codes are sent, the providers in order
 * (the next one is tried after a transient failure, never after a clear rejection) and the sender id; {@code sms_providers} holds
 * the provider's non-secret configuration. A credential is the NAME of an environment variable ({@code SCHOOL_SMS_SECRET_...}),
 * resolved at send time by {@code SmsSecrets}; the database never holds a secret value and the API never returns one.</li>
 * <li><b>Adapters</b> implement {@link com.nemaz.school.communications.SmsAdapter} (the contract announcements use): a generic HTTP
 * gateway configured by data (URL, method, headers with secret references, JSON or form body template, success and failure
 * parsing by status and JSON path) and Africa's Talking. Timeouts, bounded retries with backoff for transient errors only, no
 * retry after a rejection, a circuit breaker per provider.</li>
 * <li><b>Fraud and cost controls fail closed</b> ({@code SmsGate}): a deny list of prefixes, per-phone, per-prefix and per-country
 * rates, an hourly and a daily budget per country, a resend cooldown; a Redis outage stops the send. A refusal is silent for the
 * person (the sign-in answer is the same whether or not a number exists or a send was throttled) and is recorded as a THROTTLED or
 * SKIPPED ledger row; a used-up budget or an open circuit raises an alert shown in the platform health overview. Every number is a
 * platform or country setting whose schema carries a safe bound ({@code SmsSettingsGuard} adds the cross rules).</li>
 * <li><b>The ledger</b> ({@code sms_delivery_attempts}, append-only) holds one row per attempt and per delivery receipt: country,
 * provider, masked number, status, provider message id, error CODE, cost, time. Never the code, the text or the full number; the
 * same goes for logs, audit rows, events and errors ({@code SmsNoLeakTest}).</li>
 * </ul>
 * This module depends on {@code identity} (number parsing, an administrator's own verified number), {@code tenancy} (settings),
 * {@code reference} (enabled countries), {@code communications} (the adapter contract) and {@code audit}; none of them depends on it
 * (they reach it through {@code system.SmsSender}).
 */
@ApplicationModule(displayName = "SMS delivery")
package com.nemaz.school.sms;

import org.springframework.modulith.ApplicationModule;
