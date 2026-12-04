-- Optional, consented FR06 signals for UC12; never changes catalog, orders or stock.
CREATE TABLE IF NOT EXISTS personalization_profile (
 customer_id bigint PRIMARY KEY REFERENCES customer(customer_id) ON DELETE CASCADE,
 enabled boolean NOT NULL DEFAULT false,
 consented_at timestamp,
 updated_at timestamp NOT NULL,
 purpose varchar(32) NOT NULL DEFAULT 'LIVE',
 CONSTRAINT ck_personalization_purpose CHECK (purpose IN ('LIVE','SYNTHETIC_TEST')),
 CONSTRAINT ck_personalization_consent CHECK (NOT enabled OR consented_at IS NOT NULL)
);
ALTER TABLE interaction_event ADD COLUMN IF NOT EXISTS event_key varchar(36);
CREATE UNIQUE INDEX IF NOT EXISTS uq_interaction_customer_event_key ON interaction_event(customer_id,event_key) WHERE event_key IS NOT NULL;
CREATE INDEX IF NOT EXISTS ix_interaction_personalization_recent ON interaction_event(customer_id,consent_scope,occurred_at DESC);
COMMENT ON TABLE personalization_profile IS 'Opt-in UC12 only. Revocation removes owned PERSONALIZATION events; purchases are read only after consent from CONFIRMED orders. Synthetic profiles/cohorts are TEST/DEMO only. No customer identifiers are accepted from the UI.';
COMMENT ON TABLE interaction_event IS 'Bounded, deduplicated VIEW/ADD_TO_CART signals for opted-in UC12 users. Server timestamps, fixed sources, no raw queries/media. Real purchases are derived from confirmed order lines, never client-reported or fabricated by demo fixtures.';
