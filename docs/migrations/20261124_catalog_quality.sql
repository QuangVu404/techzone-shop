-- Apply after 20261124_catalog_governance.sql. Never rewrites existing products, SKUs or approvals.
ALTER TABLE catalog_import_batch ADD COLUMN IF NOT EXISTS normalization_version varchar(32) NOT NULL DEFAULT 'LEGACY_8B1';
ALTER TABLE catalog_import_batch DROP CONSTRAINT IF EXISTS uq_catalog_import_batch_source_hash;
ALTER TABLE catalog_import_batch ADD CONSTRAINT uq_catalog_import_batch_source_hash
 UNIQUE(source_key,content_hash,normalization_version);
ALTER TABLE catalog_variant_provenance ADD COLUMN IF NOT EXISTS source_metadata text NOT NULL DEFAULT '{}';
ALTER TABLE catalog_index_refresh ADD COLUMN IF NOT EXISTS result_note varchar(2000);

CREATE TABLE IF NOT EXISTS catalog_product_identity (
 source_key varchar(100) NOT NULL,
 product_key char(64) NOT NULL,
 product_id bigint NOT NULL REFERENCES product(product_id) ON DELETE CASCADE,
 PRIMARY KEY(source_key,product_key), UNIQUE(source_key,product_id)
);

CREATE TABLE IF NOT EXISTS catalog_image_asset (
 asset_id bigint PRIMARY KEY,
 source_key varchar(100) NOT NULL,
 source_item_key varchar(255) NOT NULL,
 source_url varchar(2000) NOT NULL,
 collected_at timestamp NOT NULL,
 content_sha256 char(64) NOT NULL UNIQUE,
 image_url varchar(2000) NOT NULL,
 media_type varchar(32) NOT NULL CHECK(media_type IN ('image/png','image/jpeg')),
 width integer NOT NULL CHECK(width>0), height integer NOT NULL CHECK(height>0),
 license_code varchar(100) NOT NULL,
 license_url varchar(2000) NOT NULL,
 attribution varchar(2000) NOT NULL,
 rights_evidence varchar(2000) NOT NULL,
 purpose varchar(32) NOT NULL CHECK(purpose IN ('PRODUCTION','SYNTHETIC_TEST')),
 reviewed_by varchar(255) NOT NULL, reviewed_at timestamp NOT NULL,
 manifest_hash char(64) NOT NULL,
 UNIQUE(source_key,source_item_key)
);
CREATE TABLE IF NOT EXISTS catalog_image_binding (
 binding_id bigint PRIMARY KEY,
 asset_id bigint NOT NULL REFERENCES catalog_image_asset(asset_id) ON DELETE CASCADE,
 product_id bigint REFERENCES product(product_id) ON DELETE CASCADE,
 variant_id bigint REFERENCES product_variant(variant_id) ON DELETE CASCADE,
 manifest_hash char(64) NOT NULL,
 reviewed_by varchar(255) NOT NULL, reviewed_at timestamp NOT NULL,
 CHECK((product_id IS NULL) <> (variant_id IS NULL)),
 UNIQUE(asset_id,product_id), UNIQUE(asset_id,variant_id)
);

CREATE OR REPLACE FUNCTION catalog_variant_commercially_allowed(id bigint, synthetic_profile boolean)
RETURNS boolean LANGUAGE sql STABLE AS $$
 SELECT
 -- Legacy TechAPI records require revalidation under the current normalization policy.
 NOT EXISTS(SELECT 1 FROM catalog_variant_provenance p JOIN catalog_import_batch b ON b.batch_id=p.last_batch_id
            WHERE p.variant_id=id AND p.source_key='TECHAPI_CC_BY_SA_V1' AND b.normalization_version<>'8B2')
 AND COALESCE(
  (SELECT d.sellable AND (d.decision='APPROVED' OR (d.decision='SYNTHETIC_TEST' AND synthetic_profile
    AND EXISTS(SELECT 1 FROM catalog_environment WHERE singleton AND environment IN ('TEST','DEMO'))))
   FROM catalog_commercial_decision d WHERE d.variant_id=id),
  NOT EXISTS(SELECT 1 FROM catalog_variant_provenance p WHERE p.variant_id=id
             AND p.source_key IN ('TECHAPI_CC_BY_SA_V1','TECHZONE_FIXTURE_V1')))
$$;
