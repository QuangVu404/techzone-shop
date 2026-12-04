"""Export native VPP figures and synchronize the exact PNG bytes embedded in Word.

Works on a model copy first. Publication retains a private recovery journal and
rolls back its own writes on error. Does not generate or modify Java or SQL.
"""
from contextlib import closing
from pathlib import Path
import argparse, datetime, hashlib, io, json, os, re, shutil, sqlite3, subprocess, tempfile, uuid

from TechZone_Implementation_Model import load, native_quote, canonical_java
from TechZone_Rebuild_ERD import assign

ROOT = Path(__file__).resolve().parents[1]
FIGURES = {
    'Fig-04-Use-Cases.png': 'Use Case Diagram',
    'Fig-05-UC04-Checkout-Activity.png': 'Activity Diagram UC04: Place Order / Checkout',
    'Fig-06-UC01-Catalogue-Activity.png': 'Activity Diagram UC01: Browse & Filter by Technical Specs',
    'Fig-06A-UC01-Voice-Activity.png': 'Activity Diagram UC01 Voice Search',
    'Fig-06B-UC01-Image-Activity.png': 'Activity Diagram UC01 Image Search',
    'Fig-07-UC03-Cart-Activity.png': 'Activity Diagram UC03: Manage Shopping Cart',
    'Fig-07A-UC02-Compare.png': 'Activity Diagram UC02 Compare product variants',
    'Fig-07B-UC08-Cart-Validation.png': 'Activity Diagram UC08 Validate cart and inventory',
    'Fig-07C-UC09-Payment.png': 'Activity Diagram UC09 Process digital payment',
    'Fig-07D-UC12-Recommendation.png': 'Activity Diagram UC12 Recommend compatible accessories',
    'Fig-07E-SD09-Reconciliation.png': 'Activity Diagram SD09 Reconcile pending checkout',
    'Fig-10-Class-Analysis.png': 'TechZone - Class Diagram - Analysis',
    'Fig-11-Class-Design.png': 'TechZone - ORM Persistence Design',
    'Fig-11A-Identity-and-Shipping.png': 'TechZone - User, Accounts and Shipping Contact',
    'Fig-11B-Payment-Methods.png': 'TechZone - Checkout and Payment Methods',
    'Fig-12-PostgreSQL-ERD.png': 'TechZone - Complete Domain ERD',
    'Fig-12B-Catalog-Governance-ERD.png': 'TechZone - Catalog Intake and Governance ERD',
    'Fig-12C-Confirmation-Notification-ERD.png': 'TechZone - Confirmation Notification ERD',
    'Fig-12D-UC12-Consent-Interaction-ERD.png': 'TechZone - UC12 Consent and Interaction ERD',
    'Fig-13-Layered-Architecture.png': 'TechZone - Layered Architecture',
    'Fig-14-SD01-Search.png': 'TechZone SD01 Search and Filter UC01',
    'Fig-15-SD02-Recommendations.png': 'TechZone SD02 Compatible Recommendations UC12',
    'Fig-16-SD03-Checkout-Reservation.png': 'TechZone SD03 Checkout and Reservation UC04',
    'Fig-17-SD04-Payment-Outcomes.png': 'TechZone SD04 Payment Outcomes UC04',
    'Fig-21-SD08-Persistent-Cart.png': 'TechZone SD08 Manage Shopping Cart UC03',
    'Fig-22-SD09-Checkout-Reconciliation.png': 'TechZone SD09 Reconcile Checkout UC04',
    'Fig-22A-SD14-Comparison.png': 'TechZone SD14 Compare Product Variants UC02',
    'Fig-22B-SD10-Voice-Search.png': 'TechZone SD10 Voice Search UC01',
    'Fig-22C-SD11-Image-Search.png': 'TechZone SD11 Image Search UC01',
    'Fig-23-Implementation-Contracts.png': 'TechZone - MVP Implementation Contracts',
    'Fig-24-Backend-Recovery-Contracts.png': 'TechZone - Backend Recovery Contracts 8B3',
    'Fig-25-UC01-Hybrid-Text-Search.png': 'TechZone - UC01 Hybrid Text Search',
    'Fig-26-SD10-Local-Vietnamese-ASR.png': 'TechZone - SD10 Local Vietnamese ASR',
    'Fig-27-SD11-Local-Image-Search.png': 'TechZone - SD11 Local Image Search',
    'Fig-28-Prompt12-Storefront-Contracts.png': 'TechZone - Prompt12 Storefront Contracts',
    'Fig-29-Final-Remediation-Contracts.png': 'TechZone - Final Remediation Contracts',
    'Fig-30-Main-Local-Provider-Contracts.png': 'TechZone - Main Local Provider Contracts',
    'Fig-31-UC12-Collaborative-Contracts.png': 'TechZone - UC12 Collaborative Personalization Contracts',
}


