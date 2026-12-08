from pathlib import Path
import importlib.util,json,tempfile,unittest
from unittest.mock import Mock

ROOT=Path(__file__).resolve().parents[2]
spec=importlib.util.spec_from_file_location('demo_catalog',ROOT/'tools/startup/demo_catalog.py')
demo=importlib.util.module_from_spec(spec);spec.loader.exec_module(demo)

class DemoCatalogTest(unittest.TestCase):
    def test_repeated_start_never_resets_stock_or_carts(self):
        with tempfile.TemporaryDirectory() as directory:
            state=Path(directory);main=Mock()
            def save(path,value):path.write_text(json.dumps(value),encoding='utf8')
            demo.prepare(main,ROOT,state,save,lambda p:p.name)
            self.assertEqual(main.sql.call_count,2)
            self.assertEqual(sum('--techzone.catalog.command=import' in call.args for call in main.dc.call_args_list),2)
            main.reset_mock()
            demo.prepare(main,ROOT,state,save,lambda p:p.name)
            main.sql.assert_not_called();main.dc.assert_not_called()
    def test_changed_seed_refuses_implicit_reset(self):
        with tempfile.TemporaryDirectory() as directory:
            state=Path(directory);(state/'demo-catalog.json').write_text('{}')
            main=Mock()
            with self.assertRaisesRegex(RuntimeError,'explicit migration'):
                demo.prepare(main,ROOT,state,Mock(),lambda p:p.name)
            main.sql.assert_not_called();main.dc.assert_not_called()

    def test_compatibility_review_is_independent_idempotent_and_preserves_rejections(self):
        with tempfile.TemporaryDirectory() as directory:
            state=Path(directory);main=Mock()
            def save(path,value):path.write_text(json.dumps(value),encoding='utf8')
            demo.prepare_compatibility(main,ROOT,state,save,lambda p:'abc123')
            self.assertEqual(main.sql.call_count,2)
            sql=main.sql.call_args.args[0]
            self.assertIn("environment='DEMO'",sql)
            self.assertIn("r.role_code='TECHNICIAN'",sql)
            self.assertIn('IS DISTINCT FROM',sql)
            self.assertIn('AND is_approved AND rule_type=',sql)
            main.reset_mock()
            demo.prepare_compatibility(main,ROOT,state,save,lambda p:'abc123')
            main.sql.assert_not_called()
            with self.assertRaisesRegex(RuntimeError,'explicit reviewed migration'):
                demo.prepare_compatibility(main,ROOT,state,save,lambda p:'changed')

    def test_reviewed_source_facts_match_the_pinned_snapshot(self):
        review=json.loads((ROOT/'data/demo/compatibility-review-v1.json').read_text('utf8'))
        items={i['sku']:i for i in json.loads((ROOT/'data/catalog/techzone-crawled-v1-snapshot.json').read_text('utf8'))['items']}
        self.assertEqual(len(review['rules']),6)
        for fact in review['facts']:
            self.assertTrue(fact['evidence'].startswith('https://'))
            if not fact['create']:
                source=next(s for s in items[fact['sku']]['specifications'] if s['key']==fact['key'])
                self.assertEqual((source['value'],source['unit']),(fact['value'],fact['unit']))

    def test_coverage_review_is_explicit_and_complete_for_every_primary_sku(self):
        review=json.loads((ROOT/'data/demo/compatibility-review-v2.json').read_text('utf8'))
        demo._validate_coverage_review(review,ROOT)
        old=json.loads((ROOT/'data/demo/compatibility-review-v1.json').read_text('utf8'))
        from collections import Counter
        counts=Counter(r['primarySku'] for r in old['rules']+review['rules'])
        self.assertEqual(len(counts),150)
        self.assertGreaterEqual(min(counts.values()),2)
        self.assertLessEqual(max(counts.values()),6)
        self.assertEqual(len(review['rules'])+len(old['rules']),563)
        review['rules']=[r for r in review['rules'] if r['primarySku']!='TZ-CMP-BFBD28FA19']
        with self.assertRaisesRegex(ValueError,'every computer and smartphone'):
            demo._validate_coverage_review(review,ROOT)

    def test_coverage_review_rejects_missing_or_unrelated_evidence(self):
        review=json.loads((ROOT/'data/demo/compatibility-review-v2.json').read_text('utf8'))
        review['sources'][0]['sourceUrl']='https://example.test/unrelated-model'
        with self.assertRaisesRegex(ValueError,'catalog identity'):
            demo._validate_coverage_review(review,ROOT)

if __name__=='__main__':unittest.main()
