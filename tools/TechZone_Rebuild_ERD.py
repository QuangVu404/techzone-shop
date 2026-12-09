#!/usr/bin/env python3
"""Build a new editable TechZone ERD view from the project's ORM mapping (VP 18.1)."""

import argparse
from collections import Counter
from contextlib import closing
import heapq
import itertools
import json
from pathlib import Path
import re
import sqlite3
import uuid


DIAGRAM = 'TechZone - Complete Domain ERD'
DESIGN = 'TechZone Electronics E-Commerce Information System Class Diagram - Design'
ORM_PERSISTABLE = '<8iE2UQWFYEASDhGX>'
GRID = 16
GROUPS = (
    ('app_user', 'staff', 'user_account', 'user_account_role', 'full_name'),
    ('customer', 'customer_address', 'shopping_cart', 'cart_item',
     'search_request', 'interaction_event', 'recommendation_list'),
    ('sales_order', 'shipping_contact', 'payment', 'gateway_payment_result', 'order_item'),
    ('shipment', 'shipment_item', 'unit_allocation', 'inventory_unit',
     'stock_reservation', 'inventory_balance'),
    ('product_variant', 'technical_spec', 'compatibility_rule', 'warranty', 'rma_request'),
    ('product', 'computer', 'smartphone', 'peripheral', 'mobile_accessory'),
)
DIRECTIONS = ((1, 0), (0, 1), (-1, 0), (0, -1))


def value(text, name):
    match = re.search(r'^\t' + re.escape(name) + r'=([^\n]*);$', text, re.M)
    if not match:
        raise ValueError(f'Missing {name} in {text.splitlines()[0]}')
    return match[1]


def assign(text, name, new):
    previous = value(text, name)
    return text.replace(f'\n\t{name}={previous};', f'\n\t{name}={new};', 1)


def short_address(address):
    return address.strip('<>').split(':')[-1]


def fresh_id():
    return uuid.uuid4().hex[:16]


def rectangles(table_definitions):
    boxes = {}
    for column, group in enumerate(GROUPS):
        top = 3 + (column % 2)
        for name in group:
            fields = table_definitions[name].count(':DBColumn {')
            width = 25 if name in {'sales_order', 'gateway_payment_result', 'compatibility_rule'} else 22
            height = (34 + 19 * fields + GRID - 1) // GRID
            boxes[name] = (3 + column * 36, top, width, height)
            top += height + 8
    return boxes


def available_ports(box):
    left, top, width, height = box
    for u in range(left+3,left+width-2,3):
        yield (u,top), (u,top-2), 3
        yield (u,top+height), (u,top+height+2), 1
    for v in range(top+2,top+height-1,2):
        yield (left,v), (left-2,v), 2
        yield (left+width,v), (left+width+2,v), 0


def routing_grid(boxes):
    blocked = set()
    for left,top,w,h in boxes.values():
        blocked.update(itertools.product(range(left-1,left+w+2),range(top-1,top+h+2)))
    return blocked, max(l+w for l,_,w,_ in boxes.values())+4, max(t+h for _,t,_,h in boxes.values())+4


def route_foreign_keys(boxes, relations):
    blocked, width, height = routing_grid(boxes)
    lanes = Counter()
    crossings = Counter()
    used_ports = set()
    plans = {}

    def distance(a,b):
        return abs(a[0]-b[0])+abs(a[1]-b[1])

    def route_edge(source,target):
        start_candidates = [p for p in available_ports(boxes[source]) if p[0] not in used_ports]
        dest_candidates = [p for p in available_ports(boxes[target]) if p[0] not in used_ports]
        destinations = {stub: (point,direction) for point,stub,direction in dest_candidates}
        if not start_candidates or not destinations:
            raise ValueError(f'No connector port for {source} → {target}')
        min_x,max_x = min(p[0] for p in destinations),max(p[0] for p in destinations)
        min_y,max_y = min(p[1] for p in destinations),max(p[1] for p in destinations)
        def lower_bound(x,y):
            return max(min_x-x,0,x-max_x) + max(min_y-y,0,y-max_y)
        todo, scores, previous, starts = [], {}, {}, {}
        for point,stub,direction in start_candidates:
            state = (*stub,direction)
            scores[state] = 0
            starts[state] = point
            heapq.heappush(todo,(lower_bound(*stub),0,state))
        while todo:
            _, cost, state = heapq.heappop(todo)
            if cost != scores[state]:
                continue
            x,y,direction = state
            if (x,y) in destinations:
                end,outward = destinations[(x,y)]
                # Enter the final stub on its straight continuation when possible.
                if direction != outward:
                    points = [(x,y), end]
                    while state in previous:
                        state = previous[state]
                        points.insert(0,state[:2])
                    points.insert(0,starts[state])
                    return points
            for turn,(dx,dy) in enumerate(DIRECTIONS):
                if turn == (direction+2)%4:
                    continue
                p=(x+dx,y+dy)
                if not (0 <= p[0] <= width and 0 <= p[1] <= height) or p in blocked:
                    continue
                lane=tuple(sorted(((x,y),p)))
                score=cost + 1 + (5 if turn!=direction else 0) + 30*lanes[lane] + 4*crossings[(p,1-turn%2)]
                nxt=(*p,turn)
                if score < scores.get(nxt,float('inf')):
                    scores[nxt]=score
                    previous[nxt]=state
                    heapq.heappush(todo,(score+lower_bound(*p),score,nxt))
        raise ValueError(f'No route for {source} → {target}')

    order = sorted(relations,key=lambda k: (distance(boxes[relations[k][0]],boxes[relations[k][1]]),k))
    for key in order:
        source,target=relations[key]
        points=route_edge(source,target)
        used_ports.update((points[0],points[-1]))
        for a,b in zip(points,points[1:]):
            dx,dy=b[0]-a[0], b[1]-a[1]
            assert dx == 0 or dy == 0
            steps=abs(dx)+abs(dy)
            dx,dy=dx//steps,dy//steps
            for n in range(steps):
                u=(a[0]+dx*n,a[1]+dy*n)
                v=(u[0]+dx,u[1]+dy)
                lanes[tuple(sorted((u,v)))]+=1
                crossings[(v,0 if dx else 1)]+=1
        corners=[points[0]]
        for a,b,c in zip(points,points[1:],points[2:]):
            if (a[0]!=c[0] and a[1]!=c[1]):
                corners.append(b)
        corners.append(points[-1])
        plans[key]=[(GRID*x,GRID*y) for x,y in corners]
    return plans


