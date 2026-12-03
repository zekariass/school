-- M41 · report cards and transcripts, backend slice (Database_Design §4.32 "As built (M41)").
--
-- A report card or a transcript is an ISSUED DOCUMENT: a snapshot of published results taken when it was prepared, the PDF rendered
-- from that snapshot, and the keyed hash of the verification token printed on it. Nothing of it is ever edited: a correction is a new
-- document that supersedes the old one, or a revocation.
--
-- Guarantees that live in the database, not only in the service:
--   * what a document says (snapshot, hash, student, scope, who prepared it) can never be updated;
--   * the values written when it is issued (verification hash, PDF hash, signer, issue time) are written once;
--   * the status only moves forward (PENDING_SIGNATURE to ISSUED or CANCELLED; ISSUED to SUPERSEDED or REVOKED; SUPERSEDED to REVOKED);
--   * a transcript is signed by a second person (signer differs from preparer);
--   * at most one issued and one waiting report card per student, class and period (two issuers cannot make two cards);
--   * a document is deleted only by a retention or erasure transaction (the transaction-local hatch).

-- Layouts as data (D42): a country template or the generic one (country_code null). The layout holds how the page is built (columns,
-- rows, decimals, calendar, authority lines), never a text in a language (labels come from the message bundles).
create table report_card_templates (
  id               uuid primary key default uuidv7(),
  country_code     char(2) references countries,           -- null = the generic template of countries without their own
  code             text not null,                          -- stable key of a template (the seed's upsert key)
  document_type    text not null check (document_type in ('REPORT_CARD', 'TRANSCRIPT')),
  name             text not null,
  template_version int not null default 1 check (template_version > 0),
  layout           jsonb not null check (jsonb_typeof(layout) = 'object'),
  shows_rank       boolean not null default false,
  is_active        boolean not null default true,
  -- std
  created_at       timestamptz not null default now(),
  updated_at       timestamptz not null default now()
);
create unique index ux_report_card_templates_code on report_card_templates (coalesce(country_code, '--'), code);
create index ix_report_card_templates_country on report_card_templates (country_code) where country_code is not null;

-- The next number of a school's transcripts: a locked row, never reused.
create table transcript_counters (
  school_id  uuid primary key references schools,
  last_value bigint not null check (last_value >= 0)
);

create table school_documents (
  id                  uuid primary key default uuidv7(),
  school_id           uuid not null references schools,
  student_id          uuid not null references student_profiles,
  document_type       text not null check (document_type in ('REPORT_CARD', 'TRANSCRIPT')),
  serial_no           text,                                  -- transcripts: numbered per school
  class_id            uuid,                                  -- report cards only
  academic_period_id  uuid,                                  -- report cards only
  purpose             text check (purpose is null or purpose in ('TRANSFER', 'STUDENT_COPY', 'SCHOLARSHIP', 'OTHER')),
  template_id         uuid not null references report_card_templates,
  template_version    int not null,
  language_code       text not null,
  snapshot            text not null check (snapshot is json object), -- exactly the bytes that content_sha256 covers
  content_sha256      text not null check (content_sha256 ~ '^[0-9a-f]{64}$'),
  status              text not null check (status in ('PENDING_SIGNATURE', 'ISSUED', 'SUPERSEDED', 'REVOKED', 'CANCELLED')),
  verification_hash   text check (verification_hash is null or verification_hash ~ '^[0-9a-f]{64}$'),
  verification_key_id text,
  media_id            uuid references media,                 -- the PDF (purpose REPORT, read through this row only)
  pdf_sha256          text check (pdf_sha256 is null or pdf_sha256 ~ '^[0-9a-f]{64}$'),
  prepared_by         uuid not null references users,
  prepared_at         timestamptz not null,
  signed_by           uuid references users,
  signer_name         text,                                  -- as printed on the document
  issued_at           timestamptz,
  issued_on           date,                                  -- the school-local date of issue (what the verification page says)
  replaces_id         uuid references school_documents,
  ended_at            timestamptz,
  ended_by            uuid references users,
  end_reason_code     text check (end_reason_code is null or end_reason_code in
                        ('CORRECTION', 'ISSUED_IN_ERROR', 'FRAUD', 'REPLACED', 'WITHDRAWN', 'OTHER')),
  foreign key (class_id, school_id) references classes (id, school_id),
  foreign key (academic_period_id, school_id) references academic_periods (id, school_id),
  check ((document_type = 'REPORT_CARD') = (class_id is not null and academic_period_id is not null)),
  check ((document_type = 'TRANSCRIPT') = (serial_no is not null and purpose is not null)),
  check (signed_by is null or signed_by <> prepared_by),
  check (status not in ('ISSUED', 'SUPERSEDED') or (verification_hash is not null and issued_at is not null and issued_on is not null)),
  check (status <> 'PENDING_SIGNATURE' or (verification_hash is null and issued_at is null and media_id is null and signed_by is null)),
  check (document_type <> 'TRANSCRIPT' or status in ('PENDING_SIGNATURE', 'CANCELLED') or signed_by is not null or issued_at is null),
  -- std
  created_at          timestamptz not null default now(),
  updated_at          timestamptz not null default now(),
  version             int not null default 0
);
create unique index ux_school_documents_verification on school_documents (verification_hash) where verification_hash is not null;
create unique index ux_school_documents_serial on school_documents (school_id, serial_no) where serial_no is not null;
create unique index ux_report_card_issued on school_documents (student_id, class_id, academic_period_id)
  where document_type = 'REPORT_CARD' and status = 'ISSUED';
create unique index ux_report_card_pending on school_documents (student_id, class_id, academic_period_id)
  where document_type = 'REPORT_CARD' and status = 'PENDING_SIGNATURE';
create index ix_school_documents_registry on school_documents (school_id, prepared_at desc, id desc);
create index ix_school_documents_student on school_documents (student_id, school_id, status);
create index ix_school_documents_class on school_documents (class_id, academic_period_id) where class_id is not null;
create index ix_school_documents_period on school_documents (academic_period_id, school_id) where academic_period_id is not null;
create index ix_school_documents_media on school_documents (media_id) where media_id is not null;
create index ix_school_documents_template on school_documents (template_id);
create index ix_school_documents_preparer on school_documents (prepared_by);
create index ix_school_documents_signer on school_documents (signed_by) where signed_by is not null;
create index ix_school_documents_ender on school_documents (ended_by) where ended_by is not null;
create index ix_school_documents_replaces on school_documents (replaces_id) where replaces_id is not null;

create function school_documents_immutable() returns trigger language plpgsql as $$
begin
  if tg_op = 'DELETE' then
    if coalesce(current_setting('school.retention_purge', true), '') = 'on' then
      return old;
    end if;
    raise exception 'school_documents rows are deleted only by retention or erasure';
  end if;
  if (new.id, new.school_id, new.student_id, new.document_type, new.serial_no, new.class_id, new.academic_period_id, new.purpose,
      new.template_id, new.template_version, new.language_code, new.snapshot, new.content_sha256, new.prepared_by, new.prepared_at,
      new.replaces_id)
     is distinct from
     (old.id, old.school_id, old.student_id, old.document_type, old.serial_no, old.class_id, old.academic_period_id, old.purpose,
      old.template_id, old.template_version, old.language_code, old.snapshot, old.content_sha256, old.prepared_by, old.prepared_at,
      old.replaces_id) then
    raise exception 'an issued document is never edited: supersede or revoke it';
  end if;
  if (old.verification_hash is not null and new.verification_hash is distinct from old.verification_hash)
     or (old.verification_key_id is not null and new.verification_key_id is distinct from old.verification_key_id)
     or (old.pdf_sha256 is not null and new.pdf_sha256 is distinct from old.pdf_sha256)
     or (old.signed_by is not null and new.signed_by is distinct from old.signed_by)
     or (old.signer_name is not null and new.signer_name is distinct from old.signer_name)
     or (old.issued_at is not null and new.issued_at is distinct from old.issued_at)
     or (old.issued_on is not null and new.issued_on is distinct from old.issued_on)
     or (old.media_id is not null and new.media_id is not null and new.media_id is distinct from old.media_id) then
    raise exception 'the issue values of a document are written once';
  end if;
  if new.status is distinct from old.status and not (
       (old.status = 'PENDING_SIGNATURE' and new.status in ('ISSUED', 'CANCELLED'))
       or (old.status = 'ISSUED' and new.status in ('SUPERSEDED', 'REVOKED'))
       or (old.status = 'SUPERSEDED' and new.status = 'REVOKED')) then
    raise exception 'a document status only moves forward';
  end if;
  return new;
end;
$$;
create trigger tr_school_documents_immutable before update or delete on school_documents
  for each row execute function school_documents_immutable();

-- A student's or guardian's request for a transcript.
create table transcript_requests (
  id           uuid primary key default uuidv7(),
  school_id    uuid not null references schools,
  student_id   uuid not null references student_profiles,
  requested_by uuid not null references users,
  purpose      text not null check (purpose in ('TRANSFER', 'STUDENT_COPY', 'SCHOLARSHIP', 'OTHER')),
  status       text not null default 'OPEN' check (status in ('OPEN', 'FULFILLED', 'DECLINED')),
  requested_at timestamptz not null,
  decided_by   uuid references users,
  decided_at   timestamptz,
  document_id  uuid references school_documents on delete set null,
  decline_reason_code text check (decline_reason_code is null or decline_reason_code in
                 ('NO_PUBLISHED_RESULTS', 'DUPLICATE', 'CONTACT_SCHOOL', 'OTHER')),
  check ((status = 'OPEN') = (decided_at is null))
);
create unique index ux_transcript_requests_open on transcript_requests (school_id, student_id) where status = 'OPEN';
create index ix_transcript_requests_school on transcript_requests (school_id, status, requested_at desc, id desc);
create index ix_transcript_requests_student on transcript_requests (student_id, school_id);
create index ix_transcript_requests_requester on transcript_requests (requested_by);
create index ix_transcript_requests_decider on transcript_requests (decided_by) where decided_by is not null;
create index ix_transcript_requests_document on transcript_requests (document_id) where document_id is not null;

-- A placeholder platform default, long on purpose and not legally reviewed; nothing is purged while governance.retention.enabled is off.
insert into retention_policies (scope_type, data_category, retention_days, action) values
  ('PLATFORM', 'SCHOOL_DOCUMENTS', 9125, 'DELETE')
on conflict (data_category) where scope_type = 'PLATFORM' do nothing;
