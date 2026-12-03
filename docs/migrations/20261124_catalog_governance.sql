-- Apply before deploying the updated application. Safe to repeat; never changes prices or stock.
CREATE TABLE IF NOT EXISTS catalog_environment (
    singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
    environment varchar(16) NOT NULL CHECK (environment IN ('PRODUCTION','TEST','DEMO'))
);
INSERT INTO catalog_environment(singleton,environment) VALUES (true,'PRODUCTION') ON CONFLICT DO NOTHING;

CREATE TABLE IF NOT EXISTS catalog_commercial_decision (
    variant_id bigint PRIMARY KEY REFERENCES product_variant(variant_id) ON DELETE CASCADE,
    decision varchar(32) NOT NULL CHECK (decision IN ('APPROVED','SYNTHETIC_TEST','REVIEW')),
    sellable boolean NOT NULL,
    reviewed_by varchar(255),
    reviewed_at timestamp,
    batch_id bigint NOT NULL REFERENCES catalog_import_batch(batch_id),
    approval_payload text NOT NULL,
    CHECK (decision <> 'APPROVED' OR (reviewed_by IS NOT NULL AND reviewed_at IS NOT NULL))
);
-- No decision for a supported feed SKU means REVIEW. Other legacy catalogue remains available.
-- A parent product can have mixed decisions: eligibility is always evaluated per variant.
CREATE OR REPLACE FUNCTION catalog_variant_commercially_allowed(id bigint, synthetic_profile boolean)
RETURNS boolean LANGUAGE sql STABLE AS $$
    SELECT COALESCE(
      (SELECT d.sellable AND (d.decision='APPROVED' OR
          (d.decision='SYNTHETIC_TEST' AND synthetic_profile AND
           EXISTS(SELECT 1 FROM catalog_environment WHERE singleton AND environment IN ('TEST','DEMO'))))
       FROM catalog_commercial_decision d WHERE d.variant_id=id),
      NOT EXISTS(SELECT 1 FROM catalog_variant_provenance p
                 WHERE p.variant_id=id AND p.source_key IN ('TECHAPI_CC_BY_SA_V1','TECHZONE_FIXTURE_V1')))
$$;

-- Explicit operator attestations only. Collection timestamps alone are NOT proof of an error.
CREATE TABLE IF NOT EXISTS catalog_verified_at_correction (
    technical_spec_id bigint PRIMARY KEY,
    expected_variant_id bigint NOT NULL,
    expected_source varchar(255) NOT NULL,
    expected_key varchar(255) NOT NULL,
    expected_value varchar(255) NOT NULL,
    expected_unit varchar(255),
    expected_verified_at timestamp NOT NULL,
    reviewed_by varchar(255) NOT NULL,
    reviewed_at timestamp NOT NULL,
    evidence text NOT NULL CHECK (length(trim(evidence)) > 0),
    applied_at timestamp
);

CREATE TABLE IF NOT EXISTS technical_spec_verification (
    technical_spec_id bigint PRIMARY KEY REFERENCES technical_spec(technical_spec_id),
    spec_key varchar(255) NOT NULL,
    spec_value varchar(255) NOT NULL,
    unit varchar(255),
    source varchar(255),
    verified_at timestamp NOT NULL,
    verified_by varchar(255) NOT NULL,
    evidence varchar(2000) NOT NULL CHECK(length(trim(evidence)) > 0)
);
