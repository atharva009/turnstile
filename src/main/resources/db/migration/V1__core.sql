-- Turnstile core schema (Phase M2).
-- Source: docs/design/DESIGN-CONTEXT.md section 5.1 (the design DDL), simplified
-- by decision D2 (docs/DECISIONS.md): no blocked/releasing/resume_state/
-- released_at/released_by columns, no source/bypass/revived_from_suspect
-- columns, no 'waiting' status, no ops_log or alerts tables. The initial
-- lifecycle state 'new' comes from data/transitions/states.json.

CREATE TABLE purchases (
  purchase_key     text PRIMARY KEY,
  admitted         boolean NOT NULL DEFAULT false,
  out_of_scope     boolean NOT NULL DEFAULT false,
  current_state    text NOT NULL DEFAULT 'new',
  claimed_by       text,
  lease_expires_at timestamptz,
  claim_version    bigint NOT NULL DEFAULT 0,
  CONSTRAINT purchases_admitted_xor_out_of_scope CHECK (NOT (admitted AND out_of_scope))
);

CREATE TABLE event_queue (
  seq              bigserial NOT NULL UNIQUE,
  event_id         text PRIMARY KEY,
  purchase_key     text REFERENCES purchases(purchase_key),
  type             text NOT NULL,
  stripe_created   bigint NOT NULL,
  api_version      text,
  livemode         boolean NOT NULL,
  payload          jsonb NOT NULL,
  received_at      timestamptz NOT NULL DEFAULT now(),
  status           text NOT NULL
                   CONSTRAINT event_queue_status_check
                   CHECK (status IN ('pending','held','delivered','rejected')),
  reason           text
                   CONSTRAINT event_queue_reason_check
                   CHECK (reason IN (
                     'wrong mode',
                     'event type out of scope',
                     'no PaymentIntent yet',
                     'purchase out of scope',
                     'purchase never admitted',
                     'unplaceable: machine suspect',
                     'order service unreachable',
                     'premature: awaiting predecessor')),
  attempt          int NOT NULL DEFAULT 0,
  next_attempt_at  timestamptz NOT NULL DEFAULT now(),
  held_since       timestamptz,
  delivered_at     timestamptz,
  -- Held and rejected rows must say why. Pending and delivered rows may keep a
  -- reason as history (D3, D19).
  CONSTRAINT event_queue_reason_required CHECK (status NOT IN ('held','rejected') OR reason IS NOT NULL)
);

CREATE INDEX eq_claim  ON event_queue (purchase_key, status, received_at, seq);
CREATE INDEX eq_due    ON event_queue (status, next_attempt_at);
CREATE INDEX eq_reason ON event_queue (reason, received_at);

-- The record of rejected, held and otherwise annotated events (D2: a view over
-- event_queue only; ops_log was removed).
CREATE VIEW turnstile_record AS
  SELECT received_at AS at, purchase_key, event_id, type, status, reason
  FROM event_queue
  WHERE reason IS NOT NULL;
