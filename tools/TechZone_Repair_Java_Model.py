"""Repair Java export dependencies in native VP; never write application source.

The inventory comes from JavaContractInventory (javac), not guessed DTO types.
Record DTOs are represented as UML classes with their real component types;
generated Java remains a design skeleton, separate from implemented application.
"""
import argparse,json,re,sqlite3
from contextlib import closing
from pathlib import Path
from TechZone_Rebuild_ERD import fresh_id


def arguments(text):
    parts=[];start=depth=0
    for i,c in enumerate(text):
        if c=='<':depth+=1
        elif c=='>':depth-=1
        elif c==',' and depth==0:parts.append(text[start:i].strip());start=i+1
    parts.append(text[start:].strip())
    return parts


def binding(typ,indent):
    """VP's actual nested TemplateTypeBindInfo format, verified with InstantReverse."""
    base=typ.split('<',1)[0].strip()
    modifier=''
    while base.endswith('[]'):base=base[:-2];modifier+='[]'
    body='{'+fresh_id()+':"":TemplateTypeBindInfo {\n'+indent+'\tbindedType_string='+json.dumps(base)+';\n'
    if modifier:body+=indent+'\ttypeModifier='+json.dumps(modifier)+';\n'
    if '<' in typ:
        details=[]
        for arg in arguments(typ[typ.index('<')+1:typ.rindex('>')]):
            details.append('{'+fresh_id()+':"":TemplateTypeBindDetails {\n'+indent+'\t\t\targuments='+binding(arg,indent+'\t\t\t')+';\n'+indent+'\t\t\t_modelEditable=T;\n'+indent+'\t\t}}')
        body+=indent+'\tdetails=(\n'+indent+'\t\t'+',\n'.join(details)+'\n'+indent+'\t);\n'
    return body+indent+'\t_modelViews=NULL;\n'+indent+'\t_modelEditable=T;\n'+indent+'}}'


def type_field(key,typ,indent):
    if '<' not in typ:
        modifier=''
        while typ.endswith('[]'):typ=typ[:-2];modifier+='[]'
        return indent+key+'='+json.dumps(typ)+';\n'+(indent+'typeModifier='+json.dumps(modifier)+';\n' if modifier else '')
    base=typ.split('<',1)[0].strip()
    return indent+key+'='+json.dumps(base)+';\n'+indent+'templateTypeBindInfo='+binding(typ,indent)+';\n'


def add_child(body,entry):
    m=re.search(r'\n\tChild=\((.*?)\n\t\);',body,re.S)
    if not m:return body.rsplit('}',1)[0]+'\tChild=(\n\t\t'+entry+'\n\t);\n}'
    return body[:m.start(1)]+m[1].rstrip()+',\n\t\t'+entry+body[m.end(1):]


