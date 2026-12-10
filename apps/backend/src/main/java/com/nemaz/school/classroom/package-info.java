/**
 * The online classroom core (M45; {@code docs/Tutor_Marketplace.md} sections 4.5 and 7, decisions D56, D57, D62): live lessons
 * between adult tutors and children through a third-party video provider (Cloudflare RealtimeKit when deployed, a simulated
 * provider in local development and tests). Rules: {@code README.md} in this package.
 * <ul>
 * <li><b>Owners decide who may join.</b> A module that owns a lesson (M46 bookings, M47 group sessions) registers a
 * {@link com.nemaz.school.classroom.ClassroomOwnerPolicy} for its owner type, authorizes its own HTTP call and then asks
 * {@link com.nemaz.school.classroom.Classroom#join}; the classroom asks the policy again ({@code mayJoin}) and refuses outside the
 * join window, so it never trusts a caller blindly.</li>
 * <li><b>Rooms and seats are created by the backend only, lazily at the first join.</b> One seat per (room, person, role); the
 * provider sees only a random seat reference and the first name the owner supplied.</li>
 * <li><b>Tokens are returned once and kept nowhere</b>: not in a table, a log, an audit row, an event or an error. They expire
 * 15 minutes after the lesson's end.</li>
 * <li><b>Presence comes only from verified provider notices</b> (RSA signature over the raw body, once per event id) and from the
 * provider's session report; usage and the estimated cost are for reports only: nothing is ever charged or deducted from
 * them.</li>
 * </ul>
 * Depends on {@code tenancy} (settings), {@code audit}, {@code governance} (the data-subject hook) and the shared kernel; no
 * module depends on it yet (owners arrive with M46).
 */
@ApplicationModule(displayName = "Online classroom")
package com.nemaz.school.classroom;

import org.springframework.modulith.ApplicationModule;
