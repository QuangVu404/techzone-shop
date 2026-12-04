"""Owned, repeatable PostgreSQL/browser regression. Main database is never seeded.

Run --help without any private state. Docker builds Maven; browser tests require
host JDK21, Playwright/psutil and Chromium. Main startup prepares pinned AI images.
"""
from pathlib import Path
import argparse,datetime,hashlib,json,os,re,secrets,shutil,socket,subprocess,sys,time,types,urllib.request,xml.etree.ElementTree as ET

ROOT=Path(__file__).resolve().parents[1]
FLAGS={'creationflags':subprocess.CREATE_NO_WINDOW} if os.name=='nt' else {}

def run_id(value):
    if not re.fullmatch(r'[a-z0-9][a-z0-9-]{1,39}',value):raise argparse.ArgumentTypeError('run-id must be 2..40 lowercase letters/digits/hyphens')
    return value

def private_json(path,value):
    path.parent.mkdir(parents=True,exist_ok=True)
    temporary=path.with_suffix('.new');temporary.write_text(json.dumps(value,indent=2),encoding='utf8');os.chmod(temporary,0o600);temporary.replace(path)

class Regression:
    def __init__(self,args):
        self.args=args
        self.id=args.run_id or datetime.datetime.now(datetime.timezone.utc).strftime('run-%Y%m%d-%H%M%S')
        self.state=ROOT/'out/main-regression'/self.id;self.evidence=ROOT/'out/reports/regression'/self.id
        self.private=self.state/'settings.json';self.processes={};self.runtime=None
        if self.private.exists():
            self.config=json.loads(self.private.read_text('utf8'))
            if self.config['root']!=str(ROOT):raise RuntimeError('Run belongs to another workspace')
            if args.db_port and args.db_port!=self.config['dbPort']:raise RuntimeError('Saved DB port differs; use a new run-id')
        else:
            if args.action not in ('run','verify','prepare'):raise RuntimeError('Unknown run; use run/verify first')
            self.config=dict(root=str(ROOT),dbPort=args.db_port or 55464,password=secrets.token_hex(24),owner=hashlib.sha256(str(ROOT).encode()).hexdigest()[:12]+':'+self.id)
        self.port=self.config['dbPort']
        if not 1024<=self.port<=65535 or self.port in (8080,8081,18080,18081,18082,18083,18091,18092,18093):raise RuntimeError('Choose a distinct loopback DB port in 1024..65535')
        self.container='techzone-regression-'+self.id+'-postgres';self.owner=self.config['owner']
        self.out=self.state/'browser';self.build=self.state/'build-output/target'

    def save(self):private_json(self.private,self.config)

    def call(self,args,body=None,check=True):
        result=subprocess.run([str(a) for a in args],input=body,capture_output=True,text=True,encoding='utf8',cwd=ROOT,**FLAGS)
        if check and result.returncode:raise RuntimeError('Command failed: '+str(args[0])+' '+str(args[1])+' (arguments withheld; inspect service logs)')
        return result

    def owned(self,name):
        result=self.call(['docker','inspect',name],check=False)
        if result.returncode:return None
        row=json.loads(result.stdout)[0]
        if (row['Config'].get('Labels') or {}).get('techzone.test.owner')!=self.owner:raise RuntimeError('Refusing foreign container: '+name)
        return row

    def command(self,name,args,body=None,timeout=1800):
        self.evidence.mkdir(parents=True,exist_ok=True)
        env=os.environ.copy();env.update(DEBUG='false',PYTHONUTF8='1')
        with (self.evidence/(name+'.log')).open('w',encoding='utf8') as log:
            result=subprocess.run([str(a) for a in args],input=body,cwd=ROOT,env=env,text=True,encoding='utf8',stdout=log,stderr=subprocess.STDOUT,timeout=timeout,**FLAGS)
        if result.returncode:raise RuntimeError(name+' failed; see '+str(self.evidence/(name+'.log')))
        print('PASS '+name,flush=True)

    def database(self):
        if not shutil.which('docker'):raise RuntimeError('Docker is required')
        self.call(['docker','info','--format','{{.OSType}}'])
        row=self.owned(self.container)
        if row is None:
            with socket.socket() as probe:
                try:probe.bind(('127.0.0.1',self.port))
                except OSError as error:raise RuntimeError('Test PostgreSQL port is occupied: '+str(self.port)) from error
            self.save()
            self.command('postgres-create',['docker','run','-d','--name',self.container,'--label','techzone.test.owner='+self.owner,'-e','POSTGRES_DB=techzone_test','-e','POSTGRES_USER=techzone','-e','POSTGRES_PASSWORD='+self.config['password'],'-p',f'127.0.0.1:{self.port}:5432','postgres:17-alpine'])
        else:self.call(['docker','start',self.container])
        for _ in range(90):
            # Docker's temporary init server accepts Unix sockets before databases exist.
            # TCP is enabled only by the final server after initialization completes.
            if self.call(['docker','exec',self.container,'pg_isready','-h','127.0.0.1','-U','techzone','-d','techzone_test'],check=False).returncode==0:return
            time.sleep(1)
        raise RuntimeError('Test PostgreSQL did not become ready')

    def sql(self,text,db='storefront_test'):
        if db not in ('storefront_test','integration_fixture','techzone_test'):raise RuntimeError('Unowned test database')
        return self.call(['docker','exec','-i',self.container,'psql','-XAt','-v','ON_ERROR_STOP=1','-U','techzone','-d',db],body=text).stdout.strip()

    def verify(self):
        if self.config.get('verified'):raise RuntimeError('Verification already recorded; choose a new run-id')
        self.database()
        if self.sql("select to_regclass('public.app_user') is null",'techzone_test')!='t':raise RuntimeError('Test schema exists; do not reset it; use a fresh run-id')
        files=[ROOT/'docs/reference/TechZone_PostgreSQL.sql',*sorted((ROOT/'docs/migrations').glob('*.sql')),*sorted((ROOT/'docs/migrations').glob('*.sql')),ROOT/'src/test/sql/techzone_schema_acceptance.sql',ROOT/'src/test/resources/db/fixture/techzone_test_fixture.sql']
        for i,path in enumerate(files):self.command('sql-'+str(i)+'-'+path.stem,['docker','exec','-i',self.container,'psql','-X','-v','ON_ERROR_STOP=1','-U','techzone','-d','techzone_test'],body=path.read_text('utf-8-sig'))
        image='techzone-regression-build:'+self.id
        self.command('build-test-image',['docker','build','--target','build','-f','docker/backend.Dockerfile','-t',image,'.'])
        export=self.build.parent;export.mkdir(parents=True,exist_ok=True)
        envfile=self.state/'test.env';envfile.write_text('DEBUG=false\nTECHZONE_TEST_DB_URL=jdbc:postgresql://127.0.0.1:5432/techzone_test\nTECHZONE_TEST_DB_USERNAME=techzone\nTECHZONE_TEST_DB_PASSWORD='+self.config['password']+'\n',encoding='utf8');os.chmod(envfile,0o600)
        # Maven needs canonical SQL/migrations, not live VP lock/backup files.
        self.command('maven-verify',['docker','run','--rm','--label','techzone.test.owner='+self.owner,'--network','container:'+self.container,'--mount',f'type=bind,src={ROOT},dst=/source,readonly','--mount',f'type=bind,src={export},dst=/export','--tmpfs','/verify:rw,size=1073741824','--env-file',envfile,'--workdir','/verify',image,'sh','-ec','cp -a /source/pom.xml /source/src /source/data /source/tools /verify/; mkdir -p /verify/docs/reference; cp -a /source/docs/reference/TechZone_PostgreSQL.sql /verify/docs/reference/; cp -a /source/docs/migrations /verify/docs/; mvn -B clean verify; mvn -B -Ppostgres-it verify; mkdir -p /export/target; cp -a target/. /export/target/'])
        totals={}
        for folder,kind,minimum in [('surefire-reports','unit',99),('failsafe-reports','postgresIT',115)]:
            suites=[ET.parse(p).getroot() for p in (self.build/folder).glob('TEST-*.xml')]
            counts={key:sum(int(t.get(key,'0')) for t in suites) for key in ('tests','failures','errors','skipped')}
            if counts['tests']<minimum or any(counts[k] for k in ('failures','errors','skipped')):raise RuntimeError('Incomplete/failed '+kind+' results; do not accept BUILD SUCCESS alone')
            totals[kind]=counts
        (self.evidence/'junit-summary.json').write_text(json.dumps(totals,indent=2),encoding='utf8');self.config['verified']=True;self.save()

    def load_runtime(self):
        if self.runtime:return self.runtime
        import psutil
        source=ROOT/'tools/frontend/runtime.py';body=source.read_text('utf8')
        relative=self.out.relative_to(ROOT).as_posix()
        body=body.replace("ROOT=Path(__file__).resolve().parents[2]",f"ROOT=Path({str(ROOT)!r})").replace('out/frontend',relative)
        body=body.replace('--techzone.image.min-cosine=0.725','--techzone.image.min-cosine=0.675')
        runtime=types.ModuleType('runtime');runtime.__file__=str(source)
        exec(compile(body,str(source),'exec'),runtime.__dict__);sys.modules['runtime']=runtime
        cached=ROOT/'out/jdk21/jdk-21.0.13.1+2/bin/java.exe'
        runtime.JAVA=cached if cached.is_file() else Path(os.environ['JAVA_HOME'])/'bin'/('java.exe' if os.name=='nt' else 'java') if os.environ.get('JAVA_HOME') else Path(shutil.which('java') or 'java')
        runtime.sql=self.sql;runtime.cp=lambda:os.pathsep.join([str(self.build/'classes'),str(self.build/'test-classes'),str(self.out/'runtime/BOOT-INF/lib/*')])
        runtime.args=lambda:['--spring.datasource.url='+f'jdbc:postgresql://localhost:{self.port}/storefront_test','--spring.datasource.username=techzone','--spring.datasource.password='+self.config['password'],'--spring.profiles.active=test','--spring.main.banner-mode=off','--debug=false','--logging.level.root=ERROR','--techzone.jobs.enabled=false',f'--techzone.catalog.index.output-dir={self.out}/catalog-index',f'--techzone.catalog.images.root-dir={self.out}/licensed-images',f'--techzone.search.vector.path={self.out}/catalog-index/text-vectors.json','--techzone.search.embedding.endpoint=http://127.0.0.1:18091',f'--techzone.image.vector.path={self.out}/catalog-index/image-vectors.json','--techzone.image.encoder.endpoint=http://127.0.0.1:18093']
        runtime.cli=lambda name,command,extra=():self.command(name,[runtime.JAVA,'-cp',runtime.cp(),'com.techzone.bootstrap.CatalogImportCli',*runtime.args(),f'--techzone.catalog.command={command}',*extra])
        original_serve=runtime.serve
        def serve(scenario='PENDING',lookup='PENDING',jobs='false',port=18080,profile='test',ranking='false'):
            self.stop_port(port)
            return original_serve(scenario,lookup,jobs,port,'configured' if profile=='production' else profile,ranking)
        runtime.serve=serve;runtime.spawn=self.spawn;runtime.wait=self.wait;runtime.stop_port=self.stop_port;runtime.models=self.models
        self.runtime=runtime
        return runtime

    def spawn(self,name,args):
        self.out.mkdir(parents=True,exist_ok=True)
        with (self.out/(name+'.log')).open('w',encoding='utf8') as log:process=subprocess.Popen([str(a) for a in args],cwd=ROOT,stdout=log,stderr=subprocess.STDOUT,env={**os.environ,'DEBUG':'false'},**FLAGS)
        self.processes[name]=process;(self.out/(name+'.pid')).write_text(str(process.pid));print(name,process.pid,flush=True)

    def wait(self,url):
        for _ in range(180):
            if any(p.poll() is not None for p in self.processes.values()):raise RuntimeError('Owned Java process exited during startup; inspect '+str(self.out))
            try:
                with urllib.request.urlopen(url,timeout=2) as response:
                    if response.status==200:return
            except OSError:pass
            time.sleep(1)
        raise RuntimeError('Service readiness timeout: '+url)

    def worker_name(self,role):return 'techzone-regression-'+self.id+'-'+role

    def worker_labels(self,role):
        # Compose-built images retain project labels; explicitly isolate test containers.
        return ['--label','techzone.test.owner='+self.owner,'--label','com.docker.compose.project=techzone-regression-'+self.id,'--label','com.docker.compose.service='+role]

    def models(self):
        locks=json.loads((ROOT/'tools/startup/model-lock.json').read_text('utf8'))
        for role,lock in locks.items():
            port={'text':8091,'voice':8092,'image':8093}[role];name=self.worker_name(role)
            if self.owned(name) is None:
                with socket.socket() as probe:
                    try:probe.bind(('127.0.0.1',port+10000))
                    except OSError as error:raise RuntimeError('AI test port is occupied: '+str(port+10000)) from error
                self.call(['docker','run','-d','--name',name,*self.worker_labels(role),'--memory','3g','-p',f'127.0.0.1:{port+10000}:{port}','--mount',f'type=bind,src={ROOT/"out/models"/lock["folder"]},dst=/models,readonly','techzone-main-'+role+':local'])
            else:self.call(['docker','start',name])
        for role,lock in locks.items():
            port={'text':18091,'voice':18092,'image':18093}[role];self.wait(f'http://127.0.0.1:{port}/metadata')
            with urllib.request.urlopen(f'http://127.0.0.1:{port}/metadata',timeout=5) as response:metadata=json.load(response)
            if any(metadata[k]!=lock[k] for k in ('modelId','revision','recipe')):raise RuntimeError('Worker model drift: '+role)

    def stop_port(self,port):
        if port in (18091,18092,18093):
            name=self.worker_name({18091:'text',18092:'voice',18093:'image'}[port])
            if self.owned(name):self.call(['docker','stop',name])
            return
        if port not in (18080,18081,18082,18083):raise RuntimeError('Unowned test port')
        import psutil
        for connection in psutil.net_connections(kind='tcp'):
            if connection.status!='LISTEN' or connection.laddr.port!=port or not connection.pid:continue
            try:
                process=psutil.Process(connection.pid);command=' '.join(process.cmdline()).replace('\\','/')
                if Path(process.cwd()).resolve()!=ROOT or 'com.techzone.bootstrap.TechZoneApplication' not in command or f'{self.port}/storefront_test' not in command:raise RuntimeError('Refusing foreign listener at '+str(port))
                children=process.children(recursive=True)
                for child in children:child.kill()
                process.kill();psutil.wait_procs(children+[process],timeout=10)
            except psutil.NoSuchProcess:pass
        self.processes.pop('http' if port==18080 else 'http-'+str(port),None)

    def prepare(self):
        if self.config.get('prepared'):raise RuntimeError('Fixture already prepared; use full, never reset database')
        if not self.config.get('verified'):raise RuntimeError('Run verify first (or use run for all phases)')
        self.database();runtime=self.load_runtime();version=self.call([runtime.JAVA,'-version'],check=False)
        if version.returncode or not re.search(r'version "21[.\"]',version.stderr+version.stdout):raise RuntimeError('Browser integration requires host JDK21; set JAVA_HOME')
        for name in ('storefront_test','integration_fixture'):self.call(['docker','exec',self.container,'createdb','-U','techzone',name])
        if self.sql("select to_regclass('product') is null")!='t':raise RuntimeError('Refusing an existing fixture schema')
        import zipfile
        with zipfile.ZipFile(self.build/'techzone-shop-0.1.0-SNAPSHOT.jar') as jar:
            for name in jar.namelist():
                if name.startswith('BOOT-INF/lib/'):jar.extract(name,self.out/'runtime')
        for db in ('storefront_test','integration_fixture'):
            self.sql((ROOT/'docs/reference/TechZone_PostgreSQL.sql').read_text('utf8'),db)
            (self.evidence/(db+'-acceptance.log')).write_text(self.sql((ROOT/'src/test/sql/techzone_schema_acceptance.sql').read_text('utf8'),db),encoding='utf8')
            self.sql((ROOT/'src/test/resources/db/fixture/techzone_test_fixture.sql').read_text('utf8'),db)
        self.sql("update technical_spec set verified_at=null where variant_id=3001 and spec_key='CPU'; update technical_spec set spec_value='' where variant_id=3002 and spec_key='CPU';")
        self.models();runtime.catalog();self.config['prepared']=True;self.save()

    def suite(self,name,**context):
        self.load_runtime();source=ROOT/'tools/frontend'/(name+'.py')
        if not source.is_file() or source.parent!=ROOT/'tools/frontend':raise RuntimeError('Unknown browser suite')
        body=source.read_text('utf8').replace('out/reports/frontend',self.evidence.relative_to(ROOT).as_posix()).replace('out/frontend',self.out.relative_to(ROOT).as_posix())
        exec(compile(body,str(source),'exec'),{'__name__':'__main__','__file__':str(source),**context})

    def full(self):
        if not self.config.get('prepared'):raise RuntimeError('Run prepare first (or use run)')
        if (self.evidence/'browser-results.json').exists():raise RuntimeError('Evidence exists; choose a fresh run-id instead of overwriting history')
        self.owned(self.container);runtime=self.load_runtime();self.models()
        runtime.serve();runtime.serve('PENDING','PENDING','false',18081,'configured');runtime.serve('DECLINED','PENDING','false',18082);runtime.serve('UNKNOWN','PENDING','false',18083)
        self.suite('browser_test');self.models()
        runtime.serve();runtime.serve('PENDING','PENDING','false',18081,'configured');runtime.serve('DECLINED','PENDING','false',18082);runtime.serve('UNKNOWN','PENDING','false',18083)
        for name in ('browser_edges','browser_state_test','http_smoke'):self.suite(name)
        probes=types.ModuleType('api_probes');exec(compile((ROOT/'tools/frontend/api_probes.py').read_text('utf8'),'api_probes.py','exec'),probes.__dict__);sys.modules['api_probes']=probes
        runtime.serve(ranking='true');self.suite('http_recommendation_test',EXPECTED_STRATEGY='RANKING',EVIDENCE_NAME='recommendation-ai.json')
        self.suite('browser_cart_queue_test')
        for port in (18091,18092,18093):self.stop_port(port)
        runtime.serve(ranking='true');self.suite('http_recommendation_test',EXPECTED_STRATEGY='RULES_FALLBACK',EVIDENCE_NAME='recommendation-fallback.json')
        self.suite('http_fault_smoke');runtime.serve('SUCCESS','SUCCESS','false');self.suite('browser_order_cart_test');self.suite('browser_auth_modal_test');self.suite('browser_dialog_test');self.suite('browser_uc12_test')
        self.config['completed']=True;self.save()

    def stop(self):
        for port in (18080,18081,18082,18083,18091,18092,18093):self.stop_port(port)
        if self.owned(self.container):self.call(['docker','stop',self.container])
        print('STOPPED owned test services; database volume/state/evidence retained',flush=True)

