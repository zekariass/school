/**
 * Machine translation of the text teachers and schools write for families (decisions D5 and, proposed, D76; spec §32, §71).
 * <ul>
 * <li><b>Provider:</b> {@link com.nemaz.school.translation.TranslationProvider}, chosen by {@code school.translation.provider}
 * ({@code none} by default, {@code google}: Cloud Translation Basic v2, {@code openai}: Chat Completions with {@code store:
 * false}); keys only from the environment, checked by {@code DeploymentConfigValidator}.</li>
 * <li><b>One path:</b> {@link com.nemaz.school.translation.ContentTranslator} holds the target-language rule (the school's country
 * languages, D42), the masking of students' names, e-mail addresses and phone-like numbers, the cache
 * ({@code content_translations}) and the per-user and per-school limits (both fail closed: provider calls cost money). The owning
 * module (feed, messaging, communications, calendar, assignments) decides with its own read rule that the caller may read the
 * item, and which students tied to the item are masked; this module never decides who may read what.</li>
 * <li><b>Never</b> children's own work (portfolios), safeguarding or moderation text, parent meetings, personal events or the
 * messages of a DIRECT conversation between an adult and a student. The text never reaches logs, events, audit rows or
 * notifications ({@code TranslationNoTextLeakTest}).</li>
 * </ul>
 * Depends on {@code tenancy} (country, settings, features) and {@code system} (rate limits); every area module depends on it.
 */
@ApplicationModule(displayName = "Translation")
package com.nemaz.school.translation;

import org.springframework.modulith.ApplicationModule;
