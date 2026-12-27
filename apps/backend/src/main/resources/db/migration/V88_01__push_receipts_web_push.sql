-- Push completion: Expo delivery receipts and browser (Web Push) subscriptions.
--
--   * notification_deliveries keeps the Expo ticket id in provider_message_id (as before); a recurring job asks Expo for the
--     receipt about 15 minutes later and records DELIVERED or a final error. receipt_state is NULL while a receipt is awaited,
--     OK / ERROR once Expo answered, EXPIRED when Expo's 24 hour receipt lifetime ended without an answer (the delivery stays
--     SENT: accepted, outcome unknown). receipt_checked_at spaces out the polls. A FAILED row with receipt_state ERROR is final
--     and never retried by the retry job; a rate-limit error leaves receipt_state NULL so the retry job sends it again.
--   * push_devices gets the two keys of a browser subscription (RFC 8291): web_p256dh (the browser's public key) and web_auth
--     (its 16 byte authentication secret). The subscription's endpoint URL is push_token, a capability like any push token.
--     A WEBPUSH row that exists today has no keys and could never be sent to: it is revoked here.
update push_devices set revoked_at = now() where provider = 'WEBPUSH' and revoked_at is null;

alter table push_devices
  add column web_p256dh text,
  add column web_auth   text,
  add constraint ck_push_devices_web_keys check (
    (provider = 'WEBPUSH' and web_p256dh is not null and web_auth is not null)
    or (provider <> 'WEBPUSH' and web_p256dh is null and web_auth is null)
    or revoked_at is not null);

alter table notification_deliveries
  add column receipt_state      text check (receipt_state in ('OK', 'ERROR', 'EXPIRED')),
  add column receipt_checked_at timestamptz;

create index ix_deliveries_receipts on notification_deliveries (sent_at)
  where status = 'SENT' and provider = 'EXPO' and receipt_state is null and provider_message_id is not null;
