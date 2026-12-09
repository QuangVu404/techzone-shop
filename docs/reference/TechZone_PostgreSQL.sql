-- Install in an empty PostgreSQL database in one transaction.
-- The CREATE TABLE and FK graph are exported from the Visual Paradigm ERD.
-- The following PostgreSQL rules also belong to the canonical schema.
CREATE TABLE app_user (user_id int8 NOT NULL, email varchar(255), phone_number varchar(32), created_at timestamp NOT NULL, updated_at timestamp NOT NULL, PRIMARY KEY (user_id));
COMMENT ON TABLE app_user IS 'Root of joined user identity. Preserve existing Customer IDs in this table on backfill. Use one shared allocation sequence after backfill.';
CREATE TABLE staff (staff_id int8 NOT NULL, employee_code varchar(32) NOT NULL UNIQUE, PRIMARY KEY (staff_id));
COMMENT ON TABLE staff IS 'Extensions of a staff user. Access roles come from the account.';
CREATE TABLE user_account (user_id int8 NOT NULL, auth_subject varchar(255) NOT NULL UNIQUE, account_status varchar(32) NOT NULL, PRIMARY KEY (user_id));
COMMENT ON TABLE user_account IS 'A user can have at most one account. Registered checkout requires an ACTIVE account.';
CREATE TABLE user_account_role (user_id int8 NOT NULL, role_code varchar(32) NOT NULL, PRIMARY KEY (user_id, role_code));
COMMENT ON TABLE user_account_role IS 'Composite primary key prevents duplicate grants. Role code must be a valid Role literal.';
CREATE TABLE customer (customer_id int8 NOT NULL, PRIMARY KEY (customer_id));
COMMENT ON TABLE customer IS 'customer_id is a shared primary and foreign key to app_user.user_id. Each record maps directly to a concrete Customer.';
CREATE TABLE customer_address (address_id int8 NOT NULL, customer_id int8 NOT NULL, label varchar(255) NOT NULL, address_line varchar(255) NOT NULL, ward varchar(255), district varchar(255), province_or_city varchar(255), postal_code varchar(32), country_code char(2) NOT NULL, is_default bool NOT NULL, PRIMARY KEY (address_id));
COMMENT ON TABLE customer_address IS 'Each row maps to an Address owned by a Customer and retains its address_id when edited. Enforce at most one default address per customer using a database or transactional constraint.';
CREATE TABLE shopping_cart (cart_id int8 NOT NULL, customer_id int8 NOT NULL UNIQUE, cart_status varchar(32) NOT NULL, session_key varchar(255), created_at timestamp NOT NULL, updated_at timestamp NOT NULL, PRIMARY KEY (cart_id));
COMMENT ON TABLE shopping_cart IS 'One reusable cart per customer under the existing MVP contract. The cart timestamps and session key are part of the mapped domain data.';
CREATE TABLE sales_order (order_id int8 NOT NULL, order_number varchar(32) NOT NULL UNIQUE, customer_id int8 NOT NULL, cart_id int8 NOT NULL, order_status varchar(32) NOT NULL, total_amount numeric(19, 2) NOT NULL, tax_amount numeric(19, 2) NOT NULL, created_at timestamp NOT NULL, checkout_request_key varchar(255) NOT NULL, checkout_fingerprint varchar(255) NOT NULL, checkout_payment_method varchar(32) NOT NULL, PRIMARY KEY (order_id), CONSTRAINT uq_sales_order_customer_request UNIQUE (customer_id, checkout_request_key));
COMMENT ON TABLE sales_order IS 'Unique (customer_id, checkout_request_key). The fingerprint stores a version alongside the digest. The order transaction also writes one shipping_contact and its recipient full_name row.';
CREATE TABLE payment (payment_id int8 NOT NULL, order_id int8 NOT NULL, payment_method varchar(32) NOT NULL, amount numeric(19, 2) NOT NULL, payment_status varchar(32) NOT NULL, provider_reference varchar(255), provider_key varchar(255) NOT NULL UNIQUE, authorized_at timestamp, captured_at timestamp, transfer_reference varchar(255), received_amount numeric(19, 2), matched_at timestamp, wallet_provider varchar(32), confirmed_at timestamp, PRIMARY KEY (payment_id));
COMMENT ON TABLE payment IS 'Single-table inheritance. Method discriminator is CARD, BANK_TRANSFER or E_WALLET. Subtype-specific columns are nullable outside their branch. Validate required outcome fields when an attempt changes state. Retain multiple attempts with a unique provider_key.';
CREATE TABLE order_item (order_item_id int8 NOT NULL, order_id int8 NOT NULL, variant_id int8 NOT NULL, quantity int4 NOT NULL, unit_price numeric(19, 2) NOT NULL, discount_amount numeric(19, 2) NOT NULL, line_total numeric(19, 2) NOT NULL, PRIMARY KEY (order_item_id));
COMMENT ON TABLE order_item IS 'variant_id references product_variant in the complete model.';
CREATE TABLE stock_reservation (stock_reservation_id int8 NOT NULL, order_item_id int8 NOT NULL, inventory_balance_id int8 NOT NULL, quantity int4 NOT NULL, consumed_quantity int4 NOT NULL, reservation_status varchar(32) NOT NULL, expires_at timestamp NOT NULL, PRIMARY KEY (stock_reservation_id), CONSTRAINT uq_stock_reservation_item_balance UNIQUE (order_item_id, inventory_balance_id), CONSTRAINT ck_stock_reservation_quantity CHECK (quantity > 0 AND consumed_quantity BETWEEN 0 AND quantity));
COMMENT ON TABLE stock_reservation IS 'One hold per order item and inventory balance. expires_at stores the UTC checkout deadline for pending orders. Release under transaction locks. Confirmed orders retain their holds for allocation.';
CREATE TABLE inventory_balance (inventory_balance_id int8 NOT NULL, variant_id int8 NOT NULL, warehouse_code varchar(32) NOT NULL, available_qty int4 NOT NULL, reserved_qty int4 NOT NULL, allocated_qty int4 NOT NULL, reorder_threshold int4 NOT NULL, updated_at timestamp NOT NULL, PRIMARY KEY (inventory_balance_id), CONSTRAINT uq_inventory_balance_variant_warehouse UNIQUE (variant_id, warehouse_code));
COMMENT ON TABLE inventory_balance IS 'One balance per variant and warehouse. variant_id references product_variant.';
CREATE TABLE shipping_contact (shipping_contact_id int8 NOT NULL, order_id int8 NOT NULL UNIQUE, recipient_phone varchar(32) NOT NULL, address_line varchar(255) NOT NULL, ward varchar(255), district varchar(255), province_or_city varchar(255), postal_code varchar(32), country_code char(2) NOT NULL, delivery_instructions varchar(500), PRIMARY KEY (shipping_contact_id));
COMMENT ON TABLE shipping_contact IS 'One immutable contact snapshot per order. Copy phone, postal fields and optional delivery instructions at checkout. Its recipient name is owned through full_name.shipping_contact_id. Create the order, shipping snapshot and name in one transaction.';
CREATE TABLE full_name (full_name_id int8 NOT NULL, shipping_contact_id int8 UNIQUE, user_id int8 UNIQUE, display_name varchar(255) NOT NULL, family_name varchar(255), middle_name varchar(255), given_name varchar(255), PRIMARY KEY (full_name_id), CONSTRAINT ck_full_name_one_owner CHECK ((user_id IS NOT NULL AND shipping_contact_id IS NULL) OR (user_id IS NULL AND shipping_contact_id IS NOT NULL)));
COMMENT ON TABLE full_name IS 'A row stores either a profile name or the recipient name of a shipping snapshot. The owner foreign keys are exclusive and unique. The same text may be recorded for multiple owners.';
CREATE TABLE gateway_payment_result (result_id int8 NOT NULL, payment_id int8 NOT NULL, gateway_state varchar(32) NOT NULL, payment_method varchar(32) NOT NULL, provider_reference varchar(255), confirmed_amount numeric(19, 2), observed_at timestamp NOT NULL, transfer_reference varchar(255), wallet_provider varchar(32), PRIMARY KEY (result_id));
COMMENT ON TABLE gateway_payment_result IS 'One immutable observation of a Payment attempt. Store the queried method even when the provider has no transaction data. Checkout continuation payloads are transient.';
CREATE TABLE product (product_id int8 NOT NULL, product_name varchar(255) NOT NULL, brand_name varchar(255), category varchar(255) NOT NULL, description varchar(2000), image_url varchar(2000), is_active bool NOT NULL, PRIMARY KEY (product_id));
CREATE TABLE product_variant (variant_id int8 NOT NULL, sku varchar(255) NOT NULL UNIQUE, variant_name varchar(255) NOT NULL, price numeric(19, 2) NOT NULL, sale_price numeric(19, 2), warranty_months int4 NOT NULL, product_id int8 NOT NULL, PRIMARY KEY (variant_id));
CREATE TABLE technical_spec (technical_spec_id int8 NOT NULL, spec_key varchar(255) NOT NULL, spec_value varchar(255) NOT NULL, unit varchar(255), source varchar(255), verified_at timestamp, variant_id int8 NOT NULL, PRIMARY KEY (technical_spec_id));
CREATE TABLE compatibility_rule (rule_id int8 NOT NULL, is_approved bool NOT NULL, rule_type varchar(255) NOT NULL, rationale varchar(2000), verified_at timestamp, primary_variant_id int8 NOT NULL, accessory_variant_id int8 NOT NULL, PRIMARY KEY (rule_id));
COMMENT ON TABLE compatibility_rule IS 'Reviewed SKU pairs. UC12 requires policy-specific attested facts: HID/HID_BLUETOOTH Bluetooth; USB_C_DOCK USB-C, DisplayPort, power; USB_C_PD USB-C and power; USB_C_CHARGER USB-C and sufficient W; MODEL_FIT exact reviewed fit facts. Unknown policies fail closed. Any rejected pair blocks UC08/UC12, including cart context. No compatibility is inferred from embeddings, configuration metadata or unverified source facts. USB_C_DATA requires a verified data connector and reviewed data-capable USB-C cable ends; it does not establish PD or video. USB_C_BASIC_CHARGER requires a smartphone charging connector and reviewed 5 V charger output; it does not establish maximum fast-charge speed.';
CREATE TABLE computer (product_id int8 NOT NULL, computer_type varchar(255), form_factor varchar(255), is_workstation bool NOT NULL, PRIMARY KEY (product_id));
COMMENT ON TABLE computer IS 'Joined subtype of product. The primary key also references product.product_id.';
CREATE TABLE smartphone (product_id int8 NOT NULL, operating_system_family varchar(255), form_factor varchar(255), biometric_methods varchar(4000), ip_rating varchar(255), PRIMARY KEY (product_id));
COMMENT ON TABLE smartphone IS 'Joined subtype of product. The primary key also references product.product_id.\n\nStore biometric_methods as JSON array text through the persistence adapter.';
CREATE TABLE peripheral (product_id int8 NOT NULL, peripheral_type varchar(255), connection_types varchar(4000), PRIMARY KEY (product_id));
COMMENT ON TABLE peripheral IS 'Joined subtype of product. The primary key also references product.product_id.\n\nStore connection_types as JSON array text through the persistence adapter.';
CREATE TABLE mobile_accessory (product_id int8 NOT NULL, accessory_type varchar(255), materials varchar(4000), PRIMARY KEY (product_id));
COMMENT ON TABLE mobile_accessory IS 'Joined subtype of product. The primary key also references product.product_id.\n\nStore materials as JSON array text through the persistence adapter.';
CREATE TABLE cart_item (cart_item_id int8 NOT NULL, quantity int4 NOT NULL, unit_price_snapshot numeric(19, 2) NOT NULL, added_at timestamp NOT NULL, cart_id int8 NOT NULL, variant_id int8 NOT NULL, PRIMARY KEY (cart_item_id));
CREATE TABLE inventory_unit (unit_id int8 NOT NULL, serial_imei varchar(255) NOT NULL UNIQUE, batch_number varchar(255), warehouse_location varchar(255), unit_status varchar(32) NOT NULL, received_at timestamp NOT NULL, warehouse_code varchar(255) NOT NULL, variant_id int8 NOT NULL, PRIMARY KEY (unit_id));
CREATE TABLE shipment (shipment_id int8 NOT NULL, tracking_code varchar(255), carrier_name varchar(255), shipment_status varchar(32) NOT NULL, shipped_at timestamp, delivered_at timestamp, order_id int8 NOT NULL, PRIMARY KEY (shipment_id));
CREATE TABLE shipment_item (shipment_item_id int8 NOT NULL, quantity int4 NOT NULL, order_item_id int8 NOT NULL, shipment_id int8 NOT NULL, PRIMARY KEY (shipment_item_id));
CREATE TABLE unit_allocation (allocation_id int8 NOT NULL, variant_id int8 NOT NULL, allocation_status varchar(32) NOT NULL, allocated_by varchar(255), scanned_at timestamp, inventory_unit_id int8 UNIQUE, order_item_id int8 NOT NULL, shipment_item_id int8, PRIMARY KEY (allocation_id));
CREATE TABLE warranty (warranty_id int8 NOT NULL, activated_at timestamp, expires_at timestamp, coverage_type varchar(255) NOT NULL, warranty_status varchar(32) NOT NULL, allocation_id int8 NOT NULL UNIQUE, PRIMARY KEY (warranty_id));
CREATE TABLE rma_request (rma_id int8 NOT NULL, customer_id int8 NOT NULL, problem_description varchar(2000), reason_code varchar(255) NOT NULL, rma_status varchar(32) NOT NULL, created_at timestamp NOT NULL, replacement_variant_id int8, warranty_id int8 NOT NULL, PRIMARY KEY (rma_id));
CREATE TABLE interaction_event (event_id int8 NOT NULL, variant_id int8, event_type varchar(255) NOT NULL, event_source varchar(255), search_query varchar(255), consent_scope varchar(255), occurred_at timestamp NOT NULL, customer_id int8 NOT NULL, PRIMARY KEY (event_id));
CREATE TABLE search_request (search_request_id int8 NOT NULL, request_id char(36) NOT NULL, query_text varchar(255), filters varchar(2000), sort_by varchar(255), page int4 NOT NULL, requested_at timestamp NOT NULL, page_size int4 NOT NULL, customer_id int8, PRIMARY KEY (search_request_id));
CREATE TABLE recommendation_list (recommendation_list_id int8 NOT NULL, request_id char(36), candidate_variant_ids varchar(4000) NOT NULL, strategy varchar(255) NOT NULL, model_version varchar(255), generated_at timestamp NOT NULL, primary_variant_id int8 NOT NULL, customer_id int8, PRIMARY KEY (recommendation_list_id));
COMMENT ON TABLE recommendation_list IS 'Store candidate_variant_ids as JSON array text through the persistence adapter. The public UC12 DTO resolves productId and nullable licensed image metadata at read time; image URLs are not persisted in this list and never establish compatibility. Technical verification remains in technical_spec and its attestation; hiding UI badges does not change eligibility. UC12 DEMO ranks only rule-eligible IDs through a qualified E5 candidate index; RANKING records the pinned model revision, RULES_FALLBACK clears model_version, and RULES covers disabled or empty requests. Similarity never creates compatibility.';
CREATE TABLE catalog_import_batch (batch_id int8 NOT NULL, source_key varchar(100) NOT NULL, source_location varchar(2000) NOT NULL, content_hash char(64) NOT NULL, collected_at timestamp NOT NULL, previewed_at timestamp NOT NULL, imported_at timestamp, batch_status varchar(32) NOT NULL, item_count int4 NOT NULL, add_count int4 NOT NULL, update_count int4 NOT NULL, skip_count int4 NOT NULL, review_count int4 NOT NULL, error_message varchar(2000), PRIMARY KEY (batch_id), CONSTRAINT uq_catalog_import_batch_source_hash UNIQUE (source_key, content_hash));
COMMENT ON TABLE catalog_import_batch IS 'Durable preview and import result for one immutable source payload. Reusing source_key and content_hash reuses the same batch.';
CREATE TABLE catalog_import_item (item_id int8 NOT NULL, batch_id int8 NOT NULL, source_item_key varchar(255), identity_key varchar(500), proposed_action varchar(32) NOT NULL, review_reason varchar(1000), approval_status varchar(32) NOT NULL, normalized_payload varchar(16000) NOT NULL, record_hash char(64) NOT NULL, imported_variant_id int8, PRIMARY KEY (item_id));
COMMENT ON TABLE catalog_import_item IS 'Normalized preview row. REVIEW rows stay out of the live catalogue until a corrected source payload is previewed and explicitly approved.';
CREATE TABLE catalog_variant_provenance (provenance_id int8 NOT NULL, variant_id int8 NOT NULL, source_key varchar(100) NOT NULL, source_item_key varchar(255) NOT NULL, source_url varchar(2000) NOT NULL, collected_at timestamp NOT NULL, record_hash char(64) NOT NULL, last_batch_id int8 NOT NULL, PRIMARY KEY (provenance_id), CONSTRAINT uq_catalog_provenance_source_item UNIQUE (source_key, source_item_key), CONSTRAINT uq_catalog_provenance_variant_source UNIQUE (variant_id, source_key));
COMMENT ON TABLE catalog_variant_provenance IS 'Connect a live SKU to its source identity, collection time and last accepted record without making price, inventory or compatibility source-managed.';
CREATE TABLE catalog_image (image_id int8 NOT NULL, variant_id int8 NOT NULL, source_key varchar(100) NOT NULL, image_url varchar(2000) NOT NULL, source_url varchar(2000) NOT NULL, collected_at timestamp NOT NULL, is_primary bool NOT NULL, PRIMARY KEY (image_id), CONSTRAINT uq_catalog_image_variant_url UNIQUE (variant_id, image_url));
CREATE TABLE catalog_index_refresh (refresh_id int8 NOT NULL, index_kind varchar(32) NOT NULL, refresh_status varchar(32) NOT NULL, requested_at timestamp NOT NULL, completed_at timestamp, document_count int4, content_hash char(64), error_message varchar(2000), PRIMARY KEY (refresh_id));
COMMENT ON TABLE catalog_index_refresh IS 'Each text or image index rebuild is recorded independently so FAILED work can be retried from the committed catalogue.';
ALTER TABLE staff ADD CONSTRAINT fk_staff_user_id FOREIGN KEY (staff_id) REFERENCES app_user (user_id);
ALTER TABLE user_account ADD CONSTRAINT fk_user_account_user_id FOREIGN KEY (user_id) REFERENCES app_user (user_id);
ALTER TABLE customer ADD CONSTRAINT fk_customer_user_id FOREIGN KEY (customer_id) REFERENCES app_user (user_id);
ALTER TABLE user_account_role ADD CONSTRAINT fk_user_account_role_user_id FOREIGN KEY (user_id) REFERENCES user_account (user_id);
ALTER TABLE customer_address ADD CONSTRAINT fk_customer_address_customer_id FOREIGN KEY (customer_id) REFERENCES customer (customer_id);
ALTER TABLE sales_order ADD CONSTRAINT fk_sales_order_customer_id FOREIGN KEY (customer_id) REFERENCES customer (customer_id);
ALTER TABLE shopping_cart ADD CONSTRAINT fk_shopping_cart_customer_id FOREIGN KEY (customer_id) REFERENCES customer (customer_id);
ALTER TABLE sales_order ADD CONSTRAINT fk_sales_order_cart_id FOREIGN KEY (cart_id) REFERENCES shopping_cart (cart_id);
ALTER TABLE payment ADD CONSTRAINT fk_payment_order_id FOREIGN KEY (order_id) REFERENCES sales_order (order_id);
ALTER TABLE order_item ADD CONSTRAINT fk_order_item_order_id FOREIGN KEY (order_id) REFERENCES sales_order (order_id);
ALTER TABLE stock_reservation ADD CONSTRAINT fk_stock_reservation_order_item_id FOREIGN KEY (order_item_id) REFERENCES order_item (order_item_id);
ALTER TABLE stock_reservation ADD CONSTRAINT fk_stock_reservation_inventory_balance_id FOREIGN KEY (inventory_balance_id) REFERENCES inventory_balance (inventory_balance_id);
ALTER TABLE shipping_contact ADD CONSTRAINT fk_shipping_contact_order_id FOREIGN KEY (order_id) REFERENCES sales_order (order_id);
ALTER TABLE full_name ADD CONSTRAINT fk_full_name_user_id FOREIGN KEY (user_id) REFERENCES app_user (user_id);
ALTER TABLE full_name ADD CONSTRAINT fk_full_name_shipping_contact_id FOREIGN KEY (shipping_contact_id) REFERENCES shipping_contact (shipping_contact_id);
ALTER TABLE gateway_payment_result ADD CONSTRAINT fk_gateway_payment_result_payment_id FOREIGN KEY (payment_id) REFERENCES payment (payment_id);
ALTER TABLE computer ADD CONSTRAINT fk_computer_product_id FOREIGN KEY (product_id) REFERENCES product (product_id);
ALTER TABLE mobile_accessory ADD CONSTRAINT fk_mobile_accessory_product_id FOREIGN KEY (product_id) REFERENCES product (product_id);
ALTER TABLE peripheral ADD CONSTRAINT fk_peripheral_product_id FOREIGN KEY (product_id) REFERENCES product (product_id);
ALTER TABLE smartphone ADD CONSTRAINT fk_smartphone_product_id FOREIGN KEY (product_id) REFERENCES product (product_id);
ALTER TABLE cart_item ADD CONSTRAINT fk_cart_item_cart_id FOREIGN KEY (cart_id) REFERENCES shopping_cart (cart_id);
ALTER TABLE product_variant ADD CONSTRAINT fk_product_variant_product_id FOREIGN KEY (product_id) REFERENCES product (product_id);
ALTER TABLE cart_item ADD CONSTRAINT fk_cart_item_variant_id FOREIGN KEY (variant_id) REFERENCES product_variant (variant_id);
ALTER TABLE technical_spec ADD CONSTRAINT fk_technical_spec_variant_id FOREIGN KEY (variant_id) REFERENCES product_variant (variant_id);
ALTER TABLE compatibility_rule ADD CONSTRAINT fk_compatibility_rule_primary_variant_id FOREIGN KEY (primary_variant_id) REFERENCES product_variant (variant_id);
ALTER TABLE compatibility_rule ADD CONSTRAINT fk_compatibility_rule_accessory_variant_id FOREIGN KEY (accessory_variant_id) REFERENCES product_variant (variant_id);
ALTER TABLE rma_request ADD CONSTRAINT fk_rma_request_replacement_variant_id FOREIGN KEY (replacement_variant_id) REFERENCES product_variant (variant_id);
ALTER TABLE rma_request ADD CONSTRAINT fk_rma_request_warranty_id FOREIGN KEY (warranty_id) REFERENCES warranty (warranty_id);
ALTER TABLE inventory_unit ADD CONSTRAINT fk_inventory_unit_variant_id FOREIGN KEY (variant_id) REFERENCES product_variant (variant_id);
ALTER TABLE inventory_balance ADD CONSTRAINT fk_inventory_balance_variant_id FOREIGN KEY (variant_id) REFERENCES product_variant (variant_id);
ALTER TABLE order_item ADD CONSTRAINT fk_order_item_variant_id FOREIGN KEY (variant_id) REFERENCES product_variant (variant_id);
ALTER TABLE shipment ADD CONSTRAINT fk_shipment_order_id FOREIGN KEY (order_id) REFERENCES sales_order (order_id);
ALTER TABLE shipment_item ADD CONSTRAINT fk_shipment_item_order_item_id FOREIGN KEY (order_item_id) REFERENCES order_item (order_item_id);
ALTER TABLE shipment_item ADD CONSTRAINT fk_shipment_item_shipment_id FOREIGN KEY (shipment_id) REFERENCES shipment (shipment_id);
ALTER TABLE unit_allocation ADD CONSTRAINT fk_unit_allocation_inventory_unit_id FOREIGN KEY (inventory_unit_id) REFERENCES inventory_unit (unit_id);
ALTER TABLE warranty ADD CONSTRAINT fk_warranty_allocation_id FOREIGN KEY (allocation_id) REFERENCES unit_allocation (allocation_id);
ALTER TABLE unit_allocation ADD CONSTRAINT fk_unit_allocation_order_item_id FOREIGN KEY (order_item_id) REFERENCES order_item (order_item_id);
ALTER TABLE unit_allocation ADD CONSTRAINT fk_unit_allocation_shipment_item_id FOREIGN KEY (shipment_item_id) REFERENCES shipment_item (shipment_item_id);
ALTER TABLE interaction_event ADD CONSTRAINT fk_interaction_event_customer_id FOREIGN KEY (customer_id) REFERENCES customer (customer_id);
ALTER TABLE recommendation_list ADD CONSTRAINT fk_recommendation_list_primary_variant_id FOREIGN KEY (primary_variant_id) REFERENCES product_variant (variant_id);
ALTER TABLE recommendation_list ADD CONSTRAINT fk_recommendation_list_customer_id FOREIGN KEY (customer_id) REFERENCES customer (customer_id);
ALTER TABLE search_request ADD CONSTRAINT fk_search_request_customer_id FOREIGN KEY (customer_id) REFERENCES customer (customer_id);
ALTER TABLE rma_request ADD CONSTRAINT fk_rma_request_customer_id FOREIGN KEY (customer_id) REFERENCES customer (customer_id);
ALTER TABLE unit_allocation ADD CONSTRAINT fk_unit_allocation_variant_id FOREIGN KEY (variant_id) REFERENCES product_variant (variant_id);
ALTER TABLE interaction_event ADD CONSTRAINT fk_interaction_event_variant_id FOREIGN KEY (variant_id) REFERENCES product_variant (variant_id);
ALTER TABLE catalog_import_item ADD CONSTRAINT fk_catalog_import_item_batch_id FOREIGN KEY (batch_id) REFERENCES catalog_import_batch (batch_id);
ALTER TABLE catalog_import_item ADD CONSTRAINT fk_catalog_import_item_variant_id FOREIGN KEY (imported_variant_id) REFERENCES product_variant (variant_id);
ALTER TABLE catalog_variant_provenance ADD CONSTRAINT fk_catalog_provenance_variant_id FOREIGN KEY (variant_id) REFERENCES product_variant (variant_id);
ALTER TABLE catalog_variant_provenance ADD CONSTRAINT fk_catalog_provenance_batch_id FOREIGN KEY (last_batch_id) REFERENCES catalog_import_batch (batch_id);
ALTER TABLE catalog_image ADD CONSTRAINT fk_catalog_image_variant_id FOREIGN KEY (variant_id) REFERENCES product_variant (variant_id);