def sha(body): return hashlib.sha256(body).hexdigest()


def refresh_uc12(project):
    """Update overview labels only; preserve all classifier/SQL/Java contracts."""
    names = {
        '.QHQ_4WFYGhu6QnT': 'Resolve SKU, principal and context',
        'xQHQ_4WFYGhu6QnZ': 'Check verified rules, deny and stock',
        'jQHQ_4WFYGhu6Qnx': 'Rank eligible set: E5 + consented CF',
        'kwHQ_4WFYGhu6QoN': 'Recheck consent, rules, stock/cart',
        'aVIId4WFYGhu6Arw': 'rank(eligibleCandidates, query, limit)',
        'GVIId4WFYGhu6Ar1': 'E5 ranking or rule baseline',
        'WVIId4WFYGhu6Ar7': 'Apply consented CF / RRF60; otherwise retain baseline',
        'BVIId4WFYGhu6AsL': 'eligible top-K, strategy and modelVersion',
    }
    with closing(sqlite3.connect(project)) as db, db:
        for mid, name in names.items():
            kind, body = db.execute('select MODEL_TYPE,cast(DEFINITION as text) from MODEL_ELEMENT where ID=?', (mid,)).fetchone()
            assert kind in ('ActivityAction', 'Message')
            body = re.sub(r'^[^\n]+', mid+':'+native_quote(name)+':'+kind+' {', body, count=1)
            db.execute('update MODEL_ELEMENT set NAME=?,DEFINITION=? where ID=?', (name,body.encode(),mid))
            for sid, kind, shape in db.execute('select ID,SHAPE_TYPE,cast(DEFINITION as text) from DIAGRAM_ELEMENT where MODEL_ELEMENT_ID=?', (mid,)).fetchall():
                shape = re.sub(r'^[^\n]+', sid+':'+native_quote(name)+':'+kind+' {',shape,count=1)
                db.execute('update DIAGRAM_ELEMENT set DEFINITION=? where ID=?',(shape.encode(),sid))
        mid = '3QHQ_4WFYGhu6QoA'
        body = db.execute('select cast(DEFINITION as text) from MODEL_ELEMENT where ID=?',(mid,)).fetchone()[0]
        assert 'Cold start or failure' in body or 'No E5/CF score' in body
        body = body.replace('Cold start or failure','No E5/CF score')
        db.execute('update MODEL_ELEMENT set DEFINITION=? where ID=?',(body.encode(),mid))
        # Readable selected method names; full signatures remain in the model.
        contract_order={'InteractionController':0,'InteractionUseCase':1,'CollaborativeRecommender':2}
        for sid,name,body in db.execute("select s.ID,m.NAME,cast(s.DEFINITION as text) from DIAGRAM_ELEMENT s join MODEL_ELEMENT m on m.ID=s.MODEL_ELEMENT_ID where s.DIAGRAM_ID='accf3cfa6899415a'").fetchall():
            index=contract_order[name]
            for key,value in [('x','40'),('y',str(40+190*index)),('width','700'),('height','160'),('showOperationSignature','F')]:
                body=assign(body,key,value)
            body=re.sub(r'(@width=)\d+;',r'\g<1>700;',body,count=1)
            db.execute('update DIAGRAM_ELEMENT set DEFINITION=? where ID=?',(body.encode(),sid))
        assert db.execute('pragma integrity_check').fetchone()==('ok',)


def export_native(vp,project,evidence):
    names=evidence/'diagram-list.txt'; names.write_text('\n'.join(FIGURES.values())+'\n',encoding='utf8')
    output=evidence/'native'; output.mkdir()
    launcher=vp/'scripts/ExportDiagramImage.bat'
    if not launcher.is_file(): launcher=vp/'Application/scripts/ExportDiagramImage.bat'
    with (evidence/'export-native.log').open('w',encoding='utf8') as log:
        run=subprocess.run([str(launcher),'-project',str(project),'-out',str(output),'-diagram','@'+str(names),'-type','png_with_background'],
            cwd=launcher.parent,env={**os.environ,'HEADLESS':'true','JAVA_TOOL_OPTIONS':'-Dfile.encoding=UTF-8'},
            stdout=log,stderr=subprocess.STDOUT,timeout=600)
    run.check_returncode()
    # VP sanitizes filename characters. The exported PNG names retain diagram
    # names; compare the portable alphanumeric form rather than directory order.
    def portable(name): return re.sub(r'[^a-z0-9]','',name.lower())
    actual={portable(p.stem):p for p in output.glob('*.png')}
    from PIL import Image
    figures={}
    for filename,name in FIGURES.items():
        key=portable(name)
        if key not in actual: raise RuntimeError('Missing native export: '+name)
        body=actual[key].read_bytes()
        with Image.open(io.BytesIO(body)) as picture:
            assert picture.width>50 and picture.height>50
        figures[filename]=body
    return figures


