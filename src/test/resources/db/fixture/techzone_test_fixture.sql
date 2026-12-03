-- Integration-test business fixture only. Load after docs/reference/TechZone_PostgreSQL.sql.
-- Development catalog data must enter through CatalogImportCli and an approved manifest.
BEGIN;
UPDATE catalog_environment SET environment='TEST' WHERE singleton;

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

INSERT INTO product(product_id, product_name, brand_name, category, description, image_url, is_active) VALUES
    (2001, 'TechZone Atlas 14', 'TechZone', 'Computer', 'Laptop mỏng nhẹ dành cho học tập và làm việc.', NULL, true),
    (2002, 'TechZone Nova X', 'TechZone', 'Smartphone', 'Điện thoại Android 5G với camera chống rung.', NULL, true),
    (2003, 'Orbit USB-C Dock', 'Orbit', 'Peripheral', 'Dock USB-C hỗ trợ màn hình và mạng có dây.', NULL, true),
    (2004, 'Orbit Silent Mouse', 'Orbit', 'Peripheral', 'Chuột không dây yên tĩnh.', NULL, true),
    (2005, 'Nova X Silicone Case', 'TechZone', 'MobileAccessory', 'Ốp lưng silicone cho Nova X.', NULL, true),
    (2006, 'Legacy Notebook', 'TechZone', 'Computer', 'Sản phẩm ngừng kinh doanh dùng để kiểm thử 404.', NULL, false)
ON CONFLICT (product_id) DO NOTHING;

INSERT INTO computer(product_id, computer_type, form_factor, is_workstation) VALUES
    (2001, 'Laptop', 'Clamshell', false),
    (2006, 'Laptop', 'Clamshell', false)
ON CONFLICT (product_id) DO NOTHING;

INSERT INTO smartphone(product_id, operating_system_family, form_factor, biometric_methods, ip_rating) VALUES
    (2002, 'Android', 'Slate', '["fingerprint","face"]', 'IP68')
ON CONFLICT (product_id) DO NOTHING;

INSERT INTO peripheral(product_id, peripheral_type, connection_types) VALUES
    (2003, 'Dock', '["USB-C"]'),
    (2004, 'Mouse', '["Bluetooth","USB"]')
ON CONFLICT (product_id) DO NOTHING;

INSERT INTO mobile_accessory(product_id, accessory_type, materials) VALUES
    (2005, 'PhoneCase', '["silicone"]')
ON CONFLICT (product_id) DO NOTHING;

INSERT INTO product_variant(variant_id, sku, variant_name, price, sale_price, warranty_months, product_id) VALUES
    (3001, 'TZ-ATLAS-16-512', '16 GB / 512 GB', 24990000.00, 23990000.00, 24, 2001),
    (3002, 'TZ-ATLAS-32-1TB', '32 GB / 1 TB', 29990000.00, NULL, 24, 2001),
    (3003, 'TZ-NOVA-X-256', '8 GB / 256 GB', 16990000.00, 15990000.00, 12, 2002),
    (3004, 'ORBIT-DOCK-12', '12-in-1', 2490000.00, NULL, 12, 2003),
    (3005, 'ORBIT-MOUSE-SILENT', 'Graphite', 690000.00, 590000.00, 12, 2004),
    (3006, 'TZ-NOVA-X-CASE', 'Midnight', 390000.00, NULL, 3, 2005),
    (3007, 'TZ-LEGACY-8-256', '8 GB / 256 GB', 9990000.00, NULL, 12, 2006)
ON CONFLICT (variant_id) DO NOTHING;