-- Shared allocation for new independent identifiers. Joined children reuse the parent ID.
CREATE SEQUENCE techzone_id_seq AS bigint;
COMMENT ON SEQUENCE techzone_id_seq IS 'Use nextval for new independent IDs. Shared primary keys reuse the existing parent ID. Advance after an explicit-ID import before enabling writers.';

ALTER TABLE cart_item
    ADD CONSTRAINT uq_cart_item_cart_variant UNIQUE (cart_id, variant_id),
    ADD CONSTRAINT ck_cart_item_positive_quantity CHECK (quantity > 0);
ALTER TABLE inventory_balance
    ADD CONSTRAINT ck_inventory_nonnegative CHECK (available_qty >= 0 AND reserved_qty >= 0 AND allocated_qty >= 0);
CREATE UNIQUE INDEX ux_customer_address_one_default ON customer_address (customer_id) WHERE is_default;
CREATE INDEX ix_stock_reservation_held_expiry ON stock_reservation (expires_at) WHERE reservation_status = 'HELD';
CREATE INDEX ix_catalog_import_item_batch ON catalog_import_item (batch_id, proposed_action);
CREATE INDEX ix_catalog_index_refresh_kind_time ON catalog_index_refresh (index_kind, requested_at DESC);

ALTER TABLE technical_spec
    ADD CONSTRAINT ck_technical_spec_capacity_unit CHECK (
        upper(btrim(spec_key)) NOT IN ('RAM', 'STORAGE') OR (
            spec_key IN ('RAM', 'STORAGE')
            AND unit IS NOT DISTINCT FROM 'GB'
            AND spec_value ~ '^[0-9]+([.][0-9]+)?$'
        )
    );
