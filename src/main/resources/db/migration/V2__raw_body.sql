-- Turnstile Phase M4: the exact bytes of the Stripe event, for C7.
-- event_queue.payload is jsonb, which normalises key order and whitespace, so it
-- cannot give back the body Stripe signed. C7 forwards raw_body unchanged.
-- Nullable only because rows written before this migration have no raw body;
-- ingest always fills it.
ALTER TABLE event_queue ADD COLUMN raw_body bytea;
