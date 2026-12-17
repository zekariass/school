/**
 * Tutor onboarding and verification (Implementation Plan M25, Database_Design §4.4 and §4.27, spec §135, Spec_Review D32, D35, D36).
 * Tutors are adults who list themselves; families will find them in the directory (M26) and message them (M27). This slice
 * is the tutor's own side and the platform's review, and it ships switched off (setting {@code tutor_directory.enabled}).
 * <ul>
 * <li><b>Onboarding:</b> a tutor profile (an adult, plain, phone-verified account that is not and never was a student), subjects,
 * languages, qualifications and a listing photo. Everything is the caller's own; nothing reaches a student, a guardian or
 * another tutor.</li>
 * <li><b>Verification:</b> per-country requirements ({@code verification_requirements}), documents of purpose
 * {@code VERIFICATION_DOC} (identity documents: the tutor and platform reviewers only, through {@code TutorMediaPolicy}; malware
 * scanned; every signed-URL read audited), a request that goes DRAFT, PENDING_REVIEW, NEEDS_INFO and VERIFIED or REJECTED, and a
 * return to review when a verified tutor changes a qualification or a document.</li>
 * <li><b>Listing review:</b> the text and photo of the first listing (and any later change) are approved by a reviewer before
 * LISTED. LISTED means approved: being found also needs VERIFIED and, from M27, a subscription.</li>
 * <li><b>Review:</b> permission {@code platform.tutors.review} (platform administrators and platform moderators): queue, one
 * request, a decision per document and qualification, the decision, the listing queue and decision, suspend and reinstate.</li>
 * <li><b>The rules themselves:</b> platform administrators only ({@code platform.tutor_requirements.manage}, D51) change which of
 * a country's requirements are mandatory and their order; an edit touches no profile or request.</li>
 * <li><b>Listing subscription (M27 part B):</b> a trial, paid periods through platform invoices (module {@code billing}), a grace and then
 * the listing is hidden; paying buys a listing, never rank. Other modules use only {@link com.nemaz.school.tutors.TutorListingStatus} and
 * {@link com.nemaz.school.tutors.TutorListingChanged}.</li>
 * </ul>
 */
@ApplicationModule(displayName = "Tutors")
package com.nemaz.school.tutors;

import org.springframework.modulith.ApplicationModule;
