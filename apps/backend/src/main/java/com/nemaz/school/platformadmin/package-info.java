/**
 * Platform administration (Implementation Plan M13d, {@code docs/Safeguarding_Rules.md} S7): the support view and the system
 * health overview. (Account search, lock and unlock live in {@code identity}, the audit viewer in {@code audit}.)
 * <ul>
 * <li><b>Support view</b> ({@code platform.support.view}: platform administrators and support agents): a read-only window on ONE
 * account, opened with a reason code and a mandatory reason of 10 to 500 characters, for at most
 * {@code school.support.session-minutes} (default 30, never more than 60, never extended: a new window needs a new reason).
 * Only the agent who opened it reads it, while it is open and not expired; anything else is 404, the same for an expired,
 * closed, unknown or somebody else's session. No session on oneself or on platform staff (a role at PLATFORM or COUNTRY
 * scope). Every open, read, refusal and close is an audit row ({@code support.*}, ids and codes only, never the reason text);
 * the reason text is in {@code support_access_sessions}, which platform administrators list with {@code audit.read}.</li>
 * <li><b>What the view contains is an allowlist</b> ({@code SupportModels.SupportAccountView}; {@code SupportAccountSchemaTest}
 * fails on any new field): the account's status and masked contacts, school memberships with role codes (a guardian's children
 * only as counts per link status, never names or ids), devices without tokens or addresses, the account's recent audit actions
 * without ip, user agent, changes or metadata (safeguarding and support actions excluded), notification delivery statuses
 * without title, body or data, and the lock state with the latest reason code (never the note). Never messages, posts,
 * portfolio, announcements, incidents, cases, consent notes, attendance notes, children's names or secrets.</li>
 * <li><b>System health</b> ({@code platform.health.read}: platform administrators): readiness of the database, Redis and the
 * object store (UP or DOWN only), the last run of every scheduled job ({@code system.ScheduledJobs}), incomplete event
 * publications, failed notification deliveries per channel and failed imports, as counts: no personal data, no ids.</li>
 * </ul>
 * Reads of other modules' tables are read-only aggregate SQL with explicit column lists, concentrated in
 * {@code SupportAccountQueries} and {@code PlatformHealthService} so that what leaves the platform is reviewable in one place.
 */
@ApplicationModule(displayName = "Platform administration")
package com.nemaz.school.platformadmin;

import org.springframework.modulith.ApplicationModule;
