-- Explicit, reviewed correction only. No blanket timestamp repair.
-- Run against the reviewed database with psql -X -v ON_ERROR_STOP=1 -1 -f ...
-- An empty correction allowlist changes nothing. Preserve intentional attestations.
WITH reviewed AS MATERIALIZED (
    SELECT s.technical_spec_id
    FROM technical_spec s
    JOIN catalog_verified_at_correction c USING (technical_spec_id)
    JOIN user_account a ON a.auth_subject = c.reviewed_by
    WHERE c.applied_at IS NULL
      AND a.account_status = 'ACTIVE'
      AND EXISTS (SELECT 1 FROM user_account_role r
                  WHERE r.user_id = a.user_id
                    AND r.role_code IN ('TECHNICIAN', 'STORE_MANAGER'))
      AND c.reviewed_at <= (CURRENT_TIMESTAMP AT TIME ZONE 'UTC')
      AND length(btrim(c.evidence)) > 0
      AND s.variant_id = c.expected_variant_id
      AND s.source = c.expected_source
      AND s.spec_key = c.expected_key
      AND s.spec_value = c.expected_value
      AND s.unit IS NOT DISTINCT FROM c.expected_unit
      AND s.verified_at = c.expected_verified_at
      AND NOT EXISTS (SELECT 1 FROM technical_spec_verification v
                      WHERE v.technical_spec_id = s.technical_spec_id)
    FOR UPDATE OF s, c
), cleared AS (
    UPDATE technical_spec s SET verified_at = NULL
    FROM reviewed r WHERE s.technical_spec_id = r.technical_spec_id
    RETURNING s.technical_spec_id
)
UPDATE catalog_verified_at_correction c
SET applied_at = CURRENT_TIMESTAMP AT TIME ZONE 'UTC'
FROM cleared s WHERE c.technical_spec_id = s.technical_spec_id;
