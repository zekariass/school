-- M15b: partial index for the outbox's once-a-minute resubmission read (EventPublicationMaintenance.resubmitIncomplete).
-- The read asks for the incomplete or PROCESSING publications, `completion_date is null or status = 'PROCESSING'`, oldest first; this
-- index holds exactly those rows, so the read touches a handful of index entries however many completed rows wait for the nightly
-- purge (retention P7D). Load test: 62,000 rows, 5,351 buffers and 12 ms without it, one buffer and 0.01 ms with it.
-- The predicate follows Spring Modulith's IncompleteEventPublications query (JDBC repository, v2 layout); EventPublicationIndexTest
-- checks the planner can serve that query from the index.
create index event_publication_incomplete_idx on event_publication (publication_date)
  where completion_date is null or status = 'PROCESSING';
