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
            self.assertEqual(sum('--techzone.catalog.command=import' in call.args for call in main.dc.call_args_list),4)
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

if __name__=='__main__':unittest.main()