def update_word(original,figures,target):
    from docx import Document
    from docx.shared import Inches
    from docx.oxml import OxmlElement
    from docx.oxml.ns import qn
    from PIL import Image
    document=Document(original)
    old={sha(p.read_bytes()):p.name for p in (ROOT/'docs/diagrams').glob('*.png')}
    parts={str(part.partname):old[sha(part.blob)] for part in document.part.related_parts.values()
           if hasattr(part,'blob') and sha(part.blob) in old}
    replaced=set()
    for paragraph in document.paragraphs:
        for rel in paragraph._p.xpath('.//a:blip/@r:embed'):
            part=document.part.related_parts[rel];filename=parts.get(str(part.partname))
            if filename not in figures:continue
            part._blob=figures[filename];replaced.add(filename)
            with Image.open(io.BytesIO(part.blob)) as picture: ratio=picture.height/picture.width
            for extent in paragraph._p.xpath('.//wp:extent'):
                width=int(extent.get('cx'));height=int(width*ratio)
                if height>Inches(8.5): width=int(Inches(8.5)/ratio);height=int(Inches(8.5))
                extent.set('cx',str(width));extent.set('cy',str(height))
            for extent in paragraph._p.xpath('.//pic:spPr/a:xfrm/a:ext'):
                extent.set('cx',str(width));extent.set('cy',str(height))
    captions={
        'Figure 7D.':'Figure 7D. UC12: rank only eligible accessories using E5 and consented collaborative scores; recheck consent and stock/cart.',
        'Figure 15.':'Figure 15. SD02: eligible E5 baseline, consented collaborative/RRF60 orchestration and current eligible top-K.',
    }
    for paragraph in document.paragraphs:
        for prefix,caption in captions.items():
            if paragraph.text.startswith(prefix):paragraph.text=caption
    missing=set(figures)-replaced
    supplemental={
        'Fig-12C-Confirmation-Notification-ERD.png': 'Figure 12C. Confirmation outbox and durable order notification, sent after commit.',
        'Fig-12D-UC12-Consent-Interaction-ERD.png': 'Figure 12D. UC12 consent profile and interaction event relationships. Canonical PostgreSQL defines exact UUID/time/index semantics.',
        'Fig-30-Main-Local-Provider-Contracts.png': 'Figure 30. Local academic DEMO provider contracts; production adapters remain outside DEMO acceptance.',
        'Fig-31-UC12-Collaborative-Contracts.png': 'Figure 31. UC12 interaction and collaborative contracts. Method names are shown for readability; full signatures remain in VPP/source.',
    }
    if missing-set(supplemental):raise RuntimeError('Unmapped report figure: '+str(missing-set(supplemental)))
    if missing:
        document.add_heading('Current native diagram supplements',level=2)
        document.add_paragraph('These figures complete the operational views for FR12 and UC12/FR06. Class Analysis and the core ORM ERD retain their original scope; the complete physical schema has 47 tables, 339 columns and 59 foreign keys. The collaborative sequence is also editable in docs/diagrams/UC12-Collaborative-Sequence.mmd.')
        for filename,caption in supplemental.items():
            if filename not in missing:continue
            with Image.open(io.BytesIO(figures[filename])) as picture:ratio=picture.height/picture.width
            width=min(Inches(6.4),Inches(8.5)/ratio)
            document.add_picture(io.BytesIO(figures[filename]),width=int(width))
            document.add_paragraph(caption,style='Caption')
    setting=document.settings.element.find(qn('w:updateFields'))
    if setting is None:setting=OxmlElement('w:updateFields');document.settings.element.append(setting)
    setting.set(qn('w:val'),'true')
    document.save(target)
    reopened=Document(target)
    embedded={sha(p.blob) for p in reopened.part.related_parts.values() if hasattr(p,'blob')}
    assert all(sha(body) in embedded for body in figures.values())
    assert len(reopened.tables)==len(document.tables)==38
    return dict(replaced=len(replaced),added=len(missing),inlineShapes=len(reopened.inline_shapes),tables=len(reopened.tables))


