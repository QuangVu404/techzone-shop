from contextlib import closing
from pathlib import Path
import hashlib,json,sqlite3,sys,tempfile,unittest
from unittest.mock import patch

TOOLS=Path(__file__).resolve().parents[1]
sys.path.insert(0,str(TOOLS))
import TechZone_Generate_Java as generator
from TechZone_Implementation_Model import embed,load,read_tags,UNIT_TAG
from TechZone_Configure_Instant_Generator import configure
import xml.etree.ElementTree as ET


class ImplementationModelTest(unittest.TestCase):
    def fixture(self,root):
        project=root/'model.vpp';source=root/'source';file=source/'techzone/Example.java';file.parent.mkdir(parents=True)
        text='package techzone;\npublic class Example {\n public int value(){return 7;}\n public String text(){return "Vi\u1ec7t \\\\ quote: \\"";}\n}\n'
        file.write_text(text,encoding='utf8')
        with closing(sqlite3.connect(project)) as db,db:
            db.execute('create table MODEL_ELEMENT(ID text primary key,MODEL_TYPE text,PARENT_ID text,NAME text,DEFINITION blob)')
            db.execute('create table PROJECT_FILE(PATH text primary key,CONTENT blob,STATUS text)')
            db.execute('create table PROJECT_INFO(ROOT_MODEL_ELEMENTS_DEFINITION text)')
            db.execute('insert into PROJECT_INFO values(?)',('rootModels:"":Root {\n\tChild=(\n\t\t<root>\n\t);\n}',))
            for row in [('root','Package',None,'techzone','root:"techzone":Package {\n\tChild=(\n\t\t<root:example>\n\t);\n}'),
                ('example','Class','root','Example','example:"Example":Class {\n\tChild=(\n\t\t{op:"value":Operation {\n\t\t\treturnType_string="int";\n\t\t}}\n\t);\n}')]:
                db.execute('insert into MODEL_ELEMENT values(?,?,?,?,?)',(*row[:4],row[4].encode()))
        inventory={'techzone.Example':dict(kind='CLASS',owner='',fields=[],literals=[],methods=[])}
        embed(project,source,inventory)
        return project,file,text.replace('\r\n','\n').encode('utf8')

    def test_empty_source_still_loads_exact_implementation_from_vpp(self):
        with tempfile.TemporaryDirectory() as folder:
            project,file,expected=self.fixture(Path(folder));file.unlink()
            manifest,units,templates=load(project)
            self.assertEqual(units,{Path('techzone/Example.java'):expected})
            self.assertEqual(set(templates),{'JavaClass.vm','JavaEnum.vm'})
            self.assertEqual(len(manifest['units']),1)

    def test_native_multiline_tag_preserves_unicode_and_escapes(self):
        with tempfile.TemporaryDirectory() as folder:
            project,file,expected=self.fixture(Path(folder))
            with closing(sqlite3.connect(project)) as db:
                body=db.execute("select cast(DEFINITION as text) from MODEL_ELEMENT where ID='example'").fetchone()[0]
            self.assertEqual(read_tags(body)[UNIT_TAG].encode('utf8'),expected)

    def test_gui_settings_select_exact_bundle_and_utf8_without_java(self):
        with tempfile.TemporaryDirectory() as folder:
            root=Path(folder);project,file,expected=self.fixture(root)
            file.unlink()
            manifest,units,templates=load(project)
            directory=root/'tools/codegen/java-implementation';directory.mkdir(parents=True)
            for name,body in templates.items():(directory/name).write_bytes(body)
            with closing(sqlite3.connect(project)) as db,db:
                db.execute("alter table PROJECT_INFO add column ID text default 'C'")
                db.execute("insert into PROJECT_FILE values(?,?,'n')",('InstantGeneratorPane/Generators/Java',b'template-path=old\njava-template=false\nspace=\\ \n'))
            self.assertTrue(configure(project,root)['changed'])
            self.assertFalse(configure(project,root)['changed'])
            with closing(sqlite3.connect(project)) as db:
                settings=dict(db.execute("select PATH,CONTENT from PROJECT_FILE where PATH like 'InstantGeneratorPane/%'"))
            selection=ET.fromstring(settings['InstantGeneratorPane/save.prop'])
            self.assertEqual(selection.findtext('selectedTab'),'1')
            self.assertEqual(selection.findtext('outputPath'),str((root/'src/main/java').resolve()))
            self.assertEqual([e.attrib['id'] for e in selection.findall('element')],['root','example'])
            self.assertEqual(selection.findall('diagram'),[])
            self.assertIn(b'using_default_encoding=false\nencoding=UTF-8\n',settings['InstantGeneratorPane/generalOptions'])
            self.assertIn(b'java-template=true',settings['InstantGeneratorPane/Generators/Java'])
            self.assertIn(b'implement-abstract-operations=false',settings['InstantGeneratorPane/Generators/Java'])
            self.assertIn(b'space=\\ ',settings['InstantGeneratorPane/Generators/Java'])
            self.assertEqual(load(project)[1],units)
            project.with_name('.'+project.name+'.lck').touch()
            with self.assertRaisesRegex(ValueError,'Close this project'):configure(project,root)

    def test_gui_generic_parameter_keeps_full_type_and_bundle_without_source(self):
        from TechZone_Repair_Java_Model import type_field
        with tempfile.TemporaryDirectory() as folder:
            root=Path(folder);project,file,expected=self.fixture(root)
            typ='java.util.Map<java.lang.String, java.util.List<double[]>>'
            with closing(sqlite3.connect(project)) as db,db:
                db.execute("alter table PROJECT_INFO add column ID text default 'C'")
                body=db.execute("select cast(DEFINITION as text) from MODEL_ELEMENT where ID='example'").fetchone()[0]
                parameter='{param:"values":Parameter {\n'+type_field('type_string',typ,'\t')+'}}'
                body=body.replace('returnType_string="int";','returnType_string="int";\n\t\t\tChild=('+parameter+');')
                db.execute("update MODEL_ELEMENT set DEFINITION=? where ID='example'",(body.encode(),))
            embed(project,file.parents[1],{'techzone.Example':dict(kind='CLASS',owner='',fields=[],literals=[],methods=[])})
            old_manifest,units,templates=load(project);file.unlink()
            directory=root/'tools/codegen/java-implementation';directory.mkdir(parents=True)
            for name,body in templates.items():(directory/name).write_bytes(body)
            result=configure(project,root)
            self.assertEqual(result['normalizedParameters'],[dict(classifier='Example',type=typ)])
            manifest,after,_=load(project)
            self.assertEqual(units,after)
            self.assertNotEqual(old_manifest['units'][0]['structureSha256'],manifest['units'][0]['structureSha256'])
            with closing(sqlite3.connect(project)) as db:
                body=db.execute("select cast(DEFINITION as text) from MODEL_ELEMENT where ID='example'").fetchone()[0]
            self.assertIn('type_string="'+typ+'";',body)
            self.assertNotIn('templateTypeBindInfo=',body)
            self.assertTrue((Path(result['journal']).parent/'project-before.vpp').exists())
            self.assertFalse(configure(project,root)['changed'])

    def test_stale_uml_signature_is_rejected(self):
        with tempfile.TemporaryDirectory() as folder:
            project,file,expected=self.fixture(Path(folder))
            with closing(sqlite3.connect(project)) as db,db:
                body=db.execute("select cast(DEFINITION as text) from MODEL_ELEMENT where ID='example'").fetchone()[0]
                body=body.replace('returnType_string="int";','returnType_string="boolean";')
                db.execute("update MODEL_ELEMENT set DEFINITION=? where ID='example'",(body.encode(),))
            with self.assertRaisesRegex(ValueError,'structure changed'):load(project)

    def test_payload_and_template_tampering_are_rejected(self):
        for target in ('payload','template'):
            with self.subTest(target=target),tempfile.TemporaryDirectory() as folder:
                project,file,expected=self.fixture(Path(folder))
                with closing(sqlite3.connect(project)) as db,db:
                    if target=='payload':
                        body=db.execute("select cast(DEFINITION as text) from MODEL_ELEMENT where ID='example'").fetchone()[0]
                        db.execute("update MODEL_ELEMENT set DEFINITION=? where ID='example'",(body.replace('return 7;','return 8;').encode(),))
                    else:db.execute("update PROJECT_FILE set CONTENT=? where PATH like '%JavaClass.vm'",(b'changed',))
                with self.assertRaisesRegex(ValueError,'checksum mismatch'):load(project)


