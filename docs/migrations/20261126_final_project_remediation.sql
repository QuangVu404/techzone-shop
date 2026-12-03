-- FPA-06. Apply after 20261125_backend_baseline.sql. Idempotent; never replace a historical recipient.
BEGIN;
DO $$
DECLARE c record;
BEGIN
 FOR c IN SELECT conname FROM pg_constraint
  WHERE conrelid='confirmation_notification'::regclass AND contype='c'
    AND pg_get_constraintdef(oid) LIKE '%notification_status%'
    AND pg_get_constraintdef(oid) LIKE '%PENDING%' AND pg_get_constraintdef(oid) LIKE '%SENT%'
 LOOP EXECUTE format('ALTER TABLE confirmation_notification DROP CONSTRAINT %I',c.conname); END LOOP;
END $$;
ALTER TABLE confirmation_notification ADD CONSTRAINT ck_confirmation_notification_status
 CHECK(notification_status IN ('PENDING','SENT','FAILED'));
UPDATE confirmation_notification SET notification_status='FAILED',last_error='INVALID_RECIPIENT'
 WHERE notification_status='PENDING' AND (recipient_email IS NULL OR recipient_email !~ '[^[:space:]]');
-- Other malformed historical recipients become FAILED on their next bounded dispatch.
-- FAILED is terminal for automatic dispatch. Recovery requires a reviewed, explicit correction
-- to this row and requeue with the SAME delivery_key; never copy current app_user.email automatically.
COMMIT;
