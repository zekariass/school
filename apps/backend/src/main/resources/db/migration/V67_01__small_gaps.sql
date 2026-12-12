-- Small gaps of the tutor marketplace (docs/as-built/MK-small-gaps.md).
--
-- tutoring_bookings.reschedule_count   how many times platform operations moved a CONFIRMED lesson to another start (same length, the
--                                      tutor's availability, one row lock): at most five, so a loop of corrections ends. The reminder
--                                      notices use it in their once-only key, so a moved lesson is reminded again for its new time.
--                                      The moves themselves are audit rows (ids, instants and a reason code), never text.

alter table tutoring_bookings add column reschedule_count integer not null default 0 check (reschedule_count between 0 and 5);