class ImplementationPublicationTest(unittest.TestCase):
    def test_vp_errors_are_rejected_even_when_the_process_reports_success(self):
        generator.validate_generator_log('[Generate] Finished\nGeneration done\n')
        for error in ('Class "LocalTextVectorIndex" ignore duplicate operation "nearest"',
                      'com.vp.instantgenerator.java.warnings.JavaDuplicateOperationWarning: duplicate',
                      'java.lang.StackOverflowError', '[Error] Failed to generate class'):
            with self.subTest(error=error),self.assertRaisesRegex(SystemExit,'no Java was published'):
                generator.validate_generator_log(error+'\nGeneration done\n')

    def test_source_output_is_allowed_only_for_implementation(self):
        with tempfile.TemporaryDirectory() as folder,patch.object(generator,'ROOT',Path(folder)):
            java=Path(folder)/'src/main/java'
            self.assertEqual(generator.implementation_output(java/'techzone'),java.resolve())
            self.assertEqual(generator.implementation_output(java),java.resolve())

    def test_failed_publication_restores_all_previous_files(self):
        with tempfile.TemporaryDirectory() as folder,patch.object(generator,'ROOT',Path(folder)):
            root=Path(folder);generated=root/'generated';output=root/'output'
            expected={Path('techzone/A.java'):[],Path('techzone/B.java'):[]}
            for path in expected:
                (generated/path).parent.mkdir(parents=True,exist_ok=True);(output/path).parent.mkdir(parents=True,exist_ok=True)
                (generated/path).write_text('new '+path.name,encoding='utf8');(output/path).write_text('old '+path.name,encoding='utf8')
            original=Path.replace;calls=[]
            def fail_second(path,destination):
                calls.append(destination)
                if len(calls)==2:raise OSError('simulated second-file failure')
                return original(path,destination)
            with patch.object(Path,'replace',fail_second),self.assertRaises(OSError):
                generator.publish_implementation(generated,output,expected,True)
            for path in expected:self.assertEqual((output/path).read_text('utf8'),'old '+path.name)
            journals=list((root/'out/codegen/recovery').glob('*/publish.json'))
            self.assertEqual(len(journals),1);self.assertEqual(json.loads(journals[0].read_text('utf8'))['status'],'ROLLED_BACK')

    def test_unmanaged_java_is_preserved_and_publication_refused(self):
        with tempfile.TemporaryDirectory() as folder:
            root=Path(folder);output=root/'output';output.mkdir();(output/'Foreign.java').write_text('foreign',encoding='utf8')
            with self.assertRaises(SystemExit):generator.publish_implementation(root/'generated',output,{},True)
            self.assertEqual((output/'Foreign.java').read_text('utf8'),'foreign')


