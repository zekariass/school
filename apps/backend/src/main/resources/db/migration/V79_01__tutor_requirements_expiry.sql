-- Tutor verification follow-ups (D51, D58, U-62): requirements can be added and retired per country, and a requirement may carry a
-- validity period. An accepted document then gets an expiry date from the issue date the reviewer recorded.

-- A retired requirement is never deleted: it stops applying to new submissions (not asked for, not counted as missing, not required for
-- minors) and the documents already accepted for it stay on record. validity_months: null = a document never expires.
alter table verification_requirements
  add column active          boolean     not null default true,
  add column retired_at      timestamptz,
  add column validity_months smallint,
  add column created_at      timestamptz not null default now(),
  add constraint ck_verification_requirements_retired check ((active and retired_at is null) or (not active and retired_at is not null)),
  add constraint ck_verification_requirements_validity check (validity_months is null or validity_months between 1 and 120);

-- The issue date the reviewer read on the certificate and the day it stops counting (issued_on + validity_months): from expires_on on
-- the document no longer satisfies a requirement. Both are null for a requirement without a validity period and for a document not
-- accepted (a rejection, a replacement or a new attachment clears them).
alter table tutor_verification_documents
  add column issued_on date,
  add column expires_on date,
  add constraint ck_tutor_verification_documents_dates check (
    (expires_on is null or issued_on is not null) and (expires_on is null or expires_on > issued_on));
create index ix_tutor_verification_doc_expiry on tutor_verification_documents (expires_on) where expires_on is not null;

-- A request the system opened because a mandatory document expired: NEEDS_INFO with the expired document rejected (reason EXPIRED).
alter table tutor_verification_requests drop constraint tutor_verification_requests_origin_check;
alter table tutor_verification_requests
  add constraint tutor_verification_requests_origin_check check (origin in ('NEW', 'CHANGE', 'EXPIRY'));
