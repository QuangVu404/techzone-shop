"""Synchronize the additive UC12 collaborative contracts in the editable native VPP.
Does not export Java. SQL and Java remain authoritative for implementation.
"""
from pathlib import Path
import json,re,sqlite3
from TechZone_Rebuild_ERD import fresh_id,assign,reshape_table,reshape_link,route_foreign_keys,short_address,value
from TechZone_Repair_Java_Model import type_field

ROOT=Path(__file__).resolve().parents[1]
NOTE="UC12/FR06 opt-in collaborative: item cosine VIEW=1, ADD_TO_CART=3, confirmed order=5; max per item; 90 days; target100 items, peer200x100, minimum3 pair supporters. Equal RRF60 with eligible E5; HYBRID/COLLABORATIVE only with positive CF evidence. Public/cold/revoked/error retains E5/rules. All candidates pass verified compatibility, deny, commercial and stock/cart recheck. Personalization_profile serializes consent and deletion; no client purchase or customer ID. DEMO cohort SYNTHETIC_TEST is hash pinned and requires both TEST/DEMO gates; no fake orders. Native diagrams are supplements to SD02 and UC12 activity."

def sync(project):
    with sqlite3.connect(project) as db:
        def row(name,kind):return db.execute('select ID,PARENT_ID,cast(DEFINITION as text) from MODEL_ELEMENT where NAME=? and MODEL_TYPE=?',(name,kind)).fetchone()
        def put(mid,kind,parent,name,body):db.execute('insert into MODEL_ELEMENT(ID,MODEL_TYPE,PARENT_ID,NAME,DEFINITION) values(?,?,?,?,?)',(mid,kind,parent,name,body.encode()))
        def child(body,entry):
            if '\n\tChild=(' not in body:return body.rsplit('}',1)[0]+'\tChild=(\n\t\t'+entry+'\n\t);\n}'
            m=re.search(r'\n\tChild=\((.*?)\n\t\);',body,re.S)
            return body[:m.start(1)]+m[1].rstrip()+',\n\t\t'+entry+body[m.end(1):]
        def op(name,return_type):
            return '{'+fresh_id()+':'+json.dumps(name)+':Operation {\n\t\tvisibility=71;\n\t\treturnType_string='+json.dumps(return_type)+';\n\t\t_modelEditable=T;\n\t\t_modelViews=NULL;\n\t}}'
        additions=[('InteractionUseCase','service', [('preferences','techzone.infrastructure.DiscoveryRepository.Preferences'),('setEnabled','techzone.infrastructure.DiscoveryRepository.Preferences'),('recordView','boolean'),('afterCartCommit','void'),('available','boolean')]),
            ('InteractionController','controller',[('preferences','PreferenceView'),('update','PreferenceView'),('view','EventView')]),
            ('CollaborativeRecommender','infrastructure',[('score','Result'),('stillConsented','boolean'),('scores','java.util.Map'),('fuse','java.util.List'),('available','boolean'),('syntheticAllowed','boolean')])]
        class_ids=[]
        for name,package,ops in additions:
            existing=row(name,'Class')
            if existing:class_ids.append((name,existing[0]));continue
            parent=row(package,'Package')[0];mid=fresh_id()
            body=mid+':'+json.dumps(name)+':Class {\n\t_modelEditable=T;\n\t_modelViews=NULL;\n\tdocumentation_plain='+json.dumps(NOTE)+';\n\tChild=(\n\t\t'+',\n\t\t'.join(op(n,t) for n,t in ops)+'\n\t);\n}'
            put(mid,'Class',parent,name,body);class_ids.append((name,mid))
            parents=[];current=parent
            while current:
                parents.insert(0,current);current=db.execute('select PARENT_ID from MODEL_ELEMENT where ID=?',(current,)).fetchone()[0]
            pbody=row(package,'Package')[2];pbody=child(pbody,'<'+':'.join([*parents,mid])+'>');db.execute('update MODEL_ELEMENT set DEFINITION=? where ID=?',(pbody.encode(),parent))
        for name,ops in [('RecommendUseCase',[('executePersonalized','techzone.domain.discovery.RecommendationList')]),('DiscoveryRepository',[('preferences','Preferences'),('updatePreferences','Preferences'),('recordInteraction','boolean'),('affinities','java.util.Map'),('variantIdsBySku','java.util.Map')]),('RecommendationList',[('markPersonalized','void'),('isPersonalized','boolean'),('getPersonalizationSource','java.lang.String')])]:
            mid,parent,body=row(name,'Class')
            for n,t in ops:
                if json.dumps(n)+':Operation {' not in body:body=child(body,op(n,t))
            body=assign(body,'documentation_plain',json.dumps(NOTE)) if '\tdocumentation_plain=' in body else body.replace('\n','\n\tdocumentation_plain='+json.dumps(NOTE)+';\n',1)
            db.execute('update MODEL_ELEMENT set DEFINITION=? where ID=?',(body.encode(),mid))
        profile=row('personalization_profile','DBTable')
        if not profile:
            customer=row('customer','DBTable');customer_col=re.search(r'\{([^:\s{}]+):"customer_id":DBColumn',customer[2])[1]
            table=fresh_id();fk=fresh_id();cols=[]
            for name,typ,num,nullable,length in [('customer_id','BIGINT',16,False,None),('enabled','BOOLEAN',3,False,None),('consented_at','TIMESTAMP',22,True,None),('updated_at','TIMESTAMP',22,False,None),('purpose','VARCHAR',27,False,32)]:
                block='{'+fresh_id()+':'+json.dumps(name)+':DBColumn {\n\t\t\t_modelEditable=T;\n\t\t\t_modelViews=NULL;\n\t\t\tnullable='+('T' if nullable else 'F')+';\n\t\t\ttype='+str(num)+';\n\t\t\ttypeName='+json.dumps(typ)+';\n'
                if length:block+='\t\t\tlength='+str(length)+';\n'
                if name=='customer_id':block+='\t\t\tprimaryKey=T;\n\t\t\tforeignKeyConstraints=(\n\t\t\t\t{'+fresh_id()+':"":DBForeignKeyConstraint {\n\t\t\t\t\trefColumn=<'+customer[0]+'$'+customer_col+'>;\n\t\t\t\t\tforeignKey=<'+fk+'>;\n\t\t\t\t}}\n\t\t\t);\n'
                cols.append(block+'\t\t}}')
            put(table,'DBTable',None,'personalization_profile',table+':"personalization_profile":DBTable {\n\t_modelEditable=T;\n\t_modelViews=NULL;\n\tdocumentation_plain='+json.dumps(NOTE)+';\n\tChild=(\n\t\t'+',\n\t\t'.join(cols)+'\n\t);\n}')
            put(fk,'DBForeignKey',None,'personalization_profile_customer_id_fkey',fk+':"personalization_profile_customer_id_fkey":DBForeignKey {\n\t_modelEditable=T;\n\t_modelViews=NULL;\n\tfromModel=<'+customer[0]+'>;\n\ttoModel=<'+table+'>;\n\tonDelete="Cascade";\n\tidentifying=T;\n\tfromMultiplicity="1";\n\ttoMultiplicity="0..1";\n}')
        customer=row('customer','DBTable')
        correct=re.search(r'\{([^:\s{}]+):"customer_id":DBColumn',customer[2])[1]
        profile=row('personalization_profile','DBTable')
        repaired=re.sub(r'refColumn=<.*?>;', 'refColumn=<'+customer[0]+'$'+correct+'>;',profile[2],flags=re.S)
        db.execute('update MODEL_ELEMENT set DEFINITION=? where ID=?',(repaired.encode(),profile[0]))
        mid,parent,body=row('interaction_event','DBTable')
        if ':"event_key":DBColumn {' not in body:
            body=child(body,'{'+fresh_id()+':"event_key":DBColumn {\n\t\t\t_modelEditable=T;\n\t\t\t_modelViews=NULL;\n\t\t\tnullable=T;\n\t\t\ttype=27;\n\t\t\ttypeName="VARCHAR";\n\t\t\tlength=36;\n\t\t}}')
            db.execute('update MODEL_ELEMENT set DEFINITION=? where ID=?',(body.encode(),mid))
        diagram_name='TechZone - UC12 Collaborative Personalization Contracts'
        if not db.execute('select 1 from DIAGRAM where NAME=?',(diagram_name,)).fetchone():
            did=fresh_id();shapes=[]
            template=db.execute("select cast(DEFINITION as text) from DIAGRAM_ELEMENT where SHAPE_TYPE='Class' limit 1").fetchone()[0]
            for i,(name,mid) in enumerate(class_ids):
                sid=fresh_id();shapes.append(sid);shape=re.sub(r'^[^\n]+',sid+':'+json.dumps(name)+':Class {',template,count=1)
                for key,val in [('metaModelElement','<'+mid+'>'),('x',str(40+440*i)),('y','50'),('width','400'),('height','270')]:shape=assign(shape,key,val)
                db.execute('insert into DIAGRAM_ELEMENT values(?,?,?,?,?,?,?,?)',(sid,'Class',did,mid,None,None,None,shape.encode()))
                body=db.execute('select cast(DEFINITION as text) from MODEL_ELEMENT where ID=?',(mid,)).fetchone()[0]
                view='(\n\t\t{'+fresh_id()+':"View":ModelView {\n\t\t\tcontainer=<'+did+'>;\n\t\t\tview="'+sid+'";\n\t\t}}\n\t)'
                body=assign(body,'_modelViews',view);db.execute('update MODEL_ELEMENT set DEFINITION=? where ID=?',(body.encode(),mid))
            body=did+':'+json.dumps(diagram_name)+':ClassDiagram {\n\t_modelEditable=T;\n\tgridWidth=16;\n\tgridHeight=16;\n\tzoomRatio=1.0;\n\tdocumentation='+json.dumps(NOTE)+';\n\tChild=(\n\t\t'+',\n\t\t'.join('<'+did+':'+sid+'>' for sid in shapes)+'\n\t);\n}'
            db.execute('insert into DIAGRAM values(?,?,?,?,?)',(did,'ClassDiagram',None,diagram_name,body.encode()))
            root=db.execute('select DIAGRAMS_DEFINITION from PROJECT_INFO').fetchone()[0];root=root.replace('\n\tChild=(','\n\tChild=(\n\t\t<'+did+'>,',1);db.execute('update PROJECT_INFO set DIAGRAMS_DEFINITION=?',(root,))
        # Model parameter and return types for the newly implemented contracts, not just names.
        contracts={
            'InteractionUseCase':{'preferences':('techzone.infrastructure.DiscoveryRepository.Preferences',[('customerId','long')]),'setEnabled':('techzone.infrastructure.DiscoveryRepository.Preferences',[('customerId','long'),('enabled','boolean')]),'recordView':('boolean',[('customerId','long'),('variantId','long'),('key','java.util.UUID')]),'afterCartCommit':('void',[('customerId','long'),('variantId','long')]),'available':('boolean',[])},
            'InteractionController':{'preferences':('techzone.presentation.controller.InteractionController.PreferenceView',[('principal','org.springframework.security.core.Authentication')]),'update':('techzone.presentation.controller.InteractionController.PreferenceView',[('principal','org.springframework.security.core.Authentication'),('request','techzone.presentation.controller.InteractionController.PreferenceRequest')]),'view':('techzone.presentation.controller.InteractionController.EventView',[('principal','org.springframework.security.core.Authentication'),('request','techzone.presentation.controller.InteractionController.ViewRequest')])},
            'CollaborativeRecommender':{'score':('techzone.infrastructure.CollaborativeRecommender.Result',[('customerId','long'),('eligibleIds','java.util.List<java.lang.Long>')]),'stillConsented':('boolean',[('customerId','long'),('result','techzone.infrastructure.CollaborativeRecommender.Result')]),'scores':('java.util.Map<java.lang.Long,java.lang.Double>',[('history','java.util.Map<java.lang.Long,java.lang.Double>'),('peers','java.util.List<java.util.Map<java.lang.Long,java.lang.Double>>'),('eligibleIds','java.util.List<java.lang.Long>')]),'fuse':('java.util.List<java.lang.Long>',[('base','java.util.List<java.lang.Long>'),('scores','java.util.Map<java.lang.Long,java.lang.Double>'),('withE5','boolean')]),'available':('boolean',[]),'syntheticAllowed':('boolean',[])},
            'RecommendUseCase':{'executePersonalized':('techzone.domain.discovery.RecommendationList',[('primaryVariantId','long'),('customerId','long'),('limit','int')])},
            'DiscoveryRepository':{'preferences':('techzone.infrastructure.DiscoveryRepository.Preferences',[('customerId','long')]),'updatePreferences':('techzone.infrastructure.DiscoveryRepository.Preferences',[('customerId','long'),('enabled','boolean')]),'recordInteraction':('boolean',[('customerId','long'),('variantId','long'),('type','java.lang.String'),('source','java.lang.String'),('key','java.util.UUID'),('allowSynthetic','boolean')]),'affinities':('java.util.Map<java.lang.Long,java.util.Map<java.lang.Long,java.lang.Double>>',[('customerId','long'),('peers','boolean')]),'variantIdsBySku':('java.util.Map<java.lang.String,java.lang.Long>',[('skus','java.util.List<java.lang.String>')])},
            'RecommendationList':{'markPersonalized':('void',[('source','java.lang.String')]),'isPersonalized':('boolean',[]),'getPersonalizationSource':('java.lang.String',[])}
        }
        primitive=dict(db.execute("select NAME,ID from MODEL_ELEMENT where MODEL_TYPE='DataType'"))
        for class_name,methods in contracts.items():
            mid,parent,body=row(class_name,'Class')
            for method,(returns,parameters) in methods.items():
                pattern=r'\{([^:\s{}]+):'+re.escape(json.dumps(method))+r':Operation \{.*?\n\t{1,2}\}\}'
                match=re.search(pattern,body,re.S);assert match,(class_name,method)
                operation='{'+match[1]+':'+json.dumps(method)+':Operation {\n\t\t\tvisibility=71;\n\t\t\t_modelEditable=T;\n\t\t\t_modelViews=NULL;\n'+type_field('returnType_string',returns,'\t\t\t')
                if class_name=='CollaborativeRecommender' and method in ('scores','fuse'):operation=operation.replace(':Operation {',':Operation {\n\t\t\tscope=65;',1)
                if parameters:
                    items=[]
                    for name,typ in parameters:
                        field_type='\t\t\t\t\ttype=<'+primitive[typ]+'>;\n' if typ in primitive else type_field('type_string',typ,'\t\t\t\t\t')
                        items.append('{'+fresh_id()+':'+json.dumps(name)+':Parameter {\n'+field_type+'\t\t\t\t\t_modelEditable=T;\n\t\t\t\t\t_modelViews=NULL;\n\t\t\t\t}}')
                    operation+='\t\t\tChild=(\n\t\t\t\t'+',\n\t\t\t\t'.join(items)+'\n\t\t\t);\n'
                operation+='\t\t}}'
                body=body[:match.start()]+operation+body[match.end():]
            db.execute('update MODEL_ELEMENT set DEFINITION=? where ID=?',(body.encode(),mid))
        # Keep the event UUID visible in the mapped domain model too.
        event=row('InteractionEvent','Class');event_table=row('interaction_event','DBTable')
        key_column=re.search(r'\{([^:\s{}]+):"event_key":DBColumn',event_table[2])[1]
        if ':"eventKey":Attribute {' not in event[2]:
            attribute='{'+fresh_id()+':"eventKey":Attribute {\n\t\t\t_modelEditable=T;\n\t\t\t_modelViews=NULL;\n\t\t\ttype_string="java.util.UUID";\n\t\t\tmultiplicity="0..1";\n\t\t\tormDetail={'+fresh_id()+':"":ORMAttributeDetail {\n\t\t\t\tpersistable=1;\n\t\t\t\tcolumnModel=<'+event_table[0]+'$'+key_column+'>;\n\t\t\t\t_modelEditable=T;\n\t\t\t}};\n\t\t}}'
            db.execute('update MODEL_ELEMENT set DEFINITION=? where ID=?',(child(event[2],attribute).encode(),event[0]))
        erd_name='TechZone - UC12 Consent and Interaction ERD'
        if not db.execute('select 1 from DIAGRAM where NAME=?',(erd_name,)).fetchone():
            did=fresh_id();names=('customer','personalization_profile','interaction_event')
            tables={name:row(name,'DBTable')[0] for name in names};by_id={i:n for n,i in tables.items()}
            relations={mid:(by_id[short_address(value(body,'fromModel'))],by_id[short_address(value(body,'toModel'))])
                for mid,body in db.execute("select ID,cast(DEFINITION as text) from MODEL_ELEMENT where MODEL_TYPE='DBForeignKey'")
                if short_address(value(body,'fromModel')) in by_id and short_address(value(body,'toModel')) in by_id}
            assert len(relations)==2
            boxes={'customer':(4,4,29,10),'personalization_profile':(46,4,29,13),'interaction_event':(46,28,29,18)}
            routes=route_foreign_keys(boxes,relations);shapes={mid:fresh_id() for mid in set(by_id)|set(relations)}
            for mid,sid in shapes.items():
                kind='DBTable' if mid in by_id else 'DBForeignKey'
                name=by_id[mid] if mid in by_id else db.execute('select NAME from MODEL_ELEMENT where ID=?',(mid,)).fetchone()[0]
                template=db.execute('select cast(DEFINITION as text) from DIAGRAM_ELEMENT where SHAPE_TYPE=? limit 1',(kind,)).fetchone()[0]
                shape=re.sub(r'^[^\n]+',sid+':'+json.dumps(name)+':'+kind+' {',template,count=1)
                shape=assign(shape,'metaModelElement','<'+mid+'>')
                if kind=='DBTable':shape=reshape_table(shape,boxes[name])
                else:
                    a,b=relations[mid]
                    shape=assign(shape,'_fromShape','<'+did+':'+shapes[tables[a]]+'>')
                    shape=assign(shape,'_toShape','<'+did+':'+shapes[tables[b]]+'>')
                    shape=reshape_link(shape,routes[mid],boxes[a],boxes[b])
                db.execute('insert into DIAGRAM_ELEMENT values(?,?,?,?,?,?,?,?)',(sid,kind,did,mid,None,None,None,shape.encode()))
                body=db.execute('select cast(DEFINITION as text) from MODEL_ELEMENT where ID=?',(mid,)).fetchone()[0]
                m=re.search(r'\n\t_modelViews=(NULL|\(.*?\n\t\));',body,re.S)
                entry='{'+fresh_id()+':"View":ModelView {\n\t\t\tcontainer=<'+did+'>;\n\t\t\tview="'+sid+'";\n\t\t}}'
                views='(\n\t\t'+entry+'\n\t)' if m[1]=='NULL' else m[1][:-1].rstrip()+',\n\t\t'+entry+'\n\t)'
                body=body[:m.start(1)]+views+body[m.end(1):]
                db.execute('update MODEL_ELEMENT set DEFINITION=? where ID=?',(body.encode(),mid))
            diagram=did+':'+json.dumps(erd_name)+':ERDiagram {\n\t_modelEditable=T;\n\tgridWidth=16;\n\tgridHeight=16;\n\tzoomRatio=1.0;\n\tdocumentation='+json.dumps(NOTE)+';\n\tChild=(\n\t\t'+',\n\t\t'.join('<'+did+':'+sid+'>' for sid in shapes.values())+'\n\t);\n}'
            db.execute('insert into DIAGRAM values(?,?,?,?,?)',(did,'ERDiagram',None,erd_name,diagram.encode()))
            root=db.execute('select DIAGRAMS_DEFINITION from PROJECT_INFO').fetchone()[0];root=root.replace('\n\tChild=(','\n\tChild=(\n\t\t<'+did+'>,',1);db.execute('update PROJECT_INFO set DIAGRAMS_DEFINITION=?',(root,))
        # Current supplements explicitly supersede old generic SD02 ranking descriptions.
        for table,key,where in [('DIAGRAM','documentation',"NAME like '%UC12%' or NAME like '%SD02%'")]:
            for mid,body in db.execute('select ID,cast(DEFINITION as text) from '+table+' where '+where).fetchall():
                body=assign(body,key,json.dumps(NOTE)) if '\t'+key+'=' in body else body.replace('\n','\n\t'+key+'='+json.dumps(NOTE)+';\n',1)
                db.execute('update '+table+' set DEFINITION=? where ID=?',(body.encode(),mid))
        assert db.execute('pragma integrity_check').fetchone()==('ok',)

if __name__=='__main__':sync(ROOT/'docs/reference/vpp/TechZone_Design_ORM.vpp')
