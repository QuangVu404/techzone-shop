-- A simulated rights-review actor for a NEW, separately marked DEMO database only.
-- This is not a production rights approval or a schema migration.
DO $$
DECLARE reviewer_id bigint;
BEGIN
    IF NOT EXISTS (SELECT 1 FROM catalog_environment WHERE singleton AND environment='DEMO') THEN
        RAISE EXCEPTION 'A separate DEMO database is required';
    END IF;
    IF EXISTS (SELECT 1 FROM user_account WHERE auth_subject='image-demo-rights-reviewer') THEN
        IF NOT EXISTS (
            SELECT 1 FROM user_account a JOIN user_account_role r USING(user_id)
            WHERE a.auth_subject='image-demo-rights-reviewer' AND a.account_status='ACTIVE' AND r.role_code='STORE_MANAGER'
        ) THEN RAISE EXCEPTION 'Existing subject does not have the expected DEMO identity; inspect it'; END IF;
        RETURN;
    END IF;
    reviewer_id:=nextval('techzone_id_seq');
    INSERT INTO app_user(user_id,created_at,updated_at) VALUES(reviewer_id,now(),now());
    INSERT INTO staff(staff_id,employee_code) VALUES(reviewer_id,'IMAGE-DEMO-REVIEWER');
    INSERT INTO user_account(user_id,auth_subject,account_status) VALUES(reviewer_id,'image-demo-rights-reviewer','ACTIVE');
    INSERT INTO user_account_role(user_id,role_code) VALUES(reviewer_id,'STORE_MANAGER');
END
$$;
