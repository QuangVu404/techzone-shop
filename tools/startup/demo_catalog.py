"""Seed the dedicated DEMO installation exclusively with thegioididong.com products (TECHZONE_TGDD_V1).

Authored inventory and technician-attested compatibility rules reference real crawled TGDD SKUs.
The journal avoids resetting carts/stock on restart. Imports themselves support replay.
"""
import json


def prepare_compatibility(main, root, state, save, sha):
    """Apply only explicitly reviewed DEMO facts/pairs, independently of the catalog seed journal."""
    for version in (1, 2):
        _apply_compatibility_review(main, root, state, save, sha, version)


def _apply_compatibility_review(main, root, state, save, sha, version):
    manifest = root / ('data/demo/compatibility-review-v%s.json' % version)
    signature = sha(manifest)
    journal = state / ('compatibility-review.json' if version == 1 else 'compatibility-review-v%s.json' % version)
    if journal.exists():
        if json.loads(journal.read_text('utf8')) != signature:
            raise RuntimeError('Compatibility review changed; use an explicit reviewed migration')
        print('Compatibility review: CURRENT', flush=True)
        return
    review = json.loads(manifest.read_text('utf8'))
    if (review.get('schemaVersion') != 1 or review.get('purpose') != 'SYNTHETIC_TEST'
            or review.get('sourceKey') != 'TECHZONE_TGDD_V1'):
        raise ValueError('Only the pinned DEMO compatibility review is accepted')
    if version > 1:
        _validate_coverage_review(review, root)
    payload = json.dumps(review, ensure_ascii=True).replace("'", "''")
    delimiter = '$uc12_' + signature[:16] + '$'
    main.sql("BEGIN;\nDO " + delimiter + "\n" + """
    DECLARE
      review jsonb := '""" + payload + """'::jsonb;
      item jsonb; target bigint; primary_id bigint; accessory_id bigint;
      fact technical_spec%ROWTYPE;
      reviewed_at timestamp := timezone('UTC', clock_timestamp());
    BEGIN
      IF NOT EXISTS(SELECT 1 FROM catalog_environment WHERE singleton AND environment='DEMO') THEN
        RAISE EXCEPTION 'Compatibility DEMO review cannot run outside DEMO';
      END IF;
      IF NOT EXISTS(SELECT 1 FROM user_account a JOIN user_account_role r USING(user_id)
        WHERE a.auth_subject=review->>'reviewedBy' AND a.account_status='ACTIVE' AND r.role_code='TECHNICIAN') THEN
        RAISE EXCEPTION 'Compatibility review requires an active technician';
      END IF;
      FOR item IN SELECT value FROM jsonb_array_elements(review->'revocations') LOOP
        SELECT v.variant_id INTO STRICT target FROM product_variant v JOIN catalog_variant_provenance p USING(variant_id)
          WHERE v.sku=item->>'sku' AND p.source_key=review->>'sourceKey';
        SELECT * INTO STRICT fact FROM technical_spec WHERE variant_id=target AND spec_key=item->>'key' FOR UPDATE;
        IF fact.spec_value IS DISTINCT FROM item->>'value' OR fact.unit IS DISTINCT FROM item->>'unit'
          OR fact.source IS DISTINCT FROM review->>'sourceKey' THEN
          RAISE EXCEPTION 'Revocation no longer matches the reviewed legacy fact';
        END IF;
        IF fact.verified_at IS NOT NULL THEN
          IF NOT EXISTS(SELECT 1 FROM technical_spec_verification t WHERE t.technical_spec_id=fact.technical_spec_id
            AND t.verified_by=review->>'reviewedBy' AND t.spec_key=fact.spec_key AND t.spec_value=fact.spec_value
            AND t.unit IS NOT DISTINCT FROM fact.unit AND t.source=fact.source AND t.verified_at=fact.verified_at) THEN
            RAISE EXCEPTION 'Refusing to revoke an unexpected attestation';
          END IF;
          INSERT INTO catalog_verified_at_correction(technical_spec_id,expected_variant_id,expected_source,expected_key,
            expected_value,expected_unit,expected_verified_at,reviewed_by,reviewed_at,evidence,applied_at)
            SELECT fact.technical_spec_id,target,fact.source,fact.spec_key,fact.spec_value,fact.unit,fact.verified_at,
              review->>'reviewedBy',reviewed_at,
              json_build_object('reason',item->>'reason','previousAttestation',row_to_json(t))::text,reviewed_at
            FROM technical_spec_verification t WHERE t.technical_spec_id=fact.technical_spec_id;
          DELETE FROM technical_spec_verification WHERE technical_spec_id=fact.technical_spec_id;
          UPDATE technical_spec SET verified_at=NULL WHERE technical_spec_id=fact.technical_spec_id;
        END IF;
      END LOOP;
      FOR item IN SELECT value FROM jsonb_array_elements(review->'facts') LOOP
        SELECT v.variant_id INTO STRICT target FROM product_variant v JOIN catalog_variant_provenance p USING(variant_id)
          WHERE v.sku=item->>'sku' AND p.source_key=review->>'sourceKey' FOR UPDATE OF v;
        IF item ? 'guard' AND NOT EXISTS(SELECT 1 FROM technical_spec s WHERE s.variant_id=target
          AND s.spec_key=item->'guard'->>'key' AND s.spec_value=item->'guard'->>'value'
          AND s.unit IS NOT DISTINCT FROM item->'guard'->>'unit' AND s.source=review->>'sourceKey') THEN
          RAISE EXCEPTION 'Live technical input changed since document review for %',item->>'sku';
        END IF;
        IF (SELECT count(*) FROM technical_spec WHERE variant_id=target AND upper(spec_key)=upper(item->>'key')) > 1 THEN
          RAISE EXCEPTION 'Ambiguous technical fact for %',item->>'sku';
        END IF;
        SELECT * INTO fact FROM technical_spec WHERE variant_id=target AND upper(spec_key)=upper(item->>'key') FOR UPDATE;
        IF NOT FOUND THEN
          IF NOT coalesce((item->>'create')::boolean,false) THEN
            RAISE EXCEPTION 'Reviewed fact missing for %',item->>'sku';
          END IF;
          INSERT INTO technical_spec(technical_spec_id,spec_key,spec_value,unit,source,variant_id)
            VALUES(nextval('techzone_id_seq'),item->>'key',item->>'value',item->>'unit',review->>'sourceKey',target)
            RETURNING * INTO fact;
        END IF;
        IF fact.spec_value IS DISTINCT FROM item->>'value' OR fact.unit IS DISTINCT FROM item->>'unit'
          OR fact.source IS DISTINCT FROM review->>'sourceKey' THEN
          RAISE EXCEPTION 'Review no longer matches live fact for % / %',item->>'sku',item->>'key';
        END IF;
        UPDATE technical_spec SET verified_at=coalesce(verified_at,reviewed_at)
          WHERE technical_spec_id=fact.technical_spec_id RETURNING * INTO fact;
        INSERT INTO technical_spec_verification(technical_spec_id,spec_key,spec_value,unit,source,verified_at,verified_by,evidence)
          VALUES(fact.technical_spec_id,fact.spec_key,fact.spec_value,fact.unit,fact.source,fact.verified_at,
            review->>'reviewedBy','DEMO document review: ' || (item->>'evidence')) ON CONFLICT DO NOTHING;
        IF NOT EXISTS(SELECT 1 FROM technical_spec_verification t WHERE t.technical_spec_id=fact.technical_spec_id
          AND t.spec_key=fact.spec_key AND t.spec_value=fact.spec_value AND t.unit IS NOT DISTINCT FROM fact.unit
          AND t.source=fact.source AND t.verified_at=fact.verified_at) THEN
          RAISE EXCEPTION 'Existing attestation conflicts with reviewed fact';
        END IF;
      END LOOP;
      FOR item IN SELECT value FROM jsonb_array_elements(review->'rules') LOOP
        SELECT variant_id INTO STRICT primary_id FROM product_variant WHERE sku=item->>'primarySku';
        SELECT variant_id INTO STRICT accessory_id FROM product_variant WHERE sku=item->>'accessorySku';
        -- Preserve all rejections. UC08/UC12 will still block conflicting true/false rows.
        IF NOT EXISTS(SELECT 1 FROM compatibility_rule WHERE primary_variant_id=primary_id AND accessory_variant_id=accessory_id) THEN
          INSERT INTO compatibility_rule VALUES(nextval('techzone_id_seq'),true,item->>'type',item->>'reason',reviewed_at,primary_id,accessory_id);
        ELSE
          UPDATE compatibility_rule SET rationale=item->>'reason'
            WHERE primary_variant_id=primary_id AND accessory_variant_id=accessory_id AND is_approved AND rule_type=item->>'type';
        END IF;
      END LOOP;
    END
    """ + delimiter + ";\nCOMMIT;")
    save(journal, signature)
    print('Compatibility review: %s explicit facts, %s reviewed pairs' % (len(review['facts']), len(review['rules'])), flush=True)


