import hashlib
import json
from pathlib import Path
import sys
import tempfile
from unittest import TestCase, mock

ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/'tools'))
from startup import collaborative_demo as demo


class CollaborativeDemoTest(TestCase):
    def test_replay_preserves_revoked_consent_and_does_not_write_database(self):
        with tempfile.TemporaryDirectory(dir=ROOT/'out') as folder:
            state=Path(folder);manifest=ROOT/'data/demo/collaborative-demo-v1.json'
            digest=lambda p:hashlib.sha256(p.read_bytes()).hexdigest()
            (state/'collaborative-demo-v1.json').write_text(json.dumps(dict(sha256=digest(manifest),subject='subject-cf',version=1)),encoding='utf8')
            main=mock.Mock()
            with mock.patch.object(demo,'ensure_user',return_value='subject-cf'):
                demo.prepare(main,ROOT,state,mock.Mock(),digest)
            main.sql.assert_not_called()

    def test_manifest_or_identity_change_cannot_silently_reseed(self):
        with tempfile.TemporaryDirectory(dir=ROOT/'out') as folder:
            state=Path(folder);(state/'collaborative-demo-v1.json').write_text('{}',encoding='utf8')
            main=mock.Mock()
            with mock.patch.object(demo,'ensure_user',return_value='new-subject'):
                with self.assertRaisesRegex(RuntimeError,'new version'):
                    demo.prepare(main,ROOT,state,mock.Mock(),lambda p:'a'*64)
            main.sql.assert_not_called()

    def test_new_seed_uses_versioned_fixture_and_never_mutates_orders_or_stock(self):
        with tempfile.TemporaryDirectory(dir=ROOT/'out') as folder:
            main=mock.Mock();save=mock.Mock()
            with mock.patch.object(demo,'ensure_user',return_value='subject-cf'):
                demo.prepare(main,ROOT,Path(folder),save,lambda p:'a'*64)
            sql=main.sql.call_args.args[0]
            self.assertIn("item->>'eventType'",sql)
            self.assertIn("environment='DEMO'",sql)
            self.assertIn('DEMO_FIXTURE',sql)
            for name in ('sales_order','payment','inventory_balance','shopping_cart'):
                self.assertNotIn('INSERT INTO '+name,sql)
                self.assertNotIn('UPDATE '+name,sql)
            save.assert_called_once()
