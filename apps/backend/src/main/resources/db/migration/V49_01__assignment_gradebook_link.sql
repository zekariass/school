-- The link from an assignment to the gradebook (M17/M18). assessments.assignment_id and its unique index exist since the grading
-- migration; this adds the foreign key it was waiting for, and remembers whether the assessment was made from the assignment (then
-- it may go with it while it holds no mark) or already existed (then it always stays).
alter table assessments add column created_from_assignment boolean not null default false;

alter table assessments add constraint fk_assessments_assignment
  foreign key (assignment_id, school_id) references assignments (id, school_id) on delete set null (assignment_id);