COMMENT ON COLUMN technical_spec.spec_value IS 'RAM and STORAGE are decimal capacity values stored as text. Both use the canonical GB unit for numeric comparison.';
COMMENT ON COLUMN stock_reservation.expires_at IS 'UTC timestamp. The first checkout transaction assigns a shared deadline of 15 minutes to all its holds.';

ALTER TABLE user_account ADD CONSTRAINT ck_user_account_account_status CHECK (account_status IN ('ACTIVE', 'SUSPENDED', 'CLOSED'));
ALTER TABLE user_account_role ADD CONSTRAINT ck_user_account_role_role_code CHECK (role_code IN ('CUSTOMER', 'SALES_STAFF', 'WAREHOUSE_STAFF', 'TECHNICIAN', 'STORE_MANAGER', 'SYSTEM_ADMIN'));
ALTER TABLE shopping_cart ADD CONSTRAINT ck_shopping_cart_cart_status CHECK (cart_status IN ('OPEN', 'CHECKOUT_PENDING', 'ABANDONED'));
ALTER TABLE sales_order ADD CONSTRAINT ck_sales_order_order_status CHECK (order_status IN ('PENDING', 'CONFIRMED', 'FULFILLING', 'COMPLETED', 'CANCELLED', 'PENDING_PAYMENT', 'PENDING_REVIEW'));
ALTER TABLE sales_order ADD CONSTRAINT ck_sales_order_checkout_payment_method CHECK (checkout_payment_method IN ('CARD', 'BANK_TRANSFER', 'E_WALLET', 'COD'));
ALTER TABLE payment ADD CONSTRAINT ck_payment_payment_method CHECK (payment_method IN ('CARD', 'BANK_TRANSFER', 'E_WALLET', 'COD'));
ALTER TABLE payment ADD CONSTRAINT ck_payment_payment_status CHECK (payment_status IN ('PENDING', 'AUTHORIZED', 'CAPTURED', 'FAILED', 'CANCELLED', 'UNKNOWN', 'CONFIRMED'));
ALTER TABLE stock_reservation ADD CONSTRAINT ck_stock_reservation_reservation_status CHECK (reservation_status IN ('HELD', 'CONSUMED', 'RELEASED'));
ALTER TABLE gateway_payment_result ADD CONSTRAINT ck_gateway_payment_result_gateway_state CHECK (gateway_state IN ('AUTHORIZED', 'CAPTURED', 'CONFIRMED', 'PENDING', 'DECLINED', 'UNKNOWN', 'NOT_FOUND'));
ALTER TABLE gateway_payment_result ADD CONSTRAINT ck_gateway_payment_result_payment_method CHECK (payment_method IN ('CARD', 'BANK_TRANSFER', 'E_WALLET', 'COD'));
ALTER TABLE inventory_unit ADD CONSTRAINT ck_inventory_unit_unit_status CHECK (unit_status IN ('AVAILABLE', 'ALLOCATED', 'SHIPPED'));
ALTER TABLE shipment ADD CONSTRAINT ck_shipment_shipment_status CHECK (shipment_status IN ('PENDING', 'SHIPPED', 'DELIVERED', 'CANCELLED'));
ALTER TABLE unit_allocation ADD CONSTRAINT ck_unit_allocation_allocation_status CHECK (allocation_status IN ('PENDING', 'ALLOCATED', 'SHIPPED', 'RELEASED'));
ALTER TABLE warranty ADD CONSTRAINT ck_warranty_warranty_status CHECK (warranty_status IN ('PENDING', 'ACTIVE', 'EXPIRED', 'VOIDED'));
ALTER TABLE rma_request ADD CONSTRAINT ck_rma_request_rma_status CHECK (rma_status IN ('SUBMITTED', 'APPROVED', 'REJECTED', 'CLOSED'));
ALTER TABLE catalog_import_batch ADD CONSTRAINT ck_catalog_import_batch_status CHECK (batch_status IN ('PREVIEWED', 'IMPORTED', 'FAILED'));
ALTER TABLE catalog_import_batch ADD CONSTRAINT ck_catalog_import_batch_counts CHECK (item_count >= 0 AND add_count >= 0 AND update_count >= 0 AND skip_count >= 0 AND review_count >= 0 AND item_count = add_count + update_count + skip_count + review_count);
ALTER TABLE catalog_import_item ADD CONSTRAINT ck_catalog_import_item_action CHECK (proposed_action IN ('ADD', 'UPDATE', 'SKIP', 'REVIEW'));
ALTER TABLE catalog_import_item ADD CONSTRAINT ck_catalog_import_item_approval CHECK (approval_status IN ('PENDING', 'APPROVED', 'NOT_APPROVED'));
ALTER TABLE catalog_index_refresh ADD CONSTRAINT ck_catalog_index_refresh_kind CHECK (index_kind IN ('TEXT', 'IMAGE'));
ALTER TABLE catalog_index_refresh ADD CONSTRAINT ck_catalog_index_refresh_status CHECK (refresh_status IN ('RUNNING', 'SUCCEEDED', 'FAILED'));