def _validate_coverage_review(review, root):
    """Validate the authored review's evidence and scope; crawling never invokes this write path."""
    import re
    items = {i['sku']: i for i in json.loads((root / 'data/catalog/techzone-crawled-v1-snapshot.json').read_text('utf8'))['items']}
    sources = {s['sku']: s for s in review['sources']}
    primary = {sku for sku, i in items.items() if i['category'] in ('Computer', 'Smartphone')}
    covered = {r['primarySku'] for r in review['rules']}
    if covered != primary:
        raise ValueError('Coverage review must explicitly cover every computer and smartphone SKU')
    for sku, source in sources.items():
        if (sku not in items or source['sourceUrl'] != items[sku]['sourceUrl']
                or source['resolvedUrl'] != source['sourceUrl']
                or not re.fullmatch('[a-f0-9]{64}', source['pageSha256'])
                or not source['publishedName'] or not source['observed']):
            raise ValueError('Review evidence does not match the catalog identity')
    for fact in review['facts']:
        if fact['sku'] not in sources or not fact.get('evidence'):
            raise ValueError('Reviewed fact requires source evidence')
        if fact['create'] and not fact.get('guard'):
            raise ValueError('New reviewed capability requires a live-input guard')
    pairs = [(r['primarySku'], r['accessorySku']) for r in review['rules']]
    if len(set(pairs)) != len(pairs) or any(p == a for p, a in pairs):
        raise ValueError('Duplicate or self-referential compatibility pair')
    if any(p not in sources or a not in sources for p, a in pairs):
        raise ValueError('Both sides of every reviewed pair require source evidence')


