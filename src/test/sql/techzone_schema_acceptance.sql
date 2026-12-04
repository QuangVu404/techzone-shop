BEGIN;

-- Run after installing the canonical DDL in an empty development database.
INSERT INTO app_user(user_id, created_at, updated_at) VALUES (100,now(),now()),(101,now(),now()),(102,now(),now());
INSERT INTO staff(staff_id, employee_code) VALUES (101,'STAFF-AUDIT');
INSERT INTO customer(customer_id) VALUES (100),(102);
INSERT INTO user_account(user_id, auth_subject, account_status) VALUES (100,'subject-audit','ACTIVE');
INSERT INTO user_account_role(user_id, role_code) VALUES (100,'CUSTOMER');
INSERT INTO customer_address(address_id, customer_id, label, address_line, country_code, is_default) VALUES (11,100,'Nhà','Address','VN',true);

INSERT INTO product(product_id, product_name, category, is_active) VALUES (201,'Laptop','Computer',true),(202,'Mobile','Smartphone',true),(203,'Mouse','Peripheral',true),(204,'Case','Accessory',true);
INSERT INTO computer(product_id, computer_type, is_workstation) VALUES (201,'Laptop',false);
INSERT INTO smartphone(product_id, operating_system_family, biometric_methods) VALUES (202,'Android','["fingerprint"]');
INSERT INTO peripheral(product_id, peripheral_type, connection_types) VALUES (203,'Mouse','["USB"]');
INSERT INTO mobile_accessory(product_id, accessory_type, materials) VALUES (204,'Case','["silicone"]');
INSERT INTO product_variant(variant_id,sku,variant_name,price,warranty_months,product_id)
VALUES (211,'LAP','Laptop variant',100,12,201),(212,'MOUSE','Mouse variant',20,6,203);
INSERT INTO technical_spec(technical_spec_id,spec_key,spec_value,unit,variant_id) VALUES (221,'RAM','16','GB',211);
INSERT INTO compatibility_rule(rule_id,is_approved,rule_type,primary_variant_id,accessory_variant_id)
VALUES (222,true,'USB',211,212);

INSERT INTO inventory_balance(inventory_balance_id,variant_id,warehouse_code,available_qty,reserved_qty,allocated_qty,reorder_threshold,updated_at)
VALUES (301,211,'WH',3,0,1,1,now()),(302,212,'WH',1,0,0,0,now());
INSERT INTO inventory_unit(unit_id,serial_imei,unit_status,received_at,warehouse_code,variant_id)
VALUES (303,'AUDIT-SERIAL','SHIPPED',now(),'WH',211);
INSERT INTO shopping_cart(cart_id,customer_id,cart_status,created_at,updated_at) VALUES (401,100,'OPEN',now(),now());
INSERT INTO cart_item(cart_item_id,quantity,unit_price_snapshot,added_at,cart_id,variant_id) VALUES (402,1,100,now(),401,211);

INSERT INTO sales_order(order_id,order_number,customer_id,cart_id,order_status,total_amount,tax_amount,created_at,checkout_request_key,checkout_fingerprint,checkout_payment_method)
VALUES (501,'AUDIT-ORDER',100,401,'COMPLETED',100,0,now(),'test-1','v1:test-1','CARD');
INSERT INTO order_item(order_item_id,order_id,variant_id,quantity,unit_price,discount_amount,line_total)
VALUES (502,501,211,1,100,0,100);
INSERT INTO stock_reservation(stock_reservation_id,order_item_id,inventory_balance_id,quantity,consumed_quantity,expires_at,reservation_status)
VALUES (503,502,301,1,1,timestamp '2030-01-01 00:15:00','CONSUMED');
INSERT INTO shipping_contact(shipping_contact_id,order_id,recipient_phone,address_line,country_code)
VALUES (504,501,'0000000000','Address snapshot','VN');
INSERT INTO full_name(full_name_id,user_id,display_name) VALUES (505,100,'Audit profile');
INSERT INTO full_name(full_name_id,shipping_contact_id,display_name) VALUES (506,504,'Audit recipient');
INSERT INTO payment(payment_id,order_id,payment_method,amount,payment_status,provider_key,captured_at)
VALUES (507,501,'CARD',100,'CAPTURED','attempt-card',now());
INSERT INTO gateway_payment_result(result_id,payment_id,gateway_state,payment_method,confirmed_amount,observed_at)
VALUES (508,507,'CAPTURED','CARD',100,now());