-- Identity relationships are fixed after creation, including on concurrent updates.
CREATE FUNCTION techzone_guard_identity() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    column_name text;
BEGIN
    FOREACH column_name IN ARRAY TG_ARGV LOOP
        IF (to_jsonb(NEW) -> column_name) IS DISTINCT FROM (to_jsonb(OLD) -> column_name) THEN
            RAISE EXCEPTION '% identity column % is immutable', TG_TABLE_NAME, column_name
                USING ERRCODE = '23514';
        END IF;
    END LOOP;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_cart_identity BEFORE UPDATE OF customer_id ON shopping_cart
    FOR EACH ROW EXECUTE FUNCTION techzone_guard_identity('customer_id');
CREATE TRIGGER trg_order_identity BEFORE UPDATE OF customer_id, cart_id, checkout_payment_method ON sales_order
    FOR EACH ROW EXECUTE FUNCTION techzone_guard_identity('customer_id', 'cart_id', 'checkout_payment_method');
CREATE TRIGGER trg_payment_identity BEFORE UPDATE OF order_id, payment_method, provider_key ON payment
    FOR EACH ROW EXECUTE FUNCTION techzone_guard_identity('order_id', 'payment_method', 'provider_key');
CREATE TRIGGER trg_order_item_identity BEFORE UPDATE OF order_id, variant_id ON order_item
    FOR EACH ROW EXECUTE FUNCTION techzone_guard_identity('order_id', 'variant_id');