def prepare(main, root, state, save, sha):
    inputs = [
        root / 'data/demo/business-seed.sql',
        root / 'data/demo/techzone-crawled-v1-approval.json',
        root / 'data/catalog/techzone-crawled-v1-snapshot.json',
        root / 'data/demo/crawled-image-manifest.json',
    ]
    signature = {p.relative_to(root).as_posix(): sha(p) for p in inputs}
    journal = state / 'demo-catalog.json'
    if journal.exists():
        if json.loads(journal.read_text('utf8')) != signature:
            raise RuntimeError('Demo seed changed; review an explicit migration rather than resetting existing orders/stock')
        print('Demo catalog: CURRENT (stock, carts and orders retained)', flush=True)
        return
    print('Import DEMO catalog exclusively from thegioididong.com snapshot', flush=True)
    main.sql(inputs[0].read_text('utf8'))

    def cli(command, properties=()):
        return main.dc(
            'run', '--rm', '--no-deps', 'app',
            '--techzone.catalog.command=' + command,
            *['--techzone.catalog.' + p for p in properties],
            name='seed-' + command,
        )

    props = [
        'source-key=TECHZONE_TGDD_V1',
        'source-location=file:/catalog/source/techzone-crawled-v1-snapshot.json',
        'approval-location=file:/catalog/demo/techzone-crawled-v1-approval.json',
    ]
    cli('preview', props)
    cli('import', props)
    cli('import', props)

    # Create operator staff account, DEMO-LOCAL inventory, and technician-attested compatibility
    # rules between real crawled TGDD Laptop/Smartphone SKUs and TGDD Mouse/Charger/Cable SKUs.
    main.sql("""BEGIN;
      insert into app_user(user_id,created_at,updated_at) values(900001,now(),now()) on conflict do nothing;
      insert into staff(staff_id,employee_code) values(900001,'DEMO-TECH') on conflict do nothing;
      insert into user_account(user_id,auth_subject,account_status) values(900001,'demo-tech-reviewer','ACTIVE') on conflict do nothing;
      insert into user_account_role(user_id,role_code) values(900001,'STORE_MANAGER'),(900001,'TECHNICIAN') on conflict do nothing;
      select setval('techzone_id_seq',greatest((select last_value from techzone_id_seq),900001));

      insert into inventory_balance(inventory_balance_id,variant_id,warehouse_code,available_qty,reserved_qty,allocated_qty,reorder_threshold,updated_at)
      select nextval('techzone_id_seq'),v.variant_id,'DEMO-LOCAL',50,0,0,2,now() from product_variant v
      where not exists(select 1 from inventory_balance b where b.variant_id=v.variant_id);

      -- Attest one technical connectivity fact on the curated TGDD compatibility pair so UC12 has verified evidence
      with targets as (
        select s.technical_spec_id, s.spec_key, s.spec_value, s.unit, s.source
        from technical_spec s join product_variant v using(variant_id)
        where (v.sku in ('TZ-CMP-5EC1B11CF6','TZ-CMP-127260F596') and s.spec_key='PORTS')
           or (v.sku in ('TZ-PHO-5B50B48FB9','TZ-MOU-2C0C01A33E','TZ-CHG-9A9C0E6F70','TZ-CBL-908E396DFD') and s.spec_key='CONNECTOR')
      ), upd as (
        update technical_spec s set verified_at = timestamp '2026-12-03 12:30:00'
        from targets t where s.technical_spec_id = t.technical_spec_id
        returning s.technical_spec_id, s.spec_key, s.spec_value, s.unit, s.source, s.verified_at
      )
      insert into technical_spec_verification(technical_spec_id,spec_key,spec_value,unit,source,verified_at,verified_by,evidence)
      select technical_spec_id,spec_key,spec_value,unit,source,verified_at,'demo-tech-reviewer',
             'Đối chiếu trực tiếp thông số cổng kết nối USB-C/Bluetooth trên trang sản phẩm thegioididong.com'
      from upd on conflict (technical_spec_id) do nothing;

      insert into compatibility_rule(rule_id,is_approved,rule_type,rationale,verified_at,primary_variant_id,accessory_variant_id)
      select nextval('techzone_id_seq'), true, 'HID_BLUETOOTH',
             'MacBook Air M5 hỗ trợ chuẩn Bluetooth và cổng Type-C tương thích với chuột Logitech MX Master 4.',
             timestamp '2026-12-03 12:30:00', p.variant_id, a.variant_id
      from product_variant p, product_variant a
      where p.sku='TZ-CMP-5EC1B11CF6' and a.sku='TZ-MOU-2C0C01A33E'
        and not exists(select 1 from compatibility_rule r where r.primary_variant_id=p.variant_id and r.accessory_variant_id=a.variant_id);

      insert into compatibility_rule(rule_id,is_approved,rule_type,rationale,verified_at,primary_variant_id,accessory_variant_id)
      select nextval('techzone_id_seq'), true, 'USB_C_PD',
             'MacBook Air M5 hỗ trợ sạc và truyền dữ liệu qua cáp Type-C 100W Xmobile DS1706C.',
             timestamp '2026-12-03 12:30:00', p.variant_id, a.variant_id
      from product_variant p, product_variant a
      where p.sku='TZ-CMP-5EC1B11CF6' and a.sku='TZ-CBL-908E396DFD'
        and not exists(select 1 from compatibility_rule r where r.primary_variant_id=p.variant_id and r.accessory_variant_id=a.variant_id);

      insert into compatibility_rule(rule_id,is_approved,rule_type,rationale,verified_at,primary_variant_id,accessory_variant_id)
      select nextval('techzone_id_seq'), true, 'USB_C_CHARGER',
             'Apple iPhone 15 trang bị cổng sạc USB-C tương thích củ sạc nhanh Apple Dynamic 40W-60W MGTU4.',
             timestamp '2026-12-03 12:30:00', p.variant_id, a.variant_id
      from product_variant p, product_variant a
      where p.sku='TZ-PHO-5B50B48FB9' and a.sku='TZ-CHG-9A9C0E6F70'
        and not exists(select 1 from compatibility_rule r where r.primary_variant_id=p.variant_id and r.accessory_variant_id=a.variant_id);
      COMMIT;""")
    cli('import-licensed-images', ['image-manifest=file:/catalog/demo/crawled-image-manifest.json'])
    cli('refresh-index')
    save(journal, signature)
