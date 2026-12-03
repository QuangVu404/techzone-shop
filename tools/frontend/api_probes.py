"""HTTP/customer helpers for the owned PostgreSQL regression runtime."""
import json,uuid,time,urllib.request,urllib.error,urllib.parse
from runtime import ROOT,OUT,sql
BASE='http://localhost:18080'
def call(path,method='GET',body=None,subject=None,key=None,port=18080):
    headers={}
    if subject:headers['X-TechZone-Test-Subject']=subject
    if key:headers['Idempotency-Key']=key
    if body is not None:body=json.dumps(body,ensure_ascii=False).encode();headers['Content-Type']='application/json'
    req=urllib.request.Request(f'http://localhost:{port}'+path,body,headers,method=method)
    try:
        with urllib.request.urlopen(req,timeout=45) as r:return r.status,json.load(r)
    except urllib.error.HTTPError as e:return e.code,json.loads(e.read())
def customer(email=True):
    subject='regression-'+uuid.uuid4().hex
    address="'regression@example.test'" if email else 'null'
    result=sql(f"with u as (insert into app_user(user_id,email,created_at,updated_at) values(nextval('techzone_id_seq'),{address},now(),now()) returning user_id), c as(insert into customer select user_id from u returning customer_id) insert into user_account select customer_id,'{subject}','ACTIVE' from c returning user_id;")
    return subject,int(result.splitlines()[0])