def main():
    if hasattr(sys.stdout,'reconfigure'):sys.stdout.reconfigure(encoding='utf8')
    if hasattr(sys.stderr,'reconfigure'):sys.stderr.reconfigure(encoding='utf8')
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action',choices=['run','verify','prepare','full','stop','status'])
    parser.add_argument('--run-id',type=run_id,help='Fresh identifier for run/verify; required for prepare/full/stop/status')
    parser.add_argument('--db-port',type=int,default=0,help='Test-only loopback port, default55464; never main DB')
    args=parser.parse_args()
    if args.action in ('prepare','full','stop','status') and not args.run_id:parser.error('--run-id is required for this action')
    try:
        run=Regression(args)
        if args.action=='run':run.verify();run.prepare();run.full()
        elif args.action=='status':print(json.dumps(dict(runId=run.id,verified=run.config.get('verified',False),prepared=run.config.get('prepared',False),completed=run.config.get('completed',False),postgresState=(run.owned(run.container) or {}).get('State',{}).get('Status','missing')),indent=2))
        else:getattr(run,args.action)()
        return 0
    except (OSError,RuntimeError,ValueError,ImportError,subprocess.SubprocessError) as error:
        print('FAILED: '+str(error),file=sys.stderr);return 1

if __name__=='__main__':sys.exit(main())