def repair(project,inventory):
    with closing(sqlite3.connect(project)) as db, db:
        records={i:dict(kind=k,parent=p,name=n,body=b) for i,k,p,n,b in db.execute('select ID,MODEL_TYPE,PARENT_ID,NAME,cast(DEFINITION as text) from MODEL_ELEMENT')}
        def address(mid):
            ids=[]
            while mid:ids.insert(0,mid);mid=records[mid]['parent']
            return ':'.join(ids)
        def qualified(mid):
            names=[]
            while mid:names.insert(0,records[mid]['name']);mid=records[mid]['parent']
            return '.'.join(names)
        def save(mid):db.execute('update MODEL_ELEMENT set DEFINITION=? where ID=?',(records[mid]['body'].encode(),mid))
        types={qualified(i):i for i,r in records.items() if r['kind'] in ('Class','Interface','Enumeration') and qualified(i).startswith('techzone.')}
        # Short IDs in package children were visible to SQL audits but not VP's generator.
        fixed_refs=0
        for mid,r in records.items():
            if r['kind']!='Package':continue
            def full(m):
                nonlocal fixed_refs
                target=m[1]
                if target in records and records[target]['parent']==mid:fixed_refs+=1;return '<'+address(target)+'>'
                return m[0]
            r['body']=re.sub(r'<([^:>]+)>',full,r['body']);save(mid)
        def dependencies(body):
            strings=re.findall(r'(?:type_string|returnType_string|bindedType_string)=("(?:[^"\\]|\\.)*");',body)
            return {n for raw in strings for n in re.findall(r'\btechzone\.[\w.]+',json.loads(raw)) if n in inventory}
        pending=set().union(*(dependencies(records[mid]['body']) for mid in types.values()))-types.keys()
        added=[]
        while pending:
            fqn=min(pending,key=lambda n:n.count('.'));pending.remove(fqn)
            if fqn in types:continue
            item=inventory[fqn];owner=item['owner']
            if owner and owner not in types:pending.add(owner);pending.add(fqn);continue
            if owner:parent=types[owner]
            else:
                package=fqn.rsplit('.',1)[0]
                parent=next(i for i,r in records.items() if r['kind']=='Package' and qualified(i)==package)
            mid=fresh_id();name=fqn.rsplit('.',1)[1]
            kind='Enumeration' if item['kind']=='ENUM' else 'Class'
            doc='Java export dependency; actual '+item['kind']+' '+fqn+'. UML DTO shape; implemented behavior stays in the application. No ORM entity or new business use case.'
            body=mid+':'+json.dumps(name)+':'+kind+' {\n\t_modelEditable=T;\n\tvisibility=71;\n\t_modelViews=NULL;\n\tdocumentation_plain='+json.dumps(doc)+';\n'
            if owner:body+='\tjavaDetail={'+fresh_id()+':"":JavaClassCodeDetail {\n\t\tjavaStatic=T;\n\t\t_modelViews=NULL;\n\t\t_modelEditable=T;\n\t}};\n'
            children=[]
            for field in item['fields']:
                children.append('{'+fresh_id()+':'+json.dumps(field['name'])+':Attribute {\n\t\t\t_modelEditable=T;\n\t\t\t_modelViews=NULL;\n'+type_field('type_string',field['type'],'\t\t\t')+'\t\t}}')
                pending.update(n for n in re.findall(r'\btechzone\.[\w.]+',field['type']) if n in inventory and n not in types)
            for literal in item['literals']:children.append('{'+fresh_id()+':'+json.dumps(literal)+':EnumerationLiteral {\n\t\t\t_modelEditable=T;\n\t\t\t_modelViews=NULL;\n\t\t}}')
            if children:body+='\tChild=(\n\t\t'+',\n\t\t'.join(children)+'\n\t);\n'
            body+='}'
            records[mid]=dict(kind=kind,parent=parent,name=name,body=body);types[fqn]=mid
            db.execute('insert into MODEL_ELEMENT(ID,MODEL_TYPE,PARENT_ID,NAME,DEFINITION) values(?,?,?,?,?)',(mid,kind,parent,name,body.encode()))
            records[parent]['body']=add_child(records[parent]['body'],'<'+address(mid)+'>');save(parent);added.append(fqn)
        fixed_generics=fixed_scopes=0
        for fqn,mid in types.items():
            def generic(m):
                nonlocal fixed_generics
                typ=json.loads(m[3])
                if '<' not in typ and not typ.endswith('[]'):return m[0]
                fixed_generics+=1;return type_field(m[2],typ,m[1]).rstrip('\n')
            body=re.sub(r'(?m)^(\t+)(type_string|returnType_string|bindedType_string)=("(?:[^"\\]|\\.)*");',generic,records[mid]['body'])
            if fqn in inventory:
                def scope(m):
                    nonlocal fixed_scopes
                    methods=[a for a in inventory[fqn]['methods'] if a['name']==m[1]]
                    result=m[0]
                    if methods and all(a['static'] for a in methods) and not re.search(r'\bscope=65;',result):
                        result=result.replace(':Operation {',':Operation {\n\t\t\tscope=65;',1);fixed_scopes+=1
                    if len(methods)==1 and methods[0].get('visibility')=='package':result=re.sub(r'visibility=\d+;','visibility=68;',result,count=1)
                    return result
                body=re.sub(r'"([^"\\]+)":Operation \{.*?\n\t{1,2}\}\}',scope,body,flags=re.S)
            records[mid]['body']=body;save(mid)
        assert db.execute('pragma integrity_check').fetchone()==('ok',)
        return dict(fixedPackageReferences=fixed_refs,fixedGenericTypes=fixed_generics,fixedStaticScopes=fixed_scopes,addedTypes=added)


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--project',type=Path,required=True);p.add_argument('--inventory',type=Path,required=True);p.add_argument('--report',type=Path,required=True);a=p.parse_args()
    if a.project.with_name('.'+a.project.name+'.lck').exists():p.error('Close this project in Visual Paradigm before updating the native model')
    report=repair(a.project,json.loads(a.inventory.read_text('utf8')));a.report.write_text(json.dumps(report,indent=2),encoding='utf8');print(json.dumps(report,indent=2))
