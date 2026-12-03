-- Academic DEMO accounts and carts only.
-- 100% of catalog products, variants, specifications and images are imported from thegioididong.com (TECHZONE_TGDD_V1).
BEGIN;
UPDATE catalog_environment SET environment='DEMO' WHERE singleton;

INSERT INTO app_user(user_id, email, phone_number, created_at, updated_at) VALUES
    (1001, 'alice.catalog@example.test', '0900000001', timestamp '2026-01-10 01:00:00', timestamp '2026-01-10 01:00:00'),
    (1002, 'bob.checkout@example.test', '0900000002', timestamp '2026-01-10 01:00:00', timestamp '2026-01-10 01:00:00')
ON CONFLICT (user_id) DO NOTHING;

INSERT INTO customer(customer_id) VALUES (1001), (1002)
ON CONFLICT (customer_id) DO NOTHING;

INSERT INTO user_account(user_id, auth_subject, account_status) VALUES
    (1001, 'demo-customer-active', 'ACTIVE'),
    (1002, 'demo-customer-suspended', 'SUSPENDED')
ON CONFLICT (user_id) DO NOTHING;

INSERT INTO user_account_role(user_id, role_code) VALUES
    (1001, 'CUSTOMER'),
    (1002, 'CUSTOMER')
ON CONFLICT (user_id, role_code) DO NOTHING;

INSERT INTO full_name(full_name_id, user_id, display_name, family_name, given_name) VALUES
    (1101, 1001, 'Alice Demo', 'Demo', 'Alice'),
    (1102, 1002, 'Bob Demo', 'Demo', 'Bob')
ON CONFLICT (full_name_id) DO NOTHING;

INSERT INTO customer_address(address_id, customer_id, label, address_line, ward, district, province_or_city, country_code, is_default) VALUES
    (1201, 1001, 'Nhà', '01 Nguyễn Huệ', 'Bến Nghé', 'Quận 1', 'Hồ Chí Minh', 'VN', true),
    (1202, 1002, 'Nhà', '02 Lê Lợi', 'Bến Thành', 'Quận 1', 'Hồ Chí Minh', 'VN', true)
ON CONFLICT (address_id) DO NOTHING;

INSERT INTO shopping_cart(cart_id, customer_id, cart_status, session_key, created_at, updated_at) VALUES
    (1301, 1001, 'OPEN', 'demo-active-cart', timestamp '2026-01-10 01:00:00', timestamp '2026-01-10 01:00:00'),
    (1302, 1002, 'OPEN', 'demo-suspended-cart', timestamp '2026-01-10 01:00:00', timestamp '2026-01-10 01:00:00')
ON CONFLICT (cart_id) DO NOTHING;

-- Manual fixture IDs must stay behind the shared application sequence.
SELECT setval('techzone_id_seq', GREATEST((SELECT last_value FROM techzone_id_seq), 100000), true);

COMMIT;
