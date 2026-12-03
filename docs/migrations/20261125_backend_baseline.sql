-- 8B.3: apply after governance and quality. No historical timestamp or catalog rewrite.
CREATE TABLE IF NOT EXISTS confirmation_notification (
 order_id bigint PRIMARY KEY REFERENCES sales_order(order_id) ON DELETE CASCADE,
 delivery_key varchar(255) NOT NULL UNIQUE,
 recipient_email varchar(255),
 order_number varchar(32) NOT NULL,
 notification_status varchar(16) NOT NULL CHECK(notification_status IN ('PENDING','SENT')),
 attempt_count integer NOT NULL DEFAULT 0 CHECK(attempt_count >= 0),
 created_at timestamp NOT NULL,
 next_attempt_at timestamp NOT NULL,
 sent_at timestamp,
 last_error varchar(2000),
 CHECK((notification_status='SENT') = (sent_at IS NOT NULL))
);
CREATE INDEX IF NOT EXISTS ix_confirmation_notification_due
 ON confirmation_notification(next_attempt_at,order_id) WHERE notification_status='PENDING';
