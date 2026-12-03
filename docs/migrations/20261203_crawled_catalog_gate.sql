-- Ensure every provenance-backed imported SKU requires an explicit commercial decision.
CREATE OR REPLACE FUNCTION catalog_variant_commercially_allowed(id bigint, synthetic_profile boolean)
RETURNS boolean LANGUAGE sql STABLE AS $$
 SELECT
 NOT EXISTS(SELECT 1 FROM catalog_variant_provenance p JOIN catalog_import_batch b ON b.batch_id=p.last_batch_id
            WHERE p.variant_id=id AND p.source_key IN ('TECHZONE_TGDD_V1','TECHAPI_CC_BY_SA_V1') AND b.normalization_version<>'8B2')
 AND COALESCE(
  (SELECT d.sellable AND (d.decision='APPROVED' OR (d.decision='SYNTHETIC_TEST' AND synthetic_profile
    AND EXISTS(SELECT 1 FROM catalog_environment WHERE singleton AND environment IN ('TEST','DEMO'))))
   FROM catalog_commercial_decision d WHERE d.variant_id=id),
  NOT EXISTS(SELECT 1 FROM catalog_variant_provenance p WHERE p.variant_id=id))
$$;
