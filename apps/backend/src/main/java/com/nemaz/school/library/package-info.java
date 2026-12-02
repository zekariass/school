/**
 * The digital library (Implementation Plan M19, Database_Design 4.23, spec sections 33 to 35, Spec_Review R-06, D33, D42, D45).
 * Shared classroom resources with an owner, a licence, a rights attestation and explicit access rules; shipped switched off
 * (feature {@code library}, entitled from SCHOOL_BASIC). Backend slice: no web or phone screens yet.
 * <ul>
 * <li><b>One predicate</b> ({@code LibraryVisibility.visible}) decides "may this user read this resource" in SQL: lists, single
 * reads, collections, the media policy, the curriculum policy and the moderation reporter check all use it, so they cannot
 * disagree. Creator, library managers ({@code school.library.manage}) and the audiences of the access rules of a PUBLISHED
 * resource (PUBLIC, SCHOOL, GRADE_LEVEL, CLASS, USER, each with roles STUDENT, TEACHER, GUARDIAN) read it; a resource a moderation
 * case hid is read by its creator only; another school's resources are invisible. Everything is live (a revoked guardian or a
 * student who left a class loses access at once).</li>
 * <li><b>Files</b> are media of purpose LIBRARY in the school's context (images, PDFs, audio; {@code LibraryMediaPolicy}); only READY
 * (scanned) files are attached; images are served as variants only; the <em>original</em> of a document or audio file is signed
 * only where the licence and the owner allow downloading ({@code MediaPurposePolicy.canReadOriginal}); otherwise a reader gets the
 * preview rendition. No hosted video (D33): video and other web content are links (http or https only).</li>
 * <li><b>Licence and rights (spec section 35):</b> publishing needs a known licence and the attestation of who may share the work;
 * only an open licence can make a file downloadable or public.</li>
 * <li><b>Browse and search</b> by grade, subject, category, type, language, curriculum objective (through
 * {@link com.nemaz.school.curriculum.CurriculumTagging}; this module's policy bean answers for LIBRARY_RESOURCE) and a trigram title
 * search, keyset paged.</li>
 * <li><b>Takedown:</b> a school manager takes a resource down with a reason; the moderation SPIs ({@code LibraryModeration}) let
 * people report it, a copyright report hides it until the case is decided, and a decision to hide or remove keeps the original.
 * Deleting a resource a case concerns keeps its file and tags as evidence.</li>
 * </ul>
 * Titles, descriptions, links and reasons are never in audit rows, events, logs or notifications (the module sends none).
 * See {@code README.md} and {@code docs/as-built/M19.md}.
 */
@ApplicationModule(displayName = "Library")
package com.nemaz.school.library;

import org.springframework.modulith.ApplicationModule;