INSERT INTO shipment(shipment_id,tracking_code,carrier_name,shipment_status,shipped_at,delivered_at,order_id)
VALUES (601,'TEST-TRACKING','Audit Carrier','DELIVERED',now(),now(),501);
INSERT INTO shipment_item(shipment_item_id,quantity,order_item_id,shipment_id) VALUES (602,1,502,601);
INSERT INTO unit_allocation(allocation_id,variant_id,allocation_status,inventory_unit_id,order_item_id,shipment_item_id)
VALUES (603,211,'SHIPPED',303,502,602);
INSERT INTO warranty(warranty_id,activated_at,expires_at,coverage_type,warranty_status,allocation_id)
VALUES (604,now(),now()+interval '1 year','STANDARD','ACTIVE',603);
INSERT INTO rma_request(rma_id,customer_id,reason_code,rma_status,created_at,warranty_id)
VALUES (605,100,'FAULT','SUBMITTED',now(),604);

INSERT INTO personalization_profile(customer_id,enabled,consented_at,updated_at,purpose) VALUES (100,true,now(),now(),'LIVE');
INSERT INTO interaction_event(event_id,variant_id,event_type,occurred_at,customer_id) VALUES (701,211,'CLICK',now(),100);
INSERT INTO search_request(search_request_id,request_id,query_text,page,requested_at,page_size)
VALUES (702,'00000000-0000-0000-0000-000000000001','Laptop',0,now(),20);
INSERT INTO recommendation_list(recommendation_list_id,candidate_variant_ids,strategy,generated_at,primary_variant_id,customer_id)
VALUES (703,'[212]','RULES',now(),211,100);
INSERT INTO catalog_import_batch(batch_id,source_key,source_location,content_hash,collected_at,previewed_at,imported_at,batch_status,item_count,add_count,update_count,skip_count,review_count)
VALUES (800,'ACCEPTANCE','classpath:test-feed.json',repeat('a',64),now(),now(),now(),'IMPORTED',1,1,0,0,0);
INSERT INTO catalog_import_item(item_id,batch_id,source_item_key,identity_key,proposed_action,approval_status,normalized_payload,record_hash,imported_variant_id)
VALUES (801,800,'acceptance-item','SKU:LAP','ADD','APPROVED','{}',repeat('b',64),211);
INSERT INTO catalog_variant_provenance(provenance_id,variant_id,source_key,source_item_key,source_url,collected_at,record_hash,last_batch_id)
VALUES (802,211,'ACCEPTANCE','acceptance-item','https://fixture.invalid/lap',now(),repeat('b',64),800);
INSERT INTO catalog_image(image_id,variant_id,source_key,image_url,source_url,collected_at,is_primary)
VALUES (803,211,'ACCEPTANCE','/catalog/acceptance.svg','https://fixture.invalid/lap',now(),true);
INSERT INTO catalog_index_refresh(refresh_id,index_kind,refresh_status,requested_at,completed_at,document_count,content_hash)
VALUES (804,'TEXT','SUCCEEDED',now(),now(),1,repeat('c',64));
INSERT INTO catalog_commercial_decision(variant_id,decision,sellable,reviewed_by,reviewed_at,batch_id,approval_payload)
VALUES (211,'APPROVED',true,'subject-audit',now(),800,'{}');
INSERT INTO catalog_verified_at_correction(technical_spec_id,expected_variant_id,expected_source,expected_key,
expected_value,expected_verified_at,reviewed_by,reviewed_at,evidence)
VALUES (221,211,'ACCEPTANCE','RAM','16',now(),'subject-audit',now(),'Acceptance fixture only');

INSERT INTO technical_spec_verification(technical_spec_id,spec_key,spec_value,source,verified_at,verified_by,evidence)
VALUES (221,'RAM','16','ACCEPTANCE',now(),'subject-audit','Acceptance only');
INSERT INTO catalog_product_identity(source_key,product_key,product_id) VALUES ('ACCEPTANCE',repeat('d',64),201);
INSERT INTO catalog_image_asset(asset_id,source_key,source_item_key,source_url,collected_at,content_sha256,image_url,media_type,
 width,height,license_code,license_url,attribution,rights_evidence,purpose,reviewed_by,reviewed_at,manifest_hash)
