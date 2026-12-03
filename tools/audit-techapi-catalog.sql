-- psql -X -v ON_ERROR_STOP=1 -d <database> -f tools/audit-techapi-catalog.sql
-- Run from repository root. Read-only audit; temp objects are rolled back.
BEGIN;
CREATE TEMP TABLE legacy_synthetic (
    source_item_key text, sku text, price numeric, warranty_months integer, content_hash text
);
\copy legacy_synthetic FROM 'docs/migrations/techapi-legacy-synthetic.csv' CSV HEADER

SELECT current_database() AS database_name, environment FROM catalog_environment;

-- Exact historical snapshot, source identity, SKU and commercial values are required.
-- These are synthetic-origin candidates, NOT proof of absent later independent approval.
SELECT v.variant_id,v.sku,v.price,v.warranty_months,p.source_item_key,
       CASE WHEN d.decision='APPROVED' THEN 'COMMERCIALLY_APPROVED'
            WHEN l.sku IS NOT NULL AND v.price=l.price AND v.warranty_months=l.warranty_months
                 AND v.sale_price IS NULL THEN 'LEGACY_SYNTHETIC_ORIGIN'
            ELSE 'UNKNOWN_REQUIRES_REVIEW' END AS classification,
       coalesce(d.decision,'REVIEW') AS commercial_decision,
       catalog_variant_commercially_allowed(v.variant_id,false) AS production_sellable
FROM catalog_variant_provenance p JOIN product_variant v USING(variant_id)
LEFT JOIN catalog_commercial_decision d USING(variant_id)
LEFT JOIN legacy_synthetic l ON l.source_item_key=p.source_item_key AND l.sku=v.sku
 AND EXISTS(SELECT 1 FROM catalog_import_batch b JOIN catalog_import_item i USING(batch_id)
            WHERE b.content_hash=l.content_hash AND b.source_key=p.source_key
              AND i.imported_variant_id=v.variant_id AND i.source_item_key=p.source_item_key)
WHERE p.source_key='TECHAPI_CC_BY_SA_V1' ORDER BY v.sku;

SELECT count(*) AS techapi_skus,
       count(*) FILTER (WHERE d.decision='SYNTHETIC_TEST') AS marked_synthetic,
       count(*) FILTER (WHERE d.decision='APPROVED') AS commercially_approved,
       count(*) FILTER (WHERE d.decision IS NULL OR d.decision='REVIEW') AS pending_review,
       count(*) FILTER (WHERE catalog_variant_commercially_allowed(p.variant_id,false)) AS production_sellable
FROM catalog_variant_provenance p LEFT JOIN catalog_commercial_decision d USING(variant_id)
WHERE p.source_key='TECHAPI_CC_BY_SA_V1';

-- Investigation candidates only. A technical reviewer must attest exact IDs before remediation.
SELECT s.technical_spec_id,s.variant_id,s.spec_key,s.spec_value,s.unit,s.source,s.verified_at
FROM technical_spec s
WHERE s.source IN ('TECHAPI_CC_BY_SA_V1','TECHZONE_FIXTURE_V1') AND s.verified_at IS NOT NULL
  AND EXISTS(SELECT 1 FROM catalog_import_batch b JOIN catalog_import_item i USING(batch_id)
             WHERE b.source_key=s.source AND b.collected_at=s.verified_at
               AND i.imported_variant_id=s.variant_id)
ORDER BY s.technical_spec_id;
ROLLBACK;
