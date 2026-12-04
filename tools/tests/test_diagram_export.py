"""A locked Word file must not leave partially updated diagrams or a changed VPP."""
from pathlib import Path
import json, sys, tempfile, unittest
from unittest.mock import patch

sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
import TechZone_Export_Diagrams as exporter


class DiagramPublicationTest(unittest.TestCase):
    def test_locked_report_rolls_back_png_and_preserves_model(self):
        with tempfile.TemporaryDirectory() as folder:
            root=Path(folder);docs=root/'docs';images=docs/'diagrams';images.mkdir(parents=True)
            original_png=images/'Fig-test.png';original_png.write_bytes(b'previous-png')
            project=docs/'model.vpp';project.write_bytes(b'previous-model')
            report=docs/'report.docx';report.write_bytes(b'previous-word')
            candidate=root/'candidate.vpp';candidate.write_bytes(b'new-model')
            word=root/'candidate.docx';word.write_bytes(b'new-word')
            replace=Path.replace
            def fail_on_report(source,destination):
                if destination==report:raise PermissionError('Word holds report open')
                return replace(source,destination)
            with patch.object(exporter,'ROOT',root),patch.object(Path,'replace',fail_on_report):
                with self.assertRaises(PermissionError):
                    exporter.publish(project,report,candidate,word,{'Fig-test.png':b'new-png'},root)
            self.assertEqual(original_png.read_bytes(),b'previous-png')
            self.assertEqual(project.read_bytes(),b'previous-model')
            self.assertEqual(report.read_bytes(),b'previous-word')
            journal=next((root/'out/codegen/recovery').glob('*/publish.json'))
            self.assertEqual(json.loads(journal.read_text('utf8'))['status'],'ROLLED_BACK')


if __name__=='__main__':unittest.main()
