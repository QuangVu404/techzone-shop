from pathlib import Path
import sqlite3,sys,tempfile,unittest
from contextlib import closing

TOOLS=Path(__file__).resolve().parents[1]
sys.path.insert(0,str(TOOLS))
from TechZone_Generate_Java import require_review_output
from TechZone_Repair_Java_Model import binding,repair,type_field


class JavaGeneratorTest(unittest.TestCase):
    def test_production_source_and_ancestors_are_always_protected(self):
        with tempfile.TemporaryDirectory() as folder:
            root=Path(folder);source=root/'src'
            for output in (root,source,source/'main/java',source/'main/java/techzone'):
                with self.assertRaises(SystemExit):require_review_output(output,source)
            require_review_output(root/'out/reports/export',source)

    def test_generic_map_uses_native_two_argument_binding(self):
        text=type_field('returnType_string','java.util.Map<java.lang.Long,java.util.Map<java.lang.Long,java.lang.Double>>','\t\t')
        self.assertIn('returnType_string="java.util.Map";',text)
        self.assertEqual(text.count(':TemplateTypeBindDetails {'),4)
        self.assertEqual(text.count('bindedType_string="java.lang.Long";'),2)
        self.assertNotIn('Long_java',text)

    def test_array_modifier_is_separate_inside_and_outside_generics(self):
        text=binding('java.util.List<double[]>','\t')
        self.assertIn('bindedType_string="double";',text)
        self.assertIn('typeModifier="[]";',text)
        self.assertNotIn('bindedType_string="double[]"',text)
        self.assertEqual(type_field('type_string','double[]','\t'),'\ttype_string="double";\n\ttypeModifier="[]";\n')

    def test_repair_adds_real_nested_dependency_and_keeps_sql_model(self):
        with tempfile.TemporaryDirectory() as folder:
            project=Path(folder)/'model.vpp'
            with closing(sqlite3.connect(project)) as db, db:
                db.execute('create table MODEL_ELEMENT(ID text primary key,MODEL_TYPE text,PARENT_ID text,NAME text,DEFINITION blob)')
                for row in [('root','Package',None,'techzone','root:"techzone":Package {\n\tChild=(\n\t\t<example>\n\t);\n}'),
                    ('example','Class','root','Example','example:"Example":Class {\n\treturnType_string="techzone.Example.Detail";\n}'),
                    ('sql','DBTable',None,'customer','preserve ORM table and FK unchanged')]:
                    db.execute('insert into MODEL_ELEMENT values(?,?,?,?,?)',(*row[:4],row[4].encode()))
            inventory={'techzone.Example':dict(methods=[]),'techzone.Example.Detail':dict(kind='RECORD',owner='techzone.Example',fields=[dict(name='scores',type='java.util.Map<java.lang.Long,java.lang.Double>')],literals=[],methods=[])}
            result=repair(project,inventory)
            self.assertEqual(result['addedTypes'],['techzone.Example.Detail'])
            with closing(sqlite3.connect(project)) as db, db:
                self.assertEqual(db.execute("select cast(DEFINITION as text) from MODEL_ELEMENT where ID='sql'").fetchone()[0],'preserve ORM table and FK unchanged')
                nested=db.execute("select ID,PARENT_ID,cast(DEFINITION as text) from MODEL_ELEMENT where NAME='Detail'").fetchone()
                self.assertEqual(nested[1],'example');self.assertIn('javaStatic=T;',nested[2])
                parent=db.execute("select cast(DEFINITION as text) from MODEL_ELEMENT where ID='example'").fetchone()[0]
                self.assertIn('<root:example:'+nested[0]+'>',parent)
            self.assertEqual(repair(project,inventory)['addedTypes'],[])