CREATE TRIGGER trg_inventory_balance_identity BEFORE UPDATE OF variant_id, warehouse_code ON inventory_balance
    FOR EACH ROW EXECUTE FUNCTION techzone_guard_identity('variant_id', 'warehouse_code');
CREATE TRIGGER trg_allocation_identity BEFORE UPDATE OF order_item_id ON unit_allocation
    FOR EACH ROW EXECUTE FUNCTION techzone_guard_identity('order_item_id');
CREATE TRIGGER trg_warranty_identity BEFORE UPDATE OF allocation_id ON warranty
    FOR EACH ROW EXECUTE FUNCTION techzone_guard_identity('allocation_id');

CREATE FUNCTION techzone_guard_order_owner() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM shopping_cart c WHERE c.cart_id = NEW.cart_id AND c.customer_id = NEW.customer_id) THEN
        RAISE EXCEPTION 'order customer must own its cart' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_order_owner BEFORE INSERT OR UPDATE OF cart_id, customer_id ON sales_order
    FOR EACH ROW EXECUTE FUNCTION techzone_guard_order_owner();

CREATE FUNCTION techzone_guard_gateway_method() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM payment p WHERE p.payment_id = NEW.payment_id AND p.payment_method = NEW.payment_method) THEN
        RAISE EXCEPTION 'gateway method must match the payment attempt' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_gateway_method BEFORE INSERT OR UPDATE OF payment_id, payment_method ON gateway_payment_result
    FOR EACH ROW EXECUTE FUNCTION techzone_guard_gateway_method();

