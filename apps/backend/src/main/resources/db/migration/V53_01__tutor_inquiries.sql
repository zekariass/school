-- M27a · tutor inquiries: the TUTOR_INQUIRY conversation of docs/Messaging_Rules.md R14 (Database_Design §4.27, §4.11;
-- Spec_Review D32, D35, D36), the verified-adult column, the tutor terms and the family notice, reporting and retention.
--
-- Deviations from the design doc (also noted there):
--   * users.adult_confirmed_at is DERIVED by the database (refresh_adult_confirmation, called by triggers on users,
--     student_guardians and student_profiles): it is set when the account is a plain (STANDARD), not deleted account that is not
--     and never was a student profile, is not a known minor, and either has a verified phone with a date of birth showing 18 or
--     over, or holds an ACTIVE, not custody-restricted guardian link (a school verified it). It is cleared at once when that stops
--     being true (a revoked or restricted link that was the only basis, a student profile, a date of birth under 18). A guardian
--     link counts only for a relationship that implies an adult (tutor_inquiry.adult_relationships, within MOTHER, FATHER,
--     LEGAL_GUARDIAN, GRANDPARENT; never SIBLING, AUNT_UNCLE or OTHER). The
--     applications check the column AND the live floor (identity.AdultConfirmation), so a stale value can never let anyone in.
--   * conversations.school_id is NULL exactly for conversation_type TUTOR_INQUIRY (CHECK). Members and messages of such a
--     conversation have no school either; a trigger keeps every member's and message's school equal to its conversation's (the
--     composite foreign keys do not apply when the school is NULL, so a single-column foreign key to the conversation is added).
--   * conversation_members.acting_as gains TUTOR and INQUIRER, used ONLY in tutor conversations (CHECK + trigger): a member of a
--     tutor conversation is never a student profile or a managed account (refused by the database too), an inquirer must hold
--     adult_confirmed_at, and a tutor must have a tutor profile.
--   * messages of a tutor conversation are TEXT (or SYSTEM) only and never carry attachments (triggers).
--   * tutor_inquiries (as §4.27, owned by the messaging module) references users for the tutor (tutor_profiles.user_id is the
--     tutor's user id; the profile can be erased without touching the inquiry) and adds closed_reason, closed_by, the family
--     notice version the inquirer saw, client_request_id (idempotent start), contact_notice_count and updated_at.
--   * new: tutor_inquiry_notices (a message that looked like contact details or an off-platform payment: kinds only, never the
--     text), tutor_inquiry_blocks (blocks between tutors and inquirers, separate from school blocks), tutor_inquiry_flags (the
--     automated flags to the platform moderation queue, at most once per tutor, kind and week).
--   * tutor_profiles gains the moderation columns of a listing suspended by a moderation case; tutor_listing_case_suspensions holds one
--     row per suspending case.
--   * policy_documents and consent_records accept TUTOR_TERMS and TUTOR_FAMILY_NOTICE (texts in R__60, DRAFT: legal review).

-- --- the verified adult -----------------------------------------------------------------------------------------------------------

alter table users add column adult_confirmed_at timestamptz;

create function refresh_adult_confirmation(p_user uuid) returns void language plpgsql as $$
declare
	ok boolean;
begin
	-- one refresh of a person at a time: two concurrent changes (two links revoked at once) cannot both read a stale basis.
	-- Lock order: this takes only the person's users row and reads student_guardians without locking. A link change already holds
	-- its student_guardians row when its trigger gets here; no path holds a users row and then waits for a student_guardians row.
	perform 1 from users where id = p_user for update;
	select u.account_type = 'STANDARD' and u.deleted_at is null
	       and not exists (select 1 from student_profiles s where s.user_id = u.id)
	       and (u.date_of_birth is null or u.date_of_birth <= current_date - interval '18 years')
	       and ((u.phone_verified_at is not null and u.date_of_birth is not null)
	            or exists (select 1 from student_guardians g where g.guardian_id = u.id and g.status = 'ACTIVE'
	                       and not g.custody_restricted
	                       -- only relationships that imply an adult (platform setting tutor_inquiry.adult_relationships, within the floor)
	                       and g.relationship_type in ('MOTHER', 'FATHER', 'LEGAL_GUARDIAN', 'GRANDPARENT')
	                       and g.relationship_type in (select jsonb_array_elements_text(coalesce(
	                             (select value from settings where key = 'tutor_inquiry.adult_relationships' and scope_type = 'PLATFORM'),
	                             (select default_value from setting_definitions where key = 'tutor_inquiry.adult_relationships'),
	                             '["MOTHER", "FATHER", "LEGAL_GUARDIAN"]'::jsonb)))))
	  into ok
	  from users u where u.id = p_user;
	if ok is null then
		return;
	end if;
	update users set adult_confirmed_at = case when ok then coalesce(adult_confirmed_at, now()) else null end
	 where id = p_user and (adult_confirmed_at is not null) <> ok;
end
$$;

create function users_refresh_adult_confirmation() returns trigger language plpgsql as $$
begin
	perform refresh_adult_confirmation(new.id);
	return null;
end
$$;

create trigger tr_users_adult_confirmation after insert or update of phone_verified_at, date_of_birth, account_type, deleted_at
	on users for each row execute function users_refresh_adult_confirmation();

create function guardian_links_refresh_adult_confirmation() returns trigger language plpgsql as $$
begin
	if tg_op in ('UPDATE', 'DELETE') then
		perform refresh_adult_confirmation(old.guardian_id);
	end if;
	if tg_op in ('INSERT', 'UPDATE') then
		perform refresh_adult_confirmation(new.guardian_id);
	end if;
	return null;
end
$$;

create trigger tr_student_guardians_adult_confirmation
	after insert or update of status, custody_restricted, guardian_id, relationship_type or delete on student_guardians
	for each row execute function guardian_links_refresh_adult_confirmation();

create function student_profiles_refresh_adult_confirmation() returns trigger language plpgsql as $$
begin
	perform refresh_adult_confirmation(new.user_id);
	return null;
end
$$;

create trigger tr_student_profiles_adult_confirmation after insert on student_profiles
	for each row execute function student_profiles_refresh_adult_confirmation();

do $$
declare
	r record;
begin
	for r in select id from users loop
		perform refresh_adult_confirmation(r.id);
	end loop;
end
$$;

create index ix_users_adult_confirmed on users (id) where adult_confirmed_at is not null;

-- --- conversations without a school (TUTOR_INQUIRY only) ---------------------------------------------------------------------

alter table conversations drop constraint conversations_conversation_type_check;
alter table conversations add constraint conversations_conversation_type_check
  check (conversation_type in ('DIRECT', 'GROUP', 'CLASS', 'SCHOOL', 'TUTOR_INQUIRY'));

-- "DIRECT exactly when there is no group kind" becomes "DIRECT or TUTOR_INQUIRY exactly when there is no group kind"
do $$
declare
	r record;
begin
	for r in select conname from pg_constraint
	         where conrelid = 'conversations'::regclass and contype = 'c'
	           and pg_get_constraintdef(oid) like '%= (group_kind IS NULL)%' loop
		execute format('alter table conversations drop constraint %I', r.conname);
	end loop;
end
$$;
alter table conversations add constraint ck_conversations_group_kind
  check ((conversation_type in ('DIRECT', 'TUTOR_INQUIRY')) = (group_kind is null));

alter table conversations alter column school_id drop not null;
alter table conversations add constraint ck_conversations_school_only_for_tutor_inquiry
  check ((school_id is null) = (conversation_type = 'TUTOR_INQUIRY'));
alter table conversations add constraint ck_conversations_tutor_inquiry_shape
  check (conversation_type <> 'TUTOR_INQUIRY' or (class_id is null and context_student_id is null and direct_key is null
         and not safeguarded and not admin_visible and posting_policy = 'ALL_MEMBERS'));
create index ix_conversations_tutor_inquiry on conversations (activity_at desc, id desc) where conversation_type = 'TUTOR_INQUIRY';

alter table conversation_members alter column school_id drop not null;
alter table conversation_members add constraint fk_member_conversation foreign key (conversation_id) references conversations (id);
alter table conversation_members drop constraint conversation_members_acting_as_check;
alter table conversation_members add constraint conversation_members_acting_as_check
  check (acting_as in ('TEACHER', 'GUARDIAN', 'STUDENT', 'STAFF', 'TUTOR', 'INQUIRER'));
alter table conversation_members add constraint ck_member_tutor_inquiry_roles
  check ((acting_as in ('TUTOR', 'INQUIRER')) = (school_id is null));
-- a tutor conversation has exactly one inquirer and one tutor
create unique index ux_member_tutor_inquiry_role on conversation_members (conversation_id, acting_as) where school_id is null and left_at is null;
alter table conversation_members add constraint ck_member_tutor_inquiry_no_child
  check (acting_as not in ('TUTOR', 'INQUIRER') or (on_behalf_of_student_id is null and member_role = 'MEMBER'));

alter table messages alter column school_id drop not null;
alter table messages add constraint fk_message_conversation foreign key (conversation_id) references conversations (id);

create function conversation_rows_match_school() returns trigger language plpgsql as $$
declare
	conv_school uuid;
	conv_type text;
begin
	select school_id, conversation_type into conv_school, conv_type from conversations where id = new.conversation_id;
	if new.school_id is distinct from conv_school then
		raise exception 'conversation.school_mismatch' using errcode = '23514';
	end if;
	if conv_type = 'TUTOR_INQUIRY' then
		if tg_table_name = 'conversation_members' then
			-- a tutor conversation never holds a child: no student profile (now or ever), no managed account
			if exists (select 1 from users u where u.id = new.user_id
			           and (u.account_type <> 'STANDARD' or exists (select 1 from student_profiles s where s.user_id = u.id))) then
				raise exception 'tutor_inquiry.member_refused' using errcode = '23514';
			end if;
			if new.acting_as = 'INQUIRER' and not exists (select 1 from users u where u.id = new.user_id
			                                               and u.adult_confirmed_at is not null) then
				raise exception 'tutor_inquiry.member_refused' using errcode = '23514';
			end if;
			if new.acting_as = 'TUTOR' and not exists (select 1 from tutor_profiles p where p.user_id = new.user_id) then
				raise exception 'tutor_inquiry.member_refused' using errcode = '23514';
			end if;
		elsif tg_table_name = 'messages' and new.message_type not in ('TEXT', 'SYSTEM') then
			raise exception 'tutor_inquiry.text_only' using errcode = '23514';
		end if;
	end if;
	return new;
end
$$;

create trigger tr_conversation_members_school before insert or update of conversation_id, school_id, user_id, acting_as
	on conversation_members for each row execute function conversation_rows_match_school();
create trigger tr_messages_school before insert or update of conversation_id, school_id, message_type
	on messages for each row execute function conversation_rows_match_school();

create function message_attachments_not_in_tutor_inquiry() returns trigger language plpgsql as $$
begin
	if exists (select 1 from messages m where m.id = new.message_id and m.school_id is null) then
		raise exception 'tutor_inquiry.text_only' using errcode = '23514';
	end if;
	return new;
end
$$;

create trigger tr_message_attachments_tutor_inquiry before insert or update on message_attachments
	for each row execute function message_attachments_not_in_tutor_inquiry();

-- --- the inquiry ----------------------------------------------------------------------------------------------------------------

create table tutor_inquiries (                   -- one conversation opened by a verified adult with a tutor (R14)
  id                        uuid primary key default uuidv7(),
  tutor_id                  uuid not null references users,          -- tutor_profiles.user_id
  inquirer_id               uuid not null references users,
  inquirer_role             text not null check (inquirer_role in ('PARENT', 'LEARNER')),
  learner_age_band          text not null check (learner_age_band in ('PRIMARY', 'LOWER_SECONDARY', 'UPPER_SECONDARY', 'ADULT')),
  subject_name              text check (subject_name is null or char_length(subject_name) between 1 and 80),
  conversation_id           uuid not null unique references conversations,
  status                    text not null default 'OPEN' check (status in ('OPEN', 'REPLIED', 'CLOSED', 'BLOCKED')),
  closed_reason             text check (closed_reason in ('INQUIRER', 'TUTOR', 'INACTIVE', 'LISTING_SUSPENDED', 'BLOCKED')),
  closed_by                 uuid references users,
  family_notice_version_id  uuid not null references policy_versions,
  client_request_id         uuid not null,
  contact_notice_count      integer not null default 0,
  first_replied_at          timestamptz,
  closed_at                 timestamptz,
  created_at                timestamptz not null default now(),
  updated_at                timestamptz not null default now(),
  unique (inquirer_id, client_request_id),
  check (tutor_id <> inquirer_id),
  check ((inquirer_role = 'LEARNER') = (learner_age_band = 'ADULT')),
  check ((status in ('CLOSED', 'BLOCKED')) = (closed_at is not null)),
  check ((status in ('CLOSED', 'BLOCKED')) = (closed_reason is not null))
);
create unique index ux_tutor_inquiry_live on tutor_inquiries (tutor_id, inquirer_id) where status in ('OPEN', 'REPLIED');
create index ix_tutor_inquiry_inquirer on tutor_inquiries (inquirer_id, created_at desc);
create index ix_tutor_inquiry_tutor on tutor_inquiries (tutor_id, created_at desc);
create index ix_tutor_inquiry_closed on tutor_inquiries (closed_at) where closed_at is not null;
create index ix_tutor_inquiry_notice_version on tutor_inquiries (family_notice_version_id);
create index ix_tutor_inquiry_closed_by on tutor_inquiries (closed_by) where closed_by is not null;

create table tutor_inquiry_notices (             -- a message that looked like contact details, a messenger or a payment request (kinds only)
  message_id    uuid primary key references messages on delete cascade,
  inquiry_id    uuid not null references tutor_inquiries on delete cascade,
  sender_role   text not null check (sender_role in ('TUTOR', 'INQUIRER')),
  kinds         text[] not null check (cardinality(kinds) between 1 and 5
                                       and kinds <@ array['PHONE', 'EMAIL', 'LINK', 'CONTACT', 'PAYMENT']::text[]),
  created_at    timestamptz not null default now()
);
create index ix_tutor_inquiry_notices_inquiry on tutor_inquiry_notices (inquiry_id, created_at);

create table tutor_inquiry_blocks (              -- a tutor blocks a person, a person blocks a tutor (school blocks are separate)
  id              uuid not null unique default uuidv7(),
  blocker_id      uuid not null references users,
  blocked_id      uuid not null references users,
  via_inquiry_id  uuid references tutor_inquiries on delete set null,
  created_at      timestamptz not null default now(),
  primary key (blocker_id, blocked_id),
  check (blocker_id <> blocked_id)
);
create index ix_tutor_inquiry_blocks_blocked on tutor_inquiry_blocks (blocked_id);
create index ix_tutor_inquiry_blocks_inquiry on tutor_inquiry_blocks (via_inquiry_id) where via_inquiry_id is not null;

create table tutor_inquiry_flags (               -- an automated flag to the platform moderation queue: once per tutor, kind and week
  tutor_id      uuid not null references users,
  kind          text not null check (kind in ('MINOR_FIRST_REPLIES', 'CONTACT_DETAILS')),
  window_start  date not null,
  created_at    timestamptz not null default now(),
  primary key (tutor_id, kind, window_start)
);

-- --- a listing suspended by a moderation case ---------------------------------------------------------------------------------

alter table tutor_profiles
  add column moderation_case_id uuid,
  add column moderation_suspended_at timestamptz,
  add column listing_status_before_moderation text
    check (listing_status_before_moderation is null
           or listing_status_before_moderation in ('DRAFT', 'PENDING_REVIEW', 'LISTED', 'PAUSED', 'EXPIRED'));
create index ix_tutor_profiles_moderation_case on tutor_profiles (moderation_case_id) where moderation_case_id is not null;

-- every confirmed case that suspended a listing has its own row: lifting one case lifts only its row, and the listing returns only when
-- no unlifted row is left (tutor_profiles.moderation_case_id stays the evidence hold of the first case and is never overwritten)
create table tutor_listing_case_suspensions (
  tutor_id      uuid not null references users,
  case_id       uuid not null,
  suspended_at  timestamptz not null default now(),
  lifted_at     timestamptz,
  primary key (tutor_id, case_id)
);
create index ix_tutor_listing_case_suspensions_live on tutor_listing_case_suspensions (tutor_id) where lifted_at is null;

-- a tutor removed by a confirmed case cannot come back as a fresh account: keyed hashes (never the value) of the verified phone and of
-- the verification documents' checksums, per case, with the id of the dedicated key that made them; removed when the case is lifted,
-- when a platform moderator clears one, else after tutor_listing.ban_marker_retention_days
create table tutor_ban_markers (
  id           uuid primary key default uuidv7(),
  kind         text not null check (kind in ('PHONE', 'DOCUMENT')),
  key_id       text not null check (key_id ~ '^[A-Za-z0-9_-]{1,32}$'),
  marker_hash  text not null check (marker_hash ~ '^[0-9a-f]{64}$'),
  case_id      uuid not null,
  created_at   timestamptz not null default now(),
  unique (kind, key_id, marker_hash, case_id)
);
create index ix_tutor_ban_markers_lookup on tutor_ban_markers (kind, key_id, marker_hash);
create index ix_tutor_ban_markers_case on tutor_ban_markers (case_id);
create index ix_tutor_ban_markers_created on tutor_ban_markers (created_at);

-- --- tutor terms and the family notice (texts: R__60, DRAFT pending legal review) -------------------------------------------

alter table policy_documents drop constraint policy_documents_policy_type_check;
alter table policy_documents add constraint policy_documents_policy_type_check
  check (policy_type in ('TERMS', 'PRIVACY', 'ACCOUNT_PARTICIPATION', 'MEDIA_PUBLICATION', 'AI_PROCESSING',
                         'RESEARCH_ANALYTICS', 'TUTOR_TERMS', 'TUTOR_FAMILY_NOTICE'));
alter table consent_records drop constraint consent_records_consent_type_check;
alter table consent_records add constraint consent_records_consent_type_check
  check (consent_type in ('TERMS', 'PRIVACY', 'ACCOUNT_PARTICIPATION', 'MEDIA_PUBLICATION', 'AI_PROCESSING',
                          'RESEARCH_ANALYTICS', 'TUTOR_TERMS', 'TUTOR_FAMILY_NOTICE'));

-- --- retention (M21a rules): a closed inquiry and its conversation, after the period. A PLACEHOLDER pending counsel, inert while
-- governance.retention.enabled is off.
insert into retention_policies (scope_type, data_category, retention_days, action) values
  ('PLATFORM', 'TUTOR_INQUIRIES_CLOSED', 365, 'DELETE')
on conflict do nothing;