VALUES (805,'ACCEPTANCE','original-raster','https://fixture.invalid/art',now(),repeat('e',64),'/catalog/licensed/test.png',
 'image/png',96,64,'CC0-1.0','https://creativecommons.org/publicdomain/zero/1.0/','Original test artwork',
 'Acceptance fixture only','SYNTHETIC_TEST','subject-audit',now(),repeat('f',64));
INSERT INTO catalog_image_binding(binding_id,asset_id,product_id,manifest_hash,reviewed_by,reviewed_at)
VALUES (806,805,201,repeat('f',64),'subject-audit',now());

INSERT INTO confirmation_notification(order_id,delivery_key,recipient_email,order_number,notification_status,created_at,next_attempt_at)
VALUES (501,'order-confirmed:501','audit@example.test','AUDIT-ORDER','PENDING',now(),now());

DO $$
DECLARE t record; row_count integer; verified integer:=0;
BEGIN
    FOR t IN SELECT tablename FROM pg_tables WHERE schemaname='public' LOOP
        EXECUTE format('SELECT count(*) FROM public.%I',t.tablename) INTO row_count;
        IF row_count=0 THEN RAISE EXCEPTION 'Missing fixture for %',t.tablename; END IF;
        verified:=verified+1;
    END LOOP;
    IF verified<>47 THEN RAISE EXCEPTION 'Unexpected number of tables: %',verified; END IF;
    RAISE NOTICE 'Wrote and read fixtures in % tables',verified;
END
$$;


CREATE FUNCTION pg_temp.expect_rejection(statement text, expected_state text, scenario text)
RETURNS text LANGUAGE plpgsql AS $$
BEGIN
    BEGIN
        EXECUTE statement;
    EXCEPTION WHEN OTHERS THEN
        IF SQLSTATE = expected_state THEN
            RETURN scenario;
        END IF;
        RAISE;
    END;
    RAISE EXCEPTION 'Expected rejection for %', scenario;
END
$$;

SELECT pg_temp.expect_rejection(
    $$INSERT INTO cart_item(cart_item_id,quantity,unit_price_snapshot,added_at,cart_id,variant_id) VALUES (410,1,100,now(),401,211)$$,
    '23505','Duplicate cart line');
SELECT pg_temp.expect_rejection(
    $$INSERT INTO cart_item(cart_item_id,quantity,unit_price_snapshot,added_at,cart_id,variant_id) VALUES (411,-1,100,now(),401,212)$$,
    '23514','Negative cart quantity');
SELECT pg_temp.expect_rejection(
    $$UPDATE inventory_balance SET reserved_qty=-1 WHERE inventory_balance_id=301$$,
    '23514','Negative inventory balance');
SELECT pg_temp.expect_rejection(
    $$INSERT INTO user_account_role(user_id,role_code) VALUES (100,'INVALID_ROLE')$$,
    '23514','Unknown role');
SELECT pg_temp.expect_rejection(
    $$INSERT INTO customer_address(address_id,customer_id,label,address_line,country_code,is_default) VALUES (12,100,'Second','Address','VN',true)$$,
    '23505','Second default address');
SELECT pg_temp.expect_rejection(
    $$INSERT INTO sales_order(order_id,order_number,customer_id,cart_id,order_status,total_amount,tax_amount,created_at,checkout_request_key,checkout_fingerprint,checkout_payment_method) VALUES (510,'WRONG-OWNER',102,401,'PENDING',100,0,now(),'another-key','v1:other','CARD')$$,
    '23514','Order and cart owner mismatch');
SELECT pg_temp.expect_rejection(
    $$INSERT INTO gateway_payment_result(result_id,payment_id,gateway_state,payment_method,confirmed_amount,observed_at) VALUES (511,507,'CONFIRMED','BANK_TRANSFER',100,now())$$,
    '23514','Gateway observation disagrees with attempt method');
SELECT pg_temp.expect_rejection(
    $$INSERT INTO stock_reservation(stock_reservation_id,order_item_id,inventory_balance_id,quantity,consumed_quantity,expires_at,reservation_status) VALUES (512,502,302,1,0,timestamp '2030-01-01 00:15:00','HELD')$$,
    '23514','Reservation references inventory for a different SKU');