INSERT INTO technical_spec(technical_spec_id, spec_key, spec_value, unit, source, verified_at, variant_id) VALUES
    (4001, 'RAM', '16', 'GB', 'TechZone demo catalogue', timestamp '2026-01-10 01:00:00', 3001),
    (4002, 'STORAGE', '512', 'GB', 'TechZone demo catalogue', timestamp '2026-01-10 01:00:00', 3001),
    (4003, 'CPU', 'Intel Core Ultra 5', NULL, 'TechZone demo catalogue', timestamp '2026-01-10 01:00:00', 3001),
    (4004, 'RAM', '32', 'GB', 'TechZone demo catalogue', timestamp '2026-01-10 01:00:00', 3002),
    (4005, 'STORAGE', '1000', 'GB', 'TechZone demo catalogue', timestamp '2026-01-10 01:00:00', 3002),
    (4006, 'CPU', 'Intel Core Ultra 7', NULL, 'TechZone demo catalogue', timestamp '2026-01-10 01:00:00', 3002),
    (4007, 'RAM', '8', 'GB', 'TechZone demo catalogue', timestamp '2026-01-10 01:00:00', 3003),
    (4008, 'STORAGE', '256', 'GB', 'TechZone demo catalogue', timestamp '2026-01-10 01:00:00', 3003),
    (4009, 'CONNECTOR', 'USB-C', NULL, 'Orbit demo catalogue', timestamp '2026-01-10 01:00:00', 3004),
    (4010, 'PORTS', '12', NULL, 'Orbit demo catalogue', timestamp '2026-01-10 01:00:00', 3004),
    (4011, 'CONNECTOR', 'Bluetooth', NULL, 'Orbit demo catalogue', timestamp '2026-01-10 01:00:00', 3005),
    (4012, 'MODEL', 'Nova X', NULL, 'TechZone demo catalogue', timestamp '2026-01-10 01:00:00', 3006),
    (4013, 'RAM', '8', 'GB', 'TechZone demo catalogue', timestamp '2026-01-10 01:00:00', 3007),
    (4014, 'STORAGE', '256', 'GB', 'TechZone demo catalogue', timestamp '2026-01-10 01:00:00', 3007),
    (4015, 'PORTS', 'USB-C DisplayPort Power Delivery', NULL, 'TechZone demo catalogue', timestamp '2026-01-10 01:00:00', 3001),
    (4016, 'BLUETOOTH', '5.3', NULL, 'TechZone demo catalogue', timestamp '2026-01-10 01:00:00', 3001),
    (4017, 'POWER_DELIVERY', '100', 'W', 'Orbit demo catalogue', timestamp '2026-01-10 01:00:00', 3004),
    (4018, 'DEVICE_MODEL', 'Nova X', NULL, 'TechZone demo catalogue', timestamp '2026-01-10 01:00:00', 3003),
    (4019, 'SUPPORTED_MODEL', 'Nova X', NULL, 'TechZone demo catalogue', timestamp '2026-01-10 01:00:00', 3006)
ON CONFLICT (technical_spec_id) DO NOTHING;

INSERT INTO compatibility_rule(rule_id, is_approved, rule_type, rationale, verified_at, primary_variant_id, accessory_variant_id) VALUES
    (5001, true, 'USB_C_DOCK', 'Atlas 14 exposes USB-C DisplayPort and Power Delivery.', timestamp '2026-01-10 01:00:00', 3001, 3004),
    (5002, true, 'HID', 'Mouse supports Bluetooth used by Atlas 14.', timestamp '2026-01-10 01:00:00', 3001, 3005),
    (5003, true, 'MODEL_FIT', 'Case is manufactured for Nova X.', timestamp '2026-01-10 01:00:00', 3003, 3006),
    (5004, false, 'MODEL_FIT', 'Rejected cross-model fit used by eligibility tests.', timestamp '2026-01-10 01:00:00', 3001, 3006)
ON CONFLICT (rule_id) DO NOTHING;

INSERT INTO inventory_balance(inventory_balance_id, variant_id, warehouse_code, available_qty, reserved_qty, allocated_qty, reorder_threshold, updated_at) VALUES
    (6001, 3001, 'HCM-01', 8, 0, 0, 2, timestamp '2026-01-10 01:00:00'),
    (6002, 3002, 'HCM-01', 4, 0, 0, 1, timestamp '2026-01-10 01:00:00'),
    (6003, 3003, 'HCM-01', 10, 0, 0, 2, timestamp '2026-01-10 01:00:00'),
    (6004, 3004, 'HCM-01', 5, 0, 0, 1, timestamp '2026-01-10 01:00:00'),
    (6005, 3005, 'HCM-01', 0, 0, 0, 2, timestamp '2026-01-10 01:00:00'),
    (6006, 3006, 'HCM-01', 12, 0, 0, 3, timestamp '2026-01-10 01:00:00'),
    (6007, 3007, 'HCM-01', 1, 0, 0, 1, timestamp '2026-01-10 01:00:00')
ON CONFLICT (inventory_balance_id) DO NOTHING;

INSERT INTO cart_item(cart_item_id, quantity, unit_price_snapshot, added_at, cart_id, variant_id) VALUES
    (7001, 1, 23990000.00, timestamp '2026-01-10 01:00:00', 1301, 3001)
ON CONFLICT (cart_item_id) DO NOTHING;

-- Manual fixture IDs must stay behind the shared application sequence.
SELECT setval('techzone_id_seq', GREATEST((SELECT last_value FROM techzone_id_seq), 100000), true);

COMMIT;
