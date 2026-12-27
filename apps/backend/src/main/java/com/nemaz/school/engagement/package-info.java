/**
 * Classroom engagement (Implementation Plan M6, Database_Design §4.7, §4.8, R-16, decision D2, spec §19-§23, §126):
 * point categories, the append-only points ledger with its balance projection, badges, the teacher toolkit's activity
 * templates and the points reports.
 * <ul>
 * <li><b>Ledger:</b> {@code point_transactions} is append-only; an undo is a REVERSAL row. Awards are idempotent per
 * ({@code awarded_by}, {@code client_op_id}, student). Guardians award only HOME points, in HOME categories, through an
 * ACTIVE, not custody-restricted link with {@code can_award_points}; HOME points never reach class or school totals,
 * rankings, badges or reports.</li>
 * <li><b>Projection:</b> {@code point_balances} is rebuilt per (student, year, context, class) from the ledger by an
 * idempotent listener of {@link com.nemaz.school.engagement.PointTransactionRecorded} and verified nightly.</li>
 * <li><b>Badges:</b> rules (POINTS_TOTAL, CATEGORY_TOTAL; the ATTENDANCE_STREAK hook is
 * {@link com.nemaz.school.engagement.PointsApi#grantBadge}) run on those events, over CLASS and SCHOOL points only.</li>
 * <li><b>Certificates (D75, {@code docs/Certificate_Rules.md}; ships off):</b> printable certificates of earned badges. A certificate is
 * recognition, not a credential: the API returns the data of one earned, not revoked {@code student_badges} row (and a class sheet of up
 * to 200) and the browser prints; nothing is stored, no serial number. Feature {@code certificates} (entitled on every plan), permission
 * {@code school.points.manage} for the templates and the school's own art, setting
 * {@code engagement.certificates.families_enabled} (<b>default false</b>: the student and their guardians print only after the school
 * opts in; staff always may). A template is a closed vocabulary ({@code CertificateTemplates}); the template of a badge is its own when
 * active, else the school's default, else the built-in one. The art is media purpose {@code CERTIFICATE_ART} (with a LARGE rendition),
 * read through {@code certificate_art} only ({@code CertificateArtMediaPolicy}); signature images are visible to whoever may print.
 * Texts and names never reach audit rows (ids, codes and counts only).</li>
 * <li><b>Access</b> uses {@code academic.ClassAccess} and {@code guardians.GuardianAccess}; other modules use
 * {@link com.nemaz.school.engagement.PointsApi} and the events.</li>
 * </ul>
 */
@ApplicationModule(displayName = "Engagement")
package com.nemaz.school.engagement;

import org.springframework.modulith.ApplicationModule;