SELECT pg_temp.expect_rejection(
    $$INSERT INTO rma_request(rma_id,customer_id,reason_code,rma_status,created_at,warranty_id) VALUES (606,102,'FAULT','SUBMITTED',now(),604)$$,
    '23514','RMA customer is not the order owner');
SELECT pg_temp.expect_rejection(
    $$INSERT INTO technical_spec(technical_spec_id,spec_key,spec_value,unit,variant_id) VALUES (223,'STORAGE','1','TB',211)$$,
    '23514','Capacity stored in a noncanonical unit');
SELECT pg_temp.expect_rejection(
    $$UPDATE technical_spec SET spec_value='sixteen' WHERE technical_spec_id=221$$,
    '23514','Nonnumeric capacity');
SELECT pg_temp.expect_rejection(
    $$UPDATE payment SET payment_method='BANK_TRANSFER' WHERE payment_id=507$$,
    '23514','Attempt identity is immutable');
SELECT pg_temp.expect_rejection(
    $$UPDATE stock_reservation SET expires_at=NULL WHERE stock_reservation_id=503$$,
    '23502','Required checkout deadline');
SELECT pg_temp.expect_rejection(
    $$UPDATE stock_reservation SET consumed_quantity=2 WHERE stock_reservation_id=503$$,
    '23514','Overconsumed hold');
SELECT pg_temp.expect_rejection(
    $$INSERT INTO catalog_import_batch(batch_id,source_key,source_location,content_hash,collected_at,previewed_at,batch_status,item_count,add_count,update_count,skip_count,review_count) VALUES (805,'ACCEPTANCE','other',repeat('a',64),now(),now(),'PREVIEWED',0,0,0,0,0)$$,
    '23505','Duplicate immutable catalog source batch');
SELECT pg_temp.expect_rejection(
    $$INSERT INTO catalog_index_refresh(refresh_id,index_kind,refresh_status,requested_at) VALUES (806,'AUDIO','RUNNING',now())$$,
    '23514','Unknown catalog index kind');
SELECT pg_temp.expect_rejection(
    $$INSERT INTO sales_order(order_id,order_number,customer_id,cart_id,order_status,total_amount,tax_amount,created_at,checkout_request_key,checkout_fingerprint,checkout_payment_method) VALUES (519,'DUPLICATE-KEY',100,401,'PENDING',100,0,now(),'test-1','v1:different','CARD')$$,
    '23505','Checkout key reused by the same customer');
SELECT pg_temp.expect_rejection(
    $$INSERT INTO confirmation_notification(order_id,delivery_key,order_number,notification_status,created_at,next_attempt_at) VALUES (501,'other-key','AUDIT-ORDER','PENDING',now(),now())$$,
    '23505','One confirmation per order');
SELECT pg_temp.expect_rejection(
    $$UPDATE confirmation_notification SET notification_status='SENT',sent_at=NULL WHERE order_id=501$$,
    '23514','Sent confirmation requires delivery timestamp');
SELECT pg_temp.expect_rejection(
    $$UPDATE confirmation_notification SET attempt_count=-1 WHERE order_id=501$$,
    '23514','Nonnegative delivery attempts');
INSERT INTO shopping_cart(cart_id,customer_id,cart_status,created_at,updated_at) VALUES (414,102,'OPEN',now(),now());
INSERT INTO sales_order(order_id,order_number,customer_id,cart_id,order_status,total_amount,tax_amount,created_at,checkout_request_key,checkout_fingerprint,checkout_payment_method)
VALUES (520,'SAME-KEY-OTHER-OWNER',102,414,'PENDING',100,0,now(),'test-1','v1:other-owner','CARD');

-- PostgreSQL makes RESTART transactional. Exercise nextval on the restarted version so
-- rollback preserves the original sequence value and direct test fixtures.
ALTER SEQUENCE techzone_id_seq RESTART WITH 1;
DO $$
DECLARE first_id bigint; second_id bigint;
BEGIN
    first_id := nextval('techzone_id_seq');
    second_id := nextval('techzone_id_seq');
    IF second_id <= first_id THEN RAISE EXCEPTION 'Shared ID sequence did not advance'; END IF;
    IF NOT EXISTS (
        SELECT 1 FROM technical_spec
        WHERE spec_key='RAM' AND unit='GB' AND spec_value::numeric >= 16 AND variant_id=211
    ) THEN RAISE EXCEPTION 'Canonical numeric capacity lookup failed'; END IF;
END
$$;
ROLLBACK;