def reshape_table(text, box):
    x,y,w,h=[GRID*p for p in box]
    for name,number in zip(('x','y','width','height'),(x,y,w,h)):
        text=assign(text,name,str(number))
    return re.sub(r'(@width=)\d+(;,)',lambda m: f'{m[1]}{w-1}{m[2]}',text,count=1)


def reshape_link(text, route, a, b):
    ax,ay=[GRID*v for v in a[:2]]
    bx,by=[GRID*v for v in b[:2]]
    offsets=[(x-ax,y-ay) for x,y in route[:-1]]
    offsets.append((route[-1][0]-bx,route[-1][1]-by))
    xs=[x-ax for x,y in route]
    ys=[y-ay for x,y in route]
    data={'x':min(xs)-100,'y':min(ys)-100,'width':max(xs)-min(xs)+200,'height':max(ys)-min(ys)+200,
          '_points':json.dumps(''.join(f'{x},{y};' for x,y in offsets))}
    for name,new in data.items():
        text=assign(text,name,str(new))
    return text


def verify_class_mapping(db, table_ids):
    query = """
        SELECT m.ID, m.NAME, CAST(m.DEFINITION AS TEXT)
        FROM DIAGRAM d
        JOIN DIAGRAM_ELEMENT v ON v.DIAGRAM_ID = d.ID
        JOIN MODEL_ELEMENT m ON m.ID = v.MODEL_ELEMENT_ID
        WHERE d.NAME = ? AND v.SHAPE_TYPE = 'Class'
    """
    mapped = set()
    inherited = set()
    classes = {i:(name,text) for i,name,text in db.execute(query,(DESIGN,)) if ORM_PERSISTABLE in text}
    for identifier,(name,text) in classes.items():
        ref = re.search(r'^\t\ttableModel=(<[^>]+>);$',text,re.M)
        if ref:
            mapped.add(short_address(ref[1]))
        elif '\n\t\tinheritanceStrategy=0;' in text:
            inherited.add(identifier)
        else:
            raise ValueError(f'Missing table mapping for {name}')
    generalizations = {
        short_address(value(text,'toModel')):short_address(value(text,'fromModel'))
        for text, in db.execute("SELECT CAST(DEFINITION AS TEXT) FROM MODEL_ELEMENT WHERE MODEL_TYPE='Generalization'")
    }
    if (len(classes)!=37 or mapped!=table_ids or len(inherited)!=4
            or any(classes.get(generalizations.get(i),('',))[0]!='Payment' for i in inherited)):
        raise ValueError('Class Design must map 37 persisted classes to the 33 TechZone tables')


