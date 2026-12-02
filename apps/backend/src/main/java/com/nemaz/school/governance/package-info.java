/**
 * Data governance (Implementation Plan M21a, spec section 131, Database_Design §4.18): retention policies as data, legal holds,
 * and data-subject requests (export and erasure) assembled from a hook in every module that holds personal data. The full rule
 * book and the checklist for other modules are in {@code README.md} next to this file.
 * <p>
 * <b>Public API (this package):</b> the SPIs other modules implement ({@link com.nemaz.school.governance.PersonalDataHook},
 * {@link com.nemaz.school.governance.RetentionPurge}, {@link com.nemaz.school.governance.SchoolRecordHolders},
 * {@link com.nemaz.school.governance.SubjectRepresentatives}, {@link com.nemaz.school.governance.IdentityVerification}) and the
 * ports they call ({@link com.nemaz.school.governance.RetentionPolicies}, {@link com.nemaz.school.governance.LegalHolds}). This
 * module depends on no module that holds personal data (only common, audit and tenancy), so that every such module can
 * implement its hooks without a cycle.
 * <p>
 * <b>Switched off:</b> {@code governance.retention.enabled} (platform or country) and {@code governance.requests.enabled}
 * (platform) default to false until counsel has reviewed the periods and the process (U-10, U-59). While off every purge job
 * does nothing and no request can be filed or downloaded; policies and holds can be prepared.
 * <p>
 * <b>Permissions:</b> {@code platform.data_governance.manage} (platform administrators) and
 * {@code school.data_governance.manage} (school administrators and the administrators above them).
 */
@ApplicationModule(displayName = "Data governance")
package com.nemaz.school.governance;

import org.springframework.modulith.ApplicationModule;
