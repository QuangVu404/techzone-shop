"""Seed the dedicated DEMO installation through the existing catalog pipelines.

Authored inventory is demo business data, never inferred from upstream specifications.
The journal avoids resetting carts/stock on restart. Imports themselves support replay.
"""
import json


def prepare(main, root, state, save, sha):
    inputs=[root/'data/demo/business-seed.sql',root/'data/demo/techapi-approval.json',
            root/'data/catalog/techapi-products-v1-snapshot.json',
            root/'docs/evaluation/image-demo-feed-v1.json',root/'docs/evaluation/image-demo-approval-v1.json',
            root/'docs/evaluation/image-rights-manifest-v1.json']
    signature={p.relative_to(root).as_posix():sha(p) for p in inputs}
    journal=state/'demo-catalog.json'
    if journal.exists():
        if json.loads(journal.read_text('utf8'))!=signature:
            raise RuntimeError('Demo seed changed; review an explicit migration rather than resetting existing orders/stock')
        print('Demo catalog: CURRENT (stock, carts and orders retained)',flush=True)
        return
    print('Import DEMO catalog and authored business fixtures',flush=True)
    main.sql(inputs[0].read_text('utf8'))
    def cli(command, properties=()):
        return main.dc('run','--rm','--no-deps','app','--techzone.catalog.command='+command,
                       *['--techzone.catalog.'+p for p in properties],name='seed-'+command)
    for props in (
        ['source-key=TECHAPI_CC_BY_SA_V1','source-location=file:/catalog/source/techapi-products-v1-snapshot.json',
         'approval-location=file:/catalog/demo/techapi-approval.json'],
        ['source-key=TECHZONE_FIXTURE_V1','source-location=file:/app/docs/evaluation/image-demo-feed-v1.json',
         'approval-location=file:/app/docs/evaluation/image-demo-approval-v1.json']):
        cli('preview',props);cli('import',props);cli('import',props)
    main.sql("""BEGIN;
      insert into app_user(user_id,created_at,updated_at) values(900001,now(),now()) on conflict do nothing;
      insert into staff(staff_id,employee_code) values(900001,'DEMO-RIGHTS') on conflict do nothing;
      insert into user_account(user_id,auth_subject,account_status) values(900001,'image-demo-rights-reviewer','ACTIVE') on conflict do nothing;
      insert into user_account_role(user_id,role_code) values(900001,'STORE_MANAGER') on conflict do nothing;
      select setval('techzone_id_seq',greatest((select last_value from techzone_id_seq),900001));
      insert into inventory_balance(inventory_balance_id,variant_id,warehouse_code,available_qty,reserved_qty,allocated_qty,reorder_threshold,updated_at)
      select nextval('techzone_id_seq'),v.variant_id,'DEMO-LOCAL',50,0,0,2,now() from product_variant v
      where not exists(select 1 from inventory_balance b where b.variant_id=v.variant_id);
      COMMIT;""")
    cli('import-licensed-images',['image-manifest=file:/app/docs/evaluation/image-rights-manifest-v1.json'])
    cli('refresh-index')
    save(journal,signature)
