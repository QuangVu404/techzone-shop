"""First startup from a temporary clean source tree and new owned PostgreSQL volumes.

Reuses only SHA-checked model downloads, never an application database/index/state.
Uses the central driver unchanged via module constants for an isolated test namespace.
Removes the temporary source after stopping its containers; no second deliverable.
"""
from pathlib import Path
import argparse, contextlib, hashlib, importlib.util, json, re, shutil, subprocess, tempfile, time
import sys

ROOT = Path(__file__).resolve().parents[1]


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--evidence-dir', type=Path, required=True)
    p.add_argument('--run-id', required=True)
    p.add_argument('--full-journey', action='store_true', help='Also run existing demo browser acceptance/catalog sweep and verify FR12 plus restart')
    p.add_argument('--catalog-checkout', action='store_true', help='With --full-journey, also purchase all 292 crawled SKUs in the new database')
    a = p.parse_args()
    if a.catalog_checkout and not a.full_journey:
        p.error('--catalog-checkout requires --full-journey')
    if not re.fullmatch(r'[a-z0-9][a-z0-9-]{1,35}', a.run_id):
        raise ValueError('Use a short lowercase/digit/hyphen run-id')
    evidence = a.evidence_dir.resolve()
    if not evidence.is_relative_to(ROOT / 'out/reports') or evidence.exists():
        raise ValueError('Use a new evidence directory')
    evidence.mkdir(parents=True)
    temporary = Path(tempfile.mkdtemp(prefix='demo-clean-', dir=ROOT / 'out'))
    stack = None
    try:
        for name in ('src', 'tools', 'docs', 'data', 'docker'):
            shutil.copytree(ROOT / name, temporary / name, ignore=shutil.ignore_patterns('__pycache__', '*.pyc'))
        for name in ('pom.xml', 'compose.yaml', '.dockerignore', '.gitattributes', 'start.ps1', 'start.sh', 'README.md', 'AGENTS.md'):
            shutil.copy2(ROOT / name, temporary / name)
        spec = importlib.util.spec_from_file_location('clean_driver', temporary / 'tools/primary.py')
        driver = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(driver)
        driver.PROJECT = 'techzone-reproduction-' + a.run_id
        driver.STATE = temporary / 'out/demo'
        args = argparse.Namespace(action='start', http_port=18084, auth_port=18085, model_root=str(ROOT / 'out/models'))
        source_files = [
            ROOT / 'pom.xml', ROOT / 'compose.yaml', ROOT / 'tools/primary.py', ROOT / 'tools/startup/demo_catalog.py',
            *sorted((ROOT / 'src/main').rglob('*')), *sorted((ROOT / 'data').rglob('*')),
        ]
        source_hashes = {p.relative_to(ROOT).as_posix(): hashlib.sha256(p.read_bytes()).hexdigest() for p in source_files if p.is_file()}
        assert all(hashlib.sha256((temporary / name).read_bytes()).hexdigest() == digest for name, digest in source_hashes.items())
        (evidence / 'source-sha256.json').write_text(json.dumps(source_hashes, indent=2), encoding='utf8')
        with (evidence / 'first-start.log').open('w', encoding='utf8') as log, contextlib.redirect_stdout(log), contextlib.redirect_stderr(log), driver.exclusive():
            stack = driver.Main(args)
            assert not stack.containers(), 'Choose a new test namespace; never adopt an old test'
            code = stack.start()
            assert code == 0
            assert stack.sql("select environment from catalog_environment where singleton") == 'DEMO'
            assert stack.sql('select count(*) from product_variant') == '292'
            ready = stack.http(stack.url('/api/storefront/readiness'))
            assert ready['commerciallyEligibleVariants'] == 292
            for command in ('check-text-vectors', 'check-image-vectors'):
                stack.dc('run', '--rm', '--no-deps', 'app', '--techzone.catalog.command=' + command, name=command)
            assert stack.sql('select count(*) from sales_order') == '0'
            assert stack.sql('select count(*) from compatibility_rule where is_approved') == '576'
            assert stack.sql('select count(distinct primary_variant_id) from compatibility_rule where is_approved') == '150'
            assert stack.sql("select count(*) from catalog_verified_at_correction where applied_at is not null") == '1'
            # The review journal must prevent any repeat attestation or order/stock reset.
            from startup.demo_catalog import prepare_compatibility
            before_review = stack.sql('select (select count(*) from technical_spec_verification),(select count(*) from compatibility_rule),(select sum(available_qty) from inventory_balance)')
            prepare_compatibility(stack,temporary,driver.STATE,driver.save,driver.sha)
            assert stack.sql('select (select count(*) from technical_spec_verification),(select count(*) from compatibility_rule),(select sum(available_qty) from inventory_balance)') == before_review
            with (evidence / 'specifications.log').open('w', encoding='utf8') as spec_log:
                subprocess.run([
                    sys.executable, str(ROOT / 'tools/catalog_specification_check.py'),
                    '--settings', str(stack.config_path), '--evidence-dir', str(evidence / 'specifications'),
                ], cwd=ROOT, stdout=spec_log, stderr=subprocess.STDOUT, check=True, timeout=180)
            if a.full_journey:
                browser_python = ROOT / 'out/browser-test-venv' / ('Scripts/python.exe' if sys.platform == 'win32' else 'bin/python')
                with (evidence / 'browser.log').open('w', encoding='utf8') as browser_log:
                    subprocess.run([
                        str(browser_python), str(ROOT / 'tools/demo_acceptance.py'),
                        '--settings', str(stack.config_path), '--catalog-sweep', '--evidence-dir', str(evidence / 'browser'),
                        *(['--catalog-checkout'] if a.catalog_checkout else []),
                    ], cwd=ROOT, stdout=browser_log, stderr=subprocess.STDOUT, check=True, timeout=1200)
                orders = json.loads((evidence / 'browser/results.json').read_text('utf8'))['orders']
                expected_orders = 6 if a.catalog_checkout else 3
                assert len(orders) == expected_orders and len(set(orders)) == expected_orders
                ids = ','.join(str(int(n)) for n in orders)
                notification_sql = """select json_agg(x) from (select o.order_id,o.order_status,p.payment_status,
                  n.notification_status,n.delivery_key,(select count(*) from payment p2 where p2.order_id=o.order_id) attempts
                  from sales_order o join payment p using(order_id) join confirmation_notification n using(order_id)
                  where o.order_id in (""" + ids + """) order by o.order_id) x;"""
                end = time.monotonic() + 60
                while True:
                    notifications = json.loads(stack.sql(notification_sql))
                    if notifications and len(notifications) == expected_orders and all(n['notification_status'] == 'SENT' for n in notifications):
                        break
                    if time.monotonic() >= end:
                        raise AssertionError('FR12 inbox did not complete after commit')
                    time.sleep(1)

                def inbox_hashes():
                    hashes = {}
                    for n in notifications:
                        assert n['order_status'] == 'CONFIRMED' and n['attempts'] == 1
                        assert n['payment_status'] in ('CAPTURED', 'CONFIRMED')
                        assert n['delivery_key'] == 'order-confirmed:' + str(n['order_id'])
                        raw = stack.dc('exec', '-T', 'app', 'cat', '/data/notification-inbox/order-' + str(n['order_id']) + '.txt', capture=True).stdout
                        assert n['delivery_key'] in raw and 'CONFIRMED' in raw
                        hashes[str(n['order_id'])] = hashlib.sha256(raw.encode()).hexdigest()
                    return hashes
                inbox = inbox_hashes()
                counts = stack.sql('select (select count(*) from sales_order),(select count(*) from payment),(select count(*) from confirmation_notification)')
                stack.dc('restart', 'app', name='journey-restart')
                stack.wait(lambda: stack.http(stack.url('/api/storefront/readiness')).get('status') == 'READY', 'Restarted app')
                time.sleep(5)
                assert json.loads(stack.sql(notification_sql)) == notifications
                assert inbox_hashes() == inbox, 'Restart must not rewrite delivered inbox files'
                assert stack.sql('select (select count(*) from sales_order),(select count(*) from payment),(select count(*) from confirmation_notification)') == counts
                (evidence / 'notifications-restart.json').write_text(json.dumps(dict(
                    status='PASS', orders=notifications, inboxSha256=inbox, appRestart=True, noDuplicateAttemptOrNotification=True,
                ), indent=2), encoding='utf8')
            checks = dict(
                status='PASS', freshDatabase=True, freshIndex=True, sourceByteIdentical=True,
                reusedOnlyPinnedModels=True, readiness=ready, models=['E5', 'Faster-Whisper', 'SigLIP'],
                namespace=driver.PROJECT, ports=[18084, 18085], startupExit=code, fullJourney=a.full_journey,
                catalogCheckout=a.catalog_checkout,
            )
            (evidence / 'results.json').write_text(json.dumps(checks, indent=2), encoding='utf8')
        print('PASS first startup from clean source and empty independent database', flush=True)
    finally:
        if stack is not None:
            stack.check_ownership()
            stack.dc('down', name='test-stop')
            retained = ROOT / 'out/demo-reproduction-state' / a.run_id
            if retained.exists():
                raise RuntimeError('Refuse to overwrite retained test state')
            shutil.copytree(temporary / 'out/demo', retained)
        expected = (ROOT / 'out').resolve()
        if temporary.resolve().parent != expected or not temporary.name.startswith('demo-clean-'):
            raise RuntimeError('Refuse source cleanup outside intended temporary test directory')
        shutil.rmtree(temporary)


if __name__ == '__main__':
    main()