class ImplementationDependencyTest(unittest.TestCase):
    def test_dependencies_resolve_with_no_java_and_cache_requires_hashes(self):
        with tempfile.TemporaryDirectory() as folder,patch.object(generator,'ROOT',Path(folder)):
            root=Path(folder);(root/'pom.xml').write_bytes(b'<project/>')
            def maven(command,**kwargs):
                mount=next(a for a in command if a.startswith('type=bind,src=') and a.endswith(',dst=/deps'))
                output=Path(mount[len('type=bind,src='):-len(',dst=/deps')]);(output/'runtime.jar').write_bytes(b'library')
                kwargs['stdout'].write('BUILD SUCCESS')
                self.assertIn('-DincludeScope=runtime',command)
                self.assertTrue(any(a.endswith(',dst=/work/pom.xml,readonly') for a in command))
            with patch.object(generator.shutil,'which',return_value='docker'),patch.object(generator.subprocess,'run',side_effect=maven) as run:
                classpath=generator.prepare_dependencies();self.assertEqual(run.call_count,1)
                self.assertFalse((root/'src').exists())
                self.assertEqual(generator.prepare_dependencies(),classpath);self.assertEqual(run.call_count,1)
                cache=Path(classpath).parent;(cache/'runtime.jar').write_bytes(b'changed')
                with self.assertRaises(SystemExit):generator.prepare_dependencies()

    def test_incomplete_dependency_directory_is_never_adopted(self):
        with tempfile.TemporaryDirectory() as folder,patch.object(generator,'ROOT',Path(folder)):
            root=Path(folder);pom=b'<project/>';(root/'pom.xml').write_bytes(pom)
            cache=root/'out/codegen/dependencies'/hashlib.sha256(pom).hexdigest();cache.mkdir(parents=True)
            with self.assertRaisesRegex(SystemExit,'Incomplete dependency cache'):generator.prepare_dependencies()