CREATE FUNCTION techzone_guard_reservation_variant() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM order_item i JOIN inventory_balance b ON b.variant_id = i.variant_id
        WHERE i.order_item_id = NEW.order_item_id AND b.inventory_balance_id = NEW.inventory_balance_id
    ) THEN
        RAISE EXCEPTION 'reservation must reference inventory of the order item SKU' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_reservation_variant BEFORE INSERT OR UPDATE OF order_item_id, inventory_balance_id ON stock_reservation
    FOR EACH ROW EXECUTE FUNCTION techzone_guard_reservation_variant();

CREATE FUNCTION techzone_guard_rma_owner() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM warranty w
        JOIN unit_allocation a ON a.allocation_id = w.allocation_id
        JOIN order_item i ON i.order_item_id = a.order_item_id
        JOIN sales_order o ON o.order_id = i.order_id
        WHERE w.warranty_id = NEW.warranty_id AND o.customer_id = NEW.customer_id
    ) THEN
        RAISE EXCEPTION 'RMA customer must own the order covered by the warranty' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_rma_owner BEFORE INSERT OR UPDATE OF customer_id, warranty_id ON rma_request
    FOR EACH ROW EXECUTE FUNCTION techzone_guard_rma_owner();

-- Catalog source / technical verification / commercial approval separation.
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

