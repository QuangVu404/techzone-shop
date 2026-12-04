"""CLI/state/ownership and startup checks without Docker or any real database."""
from pathlib import Path
import argparse,importlib.util,json,subprocess,sys,tempfile,unittest
from unittest.mock import patch,Mock

SOURCE=Path(__file__).resolve().parents[1]/'main_regression.py'
spec=importlib.util.spec_from_file_location('regression',SOURCE);regression=importlib.util.module_from_spec(spec);spec.loader.exec_module(regression)

class HarnessTest(unittest.TestCase):
    def test_source_copy_excludes_vp_session_files_but_keeps_model_and_java(self):
        source=SOURCE.parent/'demo_reproduction_test.py'
        spec=importlib.util.spec_from_file_location('reproduction_ignore_test',source)
        module=importlib.util.module_from_spec(spec);spec.loader.exec_module(module)
        names=['.TechZone_Design_ORM.vpp.lck','TechZone_Design_ORM.vpp.bak_000f',
               'TechZone_Design_ORM.vpp','SearchUseCase.java','__pycache__','temporary.pyc']
        self.assertEqual(module.source_copy_ignores('docs/reference/vpp',names),
                         {names[0],names[1],names[4],names[5]})

    def test_large_catalog_checkout_requires_the_isolated_full_journey(self):
        script=SOURCE.parent/'demo_reproduction_test.py'
        result=subprocess.run([sys.executable,script,'--run-id','unit-catalog-guard','--catalog-checkout',
                               '--evidence-dir','out/reports/unit-should-not-exist'],capture_output=True,text=True)
        self.assertEqual(result.returncode,2)
        self.assertIn('--catalog-checkout requires --full-journey',result.stderr)
        self.assertFalse((SOURCE.parents[1]/'out/reports/unit-should-not-exist').exists())

    def arguments(self,action='verify',run_id='unit-case',port=0):return argparse.Namespace(action=action,run_id=run_id,db_port=port)
    def test_help_without_private_state_or_docker(self):
        result=subprocess.run([sys.executable,SOURCE,'--help'],capture_output=True,text=True)
        self.assertEqual(result.returncode,0);self.assertIn('--run-id',result.stdout)
    def test_rejects_path_escape_ids(self):
        for identifier in ('../main','A-CASE','case/one','x'*41):
            with self.assertRaises(argparse.ArgumentTypeError):regression.run_id(identifier)
    def test_saved_state_cannot_be_adopted_by_another_workspace_or_port(self):
        with tempfile.TemporaryDirectory() as directory,patch.object(regression,'ROOT',Path(directory)):
            run=regression.Regression(self.arguments());run.save()
            with self.assertRaisesRegex(RuntimeError,'port differs'):regression.Regression(self.arguments(port=55465))
            config=json.loads(run.private.read_text('utf8'));config['root']='foreign';run.private.write_text(json.dumps(config))
            with self.assertRaisesRegex(RuntimeError,'another workspace'):regression.Regression(self.arguments())
    def test_default_evidence_is_scoped_and_foreign_containers_are_refused(self):
        with tempfile.TemporaryDirectory() as directory,patch.object(regression,'ROOT',Path(directory)):
            run=regression.Regression(self.arguments());self.assertTrue(run.evidence.is_relative_to(Path(directory)/'out/reports/regression'))
            reply=Mock(returncode=0,stdout=json.dumps([{'Config':{'Labels':{'techzone.test.owner':'another-project'}}}]))
            with patch.object(run,'call',return_value=reply),self.assertRaisesRegex(RuntimeError,'foreign container'):run.owned('foreign')
    def test_dead_java_never_accepts_an_old_http_listener_as_ready(self):
        with tempfile.TemporaryDirectory() as directory,patch.object(regression,'ROOT',Path(directory)):
            run=regression.Regression(self.arguments());run.processes={'http':Mock(poll=Mock(return_value=1))}
            with patch.object(regression.urllib.request,'urlopen') as http,self.assertRaisesRegex(RuntimeError,'exited during startup'):run.wait('http://127.0.0.1:18080/api/storefront/config')
            http.assert_not_called()
    def test_worker_labels_override_compose_metadata_inherited_from_main_images(self):
        with tempfile.TemporaryDirectory() as directory,patch.object(regression,'ROOT',Path(directory)):
            run=regression.Regression(self.arguments());args=run.worker_labels('text')
            labels=dict(value.split('=',1) for value in args[1::2])
            self.assertNotEqual(labels['com.docker.compose.project'],'techzone-main')
            self.assertEqual(labels['com.docker.compose.project'],'techzone-regression-unit-case')
            self.assertEqual(labels['techzone.test.owner'],run.owner)
    def test_unknown_state_does_not_create_a_database_or_directories(self):
        with tempfile.TemporaryDirectory() as directory,patch.object(regression,'ROOT',Path(directory)):
            with self.assertRaisesRegex(RuntimeError,'Unknown run'):regression.Regression(self.arguments(action='stop'))
            self.assertEqual(list(Path(directory).iterdir()),[])

if __name__=='__main__':unittest.main()
