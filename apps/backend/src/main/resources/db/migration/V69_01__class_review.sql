-- MK class review · tutor marketplace: a group class (and its image) is reviewed on its own (docs/Spec_Review.md D67, docs/as-built/MK-class-review.md,
-- docs/Database_Design.md "As built (MK class review)"). Provisional version number (renumbered in merge order if another migration lands first).
--
-- tutoring_group_classes   content_rev goes up every time the words or the image change or the class is submitted; approved_rev is the revision
--                          a reviewer approved (a PUBLISHED class always has approved_rev = content_rev: a change sends it back to
--                          PENDING_REVIEW, where only the class is hidden, never the tutor's listing); reason_code, reviewed_by and
--                          reviewed_at say how the last decision went (the code is what the tutor sees; a reviewer's note does not exist).
-- Nothing here stores a word of a class: the title and description stay in their own columns.

alter table tutoring_group_classes add column content_rev int not null default 1 check (content_rev >= 1);
alter table tutoring_group_classes add column approved_rev int check (approved_rev is null or approved_rev >= 1);
alter table tutoring_group_classes add column reason_code text check (reason_code is null
  or reason_code in ('INCOMPLETE', 'UNREADABLE', 'NOT_ACCEPTED', 'IMAGE_NOT_ACCEPTED', 'OTHER'));
alter table tutoring_group_classes add column reviewed_by uuid references users (id);
alter table tutoring_group_classes add column reviewed_at timestamptz;

-- what the listing approvals had published so far is approved at the revision it has now
update tutoring_group_classes set approved_rev = content_rev where status = 'PUBLISHED' or (status = 'ARCHIVED' and published_at is not null);

alter table tutoring_group_classes add constraint ck_tutoring_group_classes_approved
  check (status <> 'PUBLISHED' or approved_rev = content_rev);

-- the reviewers' queue: classes waiting, oldest first
create index ix_tutoring_group_classes_review on tutoring_group_classes (submitted_at, id) where status = 'PENDING_REVIEW' and erased_at is null;
