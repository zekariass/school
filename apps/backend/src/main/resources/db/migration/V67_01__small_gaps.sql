-- Small gaps of the tutor marketplace (docs/as-built/MK-small-gaps.md).
--
-- tutoring_bookings.reschedule_count   how many times platform operations moved a CONFIRMED lesson to another start (same length, the
--                                      tutor's availability, one row lock): at most five, so a loop of corrections ends. The reminder
--                                      notices use it in their once-only key, so a moved lesson is reminded again for its new time.
--                                      The moves themselves are audit rows (ids, instants and a reason code), never text.
-- tutoring_bookings.free_cancel_until  the last instant of the family's free cancellation (a full refund), stored when the lesson is paid
--                                      (the start less tutoring.cancel_free_hours then) and kept the LATER of itself and the recomputed
--                                      value when operations move the lesson: a move never shortens the family's free cancellation.
--                                      A row without a value (a lesson paid before this column, never moved) reads as the start less
--                                      the setting, exactly what a backfill would write, so no row is touched here.

alter table tutoring_bookings add column reschedule_count integer not null default 0;
alter table tutoring_bookings add constraint ck_tutoring_bookings_reschedule_count check (reschedule_count between 0 and 5) not valid;
alter table tutoring_bookings validate constraint ck_tutoring_bookings_reschedule_count;

alter table tutoring_bookings add column free_cancel_until timestamptz;