def rebuild(db):
    row=db.execute('SELECT * FROM DIAGRAM WHERE DIAGRAM_TYPE=? AND NAME=?',('ERDiagram',DIAGRAM)).fetchone()
    if row is None:
        raise ValueError(f'Open the verified starter containing {DIAGRAM}')
    old_id,kind,parent,name,diagram_record=row
    previous=db.execute('SELECT * FROM DIAGRAM_ELEMENT WHERE DIAGRAM_ID=?',(old_id,)).fetchall()

    table_by_id={}
    table_definitions={}
    definitions=dict(db.execute('SELECT ID,CAST(DEFINITION AS TEXT) FROM MODEL_ELEMENT'))
    core_names = {n for group in GROUPS for n in group}
    for identifier,label in db.execute("SELECT ID,NAME FROM MODEL_ELEMENT WHERE MODEL_TYPE='DBTable'"):
        if label not in core_names:
            continue  # Operational catalog tables have a separate ERD; preserve them.
        table_by_id[identifier]=label
        table_definitions[label]=definitions[identifier]
    if set(table_definitions) != {n for group in GROUPS for n in group}:
        raise ValueError('This tool is for the 33-table TechZone starter schema')
    verify_class_mapping(db,set(table_by_id))
    relations={}
    for identifier, in db.execute("SELECT ID FROM MODEL_ELEMENT WHERE MODEL_TYPE='DBForeignKey'"):
        ends=tuple(short_address(value(definitions[identifier],k)) for k in ('fromModel','toModel'))
        if all(end in table_by_id for end in ends):
            relations[identifier]=tuple(table_by_id[end] for end in ends)
    views={r[3]:r for r in previous}
    if (len(relations)!=45 or set(views)!=set(table_by_id)|set(relations)
            or len(views)!=len(previous)):
        raise ValueError('Expected 33 tables and their 45 approved foreign keys in the physical mapping')

    boxes=rectangles(table_definitions)
    paths=route_foreign_keys(boxes,relations)
    new_id=fresh_id()
    replacements={old_id:new_id,**{r[0]:fresh_id() for r in previous}}
    pattern=re.compile('|'.join(re.escape(n) for n in replacements))
    def substitute(record):
        return pattern.sub(lambda m:replacements[m[0]],record)

    diagram=substitute(diagram_record.decode())
    diagram=assign(diagram,'zoomRatio','0.26')
    diagram=assign(diagram,'diagramPreviewData_id','NULL')
    db.execute('INSERT INTO DIAGRAM VALUES (?,?,?,?,?)',(new_id,kind,parent,name,diagram.encode()))
    for shape,typ,_,model,composite,reference,p,record in previous:
        text=substitute(record.decode())
        if typ=='DBTable':
            text=reshape_table(text,boxes[table_by_id[model]])
        else:
            a,b=relations[model]
            text=reshape_link(text,paths[model],boxes[a],boxes[b])
        db.execute('INSERT INTO DIAGRAM_ELEMENT VALUES (?,?,?,?,?,?,?,?)',
                   (replacements[shape],typ,new_id,model,composite,reference,replacements.get(p,p),text.encode()))
        updated=substitute(definitions[model])
        assert updated!=definitions[model]
        db.execute('UPDATE MODEL_ELEMENT SET DEFINITION=? WHERE ID=?',(updated.encode(),model))

    for identifier, text in db.execute("SELECT ID,CAST(DEFINITION AS TEXT) FROM DIAGRAM WHERE ID NOT IN (?,?)",(old_id,new_id)).fetchall():
        if old_id in text:
            db.execute('UPDATE DIAGRAM SET DEFINITION=? WHERE ID=?',(substitute(text).encode(),identifier))
    db.execute('DELETE FROM DIAGRAM_ELEMENT WHERE DIAGRAM_ID=?',(old_id,))
    db.execute('DELETE FROM DIAGRAM WHERE ID=?',(old_id,))
    resource_prefix = f'vpdiagramshapes/{old_id}.vps/'
    db.execute('DELETE FROM PROJECT_FILE WHERE PATH LIKE ? OR PATH=?',
               (resource_prefix+'%',f'diagramcacheimage/{old_id}'))
    preview = value(diagram_record.decode(),'diagramPreviewData_id')
    if preview != 'NULL':
        db.execute('DELETE FROM PROJECT_FILE WHERE PATH=?',(f'diagramPreviewData/{json.loads(preview)}',))
    for key in ('DEFINITION','DIAGRAMS_DEFINITION'):
        current=db.execute(f'SELECT {key} FROM PROJECT_INFO').fetchone()[0]
        text=current.decode() if isinstance(current,bytes) else current
        if old_id in text:
            new=substitute(text)
            db.execute(f'UPDATE PROJECT_INFO SET {key}=?',(new.encode() if isinstance(current,bytes) else new,))
    if db.execute('PRAGMA integrity_check').fetchone()!=('ok',) or db.execute('PRAGMA foreign_key_check').fetchall():
        raise ValueError('Visual Paradigm project integrity check failed')
    return new_id


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--project',type=Path,required=True,help='The original TechZone_Design_ORM.vpp from the starter')
    parser.add_argument('--out',type=Path,required=True,help='Path of the new .vpp file')
    args=parser.parse_args()
    source=args.project.resolve(strict=True)
    target=args.out.resolve()
    if target.suffix.lower()!='.vpp':
        parser.error('--out must be a .vpp file')
    target.parent.mkdir(parents=True,exist_ok=True)
    temporary=target.with_name(f'.{target.name}.{fresh_id()}.tmp')
    try:
        with closing(sqlite3.connect(source.as_uri()+'?mode=ro',uri=True)) as original:
            with closing(sqlite3.connect(temporary)) as output:
                original.backup(output)
                with output:
                    new_id=rebuild(output)
        # Publishing a complete file with a hard link refuses to overwrite an existing project.
        target.hardlink_to(temporary)
    except FileExistsError:
        parser.error(f'Output already exists: {target}')
    finally:
        temporary.unlink(missing_ok=True)
    print(f'{target} — new ERD {new_id}, 33 tables and 45 foreign keys')


if __name__=='__main__':
    main()