def publish(project,report,candidate,word,figures,evidence):
    if project.with_name('.'+project.name+'.lck').exists():raise RuntimeError('Close the VPP before publication')
    changes=[(ROOT/'docs/diagrams'/name,body) for name,body in figures.items()]
    changes.extend([(report,word.read_bytes()),(project,candidate.read_bytes())])
    stamp=datetime.datetime.now(datetime.timezone.utc).strftime('%Y%m%dT%H%M%S')+'-'+uuid.uuid4().hex[:8]
    recovery=ROOT/'out/codegen/recovery'/('diagrams-'+stamp);recovery.mkdir(parents=True)
    entries=[]
    for path,body in changes:
        assert path.resolve().is_relative_to(ROOT/'docs')
        before=path.read_bytes() if path.exists() else None
        backup=recovery/path.relative_to(ROOT)
        if before is not None:backup.parent.mkdir(parents=True,exist_ok=True);backup.write_bytes(before)
        entries.append((path,before,body,backup))
    receipt=dict(status='PREPARED',files=[dict(path=p.relative_to(ROOT).as_posix(),before=None if b is None else sha(b),after=sha(a)) for p,b,a,save in entries])
    journal=recovery/'publish.json';journal.write_text(json.dumps(receipt,indent=2),encoding='utf8')
    written=[]
    try:
        for path,before,body,backup in entries:
            if (path.read_bytes() if path.exists() else None)!=before:raise RuntimeError('File changed during export: '+str(path))
            with tempfile.NamedTemporaryFile(dir=path.parent,delete=False) as f:temp=Path(f.name);f.write(body)
            try:temp.replace(path)
            finally:temp.unlink(missing_ok=True)
            written.append((path,before,body,backup))
        receipt['status']='PUBLISHED'
    except BaseException:
        conflicts=[]
        for path,before,body,backup in reversed(written):
            if not path.exists() or path.read_bytes()!=body:conflicts.append(str(path));continue
            if before is None:path.unlink()
            else:path.write_bytes(before)
        receipt.update(status='ROLLBACK_CONFLICT' if conflicts else 'ROLLED_BACK',conflicts=conflicts)
        raise
    finally:journal.write_text(json.dumps(receipt,indent=2),encoding='utf8')
    return str(journal)


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--vp',type=Path,required=True)
    parser.add_argument('--evidence-dir',type=Path,required=True)
    args=parser.parse_args();evidence=args.evidence_dir.resolve()
    if not evidence.is_relative_to(ROOT/'out/reports'):raise ValueError('Use out/reports for export evidence')
    evidence.mkdir(parents=True,exist_ok=True)
    if (evidence/'native').exists() or (evidence/'results.json').exists():raise ValueError('Use a fresh export directory')
    project=ROOT/'docs/reference/vpp/TechZone_Design_ORM.vpp';report=ROOT/'docs/reference/TechZone_Report.docx'
    if project.with_name('.'+project.name+'.lck').exists():raise ValueError('Close the project in VP first')
    manifest,units,templates=load(project)
    assert all(canonical_java((ROOT/'src/main/java'/p).read_bytes())==body for p,body in units.items())
    inputs=[project,report,*[ROOT/'docs/diagrams'/name for name in FIGURES]]
    initial={path:sha(path.read_bytes()) if path.exists() else None for path in inputs}
    candidate=evidence/'updated.vpp'
    with closing(sqlite3.connect(project)) as source,closing(sqlite3.connect(candidate)) as target:source.backup(target)
    refresh_uc12(candidate)
    assert load(candidate)[1]==units,'Diagram update changed implementation payloads'
    figures=export_native(args.vp.resolve(),candidate,evidence)
    assert load(candidate)[1]==units,'Native export changed implementation payloads'
    word=evidence/'updated.docx';word_result=update_word(report,figures,word)
    for path,digest in initial.items():
        if (sha(path.read_bytes()) if path.exists() else None)!=digest:
            raise RuntimeError('Input changed while preparing diagram export: '+str(path))
    journal=publish(project,report,candidate,word,figures,evidence)
    result=dict(status='PASS',nativeFigures=len(figures),word=word_result,javaPayloadsUnchanged=len(units),
        recoveryJournal=journal,sourceProjectSha256=sha(project.read_bytes()),reportSha256=sha(report.read_bytes()),
        figures={name:dict(diagram=FIGURES[name],sha256=sha(body)) for name,body in figures.items()})
    (evidence/'results.json').write_text(json.dumps(result,indent=2),encoding='utf8')
    print(json.dumps({k:v for k,v in result.items() if k!='figures'},indent=2))


if __name__=='__main__':main()