-- Catalog quality policy and independently licensed raster assets (8B.2).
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
 NOT EXISTS(SELECT 1 FROM catalog_variant_provenance p JOIN catalog_import_batch b ON b.batch_id=p.last_batch_id
            WHERE p.variant_id=id AND p.source_key IN ('TECHZONE_TGDD_V1','TECHAPI_CC_BY_SA_V1') AND b.normalization_version<>'8B2')
 AND COALESCE(
  (SELECT d.sellable AND (d.decision='APPROVED' OR (d.decision='SYNTHETIC_TEST' AND synthetic_profile
    AND EXISTS(SELECT 1 FROM catalog_environment WHERE singleton AND environment IN ('TEST','DEMO'))))
   FROM catalog_commercial_decision d WHERE d.variant_id=id),
  NOT EXISTS(SELECT 1 FROM catalog_variant_provenance p WHERE p.variant_id=id))
$$;

-- 8B.3: apply after governance and quality. No historical timestamp or catalog rewrite.
CREATE TABLE IF NOT EXISTS confirmation_notification (
 order_id bigint PRIMARY KEY REFERENCES sales_order(order_id) ON DELETE CASCADE,
 delivery_key varchar(255) NOT NULL UNIQUE,
 recipient_email varchar(255),
 order_number varchar(32) NOT NULL,
 notification_status varchar(16) NOT NULL CONSTRAINT ck_confirmation_notification_status CHECK(notification_status IN ('PENDING','SENT','FAILED')),
 attempt_count integer NOT NULL DEFAULT 0 CHECK(attempt_count >= 0),
 created_at timestamp NOT NULL,
 next_attempt_at timestamp NOT NULL,
 sent_at timestamp,
 last_error varchar(2000),
 CHECK((notification_status='SENT') = (sent_at IS NOT NULL))
);
CREATE INDEX IF NOT EXISTS ix_confirmation_notification_due
 ON confirmation_notification(next_attempt_at,order_id) WHERE notification_status='PENDING';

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
