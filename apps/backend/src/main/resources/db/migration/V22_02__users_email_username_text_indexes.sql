-- M15b: indexes for the e-mail and username lookups of sign-in.
-- users.email and users.username are citext (unique indexes on the citext value); the JPA lookups (UserRepository.findByEmail,
-- findByUsername, findActiveByVerifiedEmail) bind the value as text, so the predicate is `(email)::text = $1`. These two partial
-- expression indexes are on that exact expression, so password sign-in with an e-mail or username, e-mail one-time codes and
-- invitation lookups are index lookups: load test on 36,000 users, 0.145 ms against 8.5 ms. The application lower-cases the
-- identifier first, so the comparison keeps its meaning. UserLookupIndexTest checks the planner uses them.
create index ix_users_email_text on users ((email::text)) where email is not null;
create index ix_users_username_text on users ((username::text)) where username is not null;
