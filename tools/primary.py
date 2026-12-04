"""Owned, loopback-only Docker lifecycle for the single TechZone academic demo installation.

Seeds only an isolated DEMO database; uses local simulated payment/email and real AI/JWT.
Python standard library only; all Java/AI dependencies live inside Docker images.
"""
from __future__ import annotations
import argparse, contextlib, hashlib, json, os, secrets, shutil, socket, subprocess, sys, time
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
STATE = ROOT / 'out/demo'
PROJECT = 'techzone-demo'
LABEL = 'techzone.demo.root'
FLAGS = {'creationflags': subprocess.CREATE_NO_WINDOW} if os.name == 'nt' else {}

class Failure(RuntimeError): pass
class Busy(Failure): pass

def sha(path):
    with Path(path).open('rb') as stream: return hashlib.file_digest(stream, 'sha256').hexdigest()

def save(path, value):
    path.parent.mkdir(parents=True, exist_ok=True)
    temp = path.with_suffix(path.suffix + '.new')
    temp.write_text(json.dumps(value, indent=2, ensure_ascii=False) + '\n', encoding='utf8')
    os.chmod(temp, 0o600)
    temp.replace(path)

def environment():
    env = os.environ.copy()
    for key in list(env):
        if key.startswith(('TECHZONE_', 'SPRING_', 'COMPOSE_', 'KEYCLOAK_', 'KC_')):
            del env[key]
    return env

@contextlib.contextmanager
def exclusive():
    STATE.mkdir(parents=True, exist_ok=True)
    with (STATE / 'lifecycle.lock').open('a+b') as lock:
        lock.seek(0); lock.write(b'0'); lock.flush(); lock.seek(0)
        try:
            if os.name == 'nt':
                import msvcrt
                msvcrt.locking(lock.fileno(), msvcrt.LK_NBLCK, 1)
            else:
                import fcntl
                fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except OSError as error: raise Busy('Another start/stop/status operation is active') from error
        try: yield
        finally:
            lock.seek(0)
            if os.name == 'nt': msvcrt.locking(lock.fileno(), msvcrt.LK_UNLCK, 1)
            else: fcntl.flock(lock, fcntl.LOCK_UN)

class Main:
    def __init__(self, args):
        self.args = args
        self.logs = STATE / 'logs'; self.logs.mkdir(parents=True, exist_ok=True)
        self.config_path = STATE / 'settings.json'
        self.settings = json.loads(self.config_path.read_text('utf8')) if self.config_path.exists() else None
        if self.settings and self.settings['root'] != str(ROOT):
            raise Failure('Saved installation belongs to another workspace; do not adopt its database')
        if not shutil.which('docker'): raise Failure('Install Docker with Compose v2 and start its engine')
        self.run(['docker', 'info', '--format', '{{.OSType}}'], 'docker-info')
        self.run(['docker', 'compose', 'version'], 'compose-version')
        if not self.settings:
            if args.action != 'start': raise Failure('Main installation has not been initialized')
            self.settings = dict(root=str(ROOT), http=args.http_port or 8080, auth=args.auth_port or 8081,
                models=str(Path(args.model_root).resolve() if args.model_root else ROOT / 'out/models'),
                postgres_password=secrets.token_hex(32), app_password=secrets.token_hex(32),
                keycloak_password=secrets.token_hex(32), owner_username='techzone-owner', owner_password=secrets.token_urlsafe(32))
            save(self.config_path, self.settings)
        s = self.settings
        if args.http_port and args.http_port != s['http'] or args.auth_port and args.auth_port != s['auth']:
            raise Failure('Ports differ from saved installation; refusing silent configuration change')
        if args.model_root and str(Path(args.model_root).resolve()) != s['models']:
            raise Failure('Model root differs from saved installation')
        if s['http'] == s['auth'] or any(not 1024 <= s[k] <= 65535 for k in ('http', 'auth')):
            raise Failure('HTTP/Auth ports must be distinct and between 1024 and 65535')
        self.models = Path(s['models'])
        variables = dict(TECHZONE_STACK_NAME=PROJECT,TECHZONE_MAIN_ROOT=ROOT.as_posix(), TECHZONE_MAIN_STATE=STATE.as_posix(),
            TECHZONE_MODEL_ROOT=self.models.as_posix(), TECHZONE_HTTP_PORT=s['http'], TECHZONE_AUTH_PORT=s['auth'],
            TECHZONE_UI_URL=f"http://localhost:{s['http']}", TECHZONE_AUTH_URL=f"http://localhost:{s['auth']}",
            TECHZONE_POSTGRES_PASSWORD=s['postgres_password'], TECHZONE_APP_DB_PASSWORD=s['app_password'],
            KEYCLOAK_DB_PASSWORD=s['keycloak_password'], KEYCLOAK_OWNER_USERNAME=s['owner_username'], KEYCLOAK_OWNER_PASSWORD=s['owner_password'])
        envfile = STATE / 'runtime.env'
        envfile.write_text(''.join(f'{k}={v}\n' for k, v in variables.items()), encoding='utf8'); os.chmod(envfile, 0o600)
        self.compose = ['docker', 'compose', '--project-name', PROJECT]
        # Demo does not read production/provider credentials from .env.
        self.compose += ['--env-file', str(envfile), '-f', str(ROOT / 'compose.yaml')]
        self.check_ownership()

    def run(self, args, name, *, body=None, check=True, timeout=1800, capture=False):
        logfile = self.logs / (name + '.log')
        with logfile.open('a', encoding='utf8') as log:
            try:
                result = subprocess.run([str(a) for a in args], input=body, text=True, encoding='utf8', errors='replace',
                    cwd=ROOT, env=environment(), stdout=subprocess.PIPE if capture else log, stderr=log,
                    timeout=timeout, **FLAGS)
            except subprocess.TimeoutExpired as error: raise Failure(f'Timeout; see {logfile}') from error
        if check and result.returncode: raise Failure(f'Command failed ({result.returncode}); see {logfile}')
        return result

    def dc(self, *args, **kwargs): return self.run(self.compose + list(args), kwargs.pop('name', 'compose'), **kwargs)

    def check_ownership(self):
        result = self.run(['docker', 'ps', '-aq', '--filter', 'label=com.docker.compose.project=' + PROJECT], 'ownership', capture=True)
        ids = result.stdout.split()
        if ids:
            rows = json.loads(self.run(['docker', 'inspect', *ids], 'ownership', capture=True).stdout)
            if any(r['Config']['Labels'].get(LABEL) != ROOT.as_posix() for r in rows):
                raise Failure('Compose project name belongs to another installation')
        for volume in (PROJECT+'-postgres-data', PROJECT+'-runtime-data'):
            r = self.run(['docker', 'volume', 'inspect', volume], 'ownership', capture=True, check=False)
            if r.returncode == 0 and (json.loads(r.stdout)[0].get('Labels') or {}).get(LABEL) != ROOT.as_posix():
                raise Failure('Foreign/unlabelled volume: ' + volume)

    def containers(self):
        result = self.dc('ps', '-a', '--format', 'json', name='containers', capture=True)
        raw = result.stdout.strip()
        return json.loads(raw) if raw.startswith('[') else [json.loads(line) for line in raw.splitlines() if line.strip()]

    def wait(self, predicate, label, seconds=300):
        end = time.monotonic() + seconds
        while time.monotonic() < end:
            try:
                value = predicate()
                if value: print(label + ': READY', flush=True); return value
            except (OSError, ValueError, Failure): pass
            time.sleep(2)
        raise Failure(label + ' did not become ready; inspect tools/primary.py status and Docker service logs')

    def url(self, path, auth=False):
        return f"http://localhost:{self.settings['auth' if auth else 'http']}" + path

    def http(self, url):
        with urllib.request.urlopen(url, timeout=5) as response: return json.load(response)

    def sql(self, body):
        return self.dc('exec', '-T', 'postgres', 'psql', '-X', '-v', 'ON_ERROR_STOP=1', '-U', 'techzone_app',
            '-d', 'techzone_demo', '-At', name='database', body=body, capture=True).stdout.strip()

    def schema(self):
        existing = self.sql("select to_regclass('public.app_user') is not null;") == 't'
        journal = STATE / 'schema.json'
        applied = json.loads(journal.read_text('utf8')) if journal.exists() else {}
        if not existing:
            print('Initialize isolated DEMO schema', flush=True)
            self.sql('BEGIN;\n'+(ROOT / 'docs/reference/TechZone_PostgreSQL.sql').read_text('utf8')+"\nUPDATE catalog_environment SET environment='DEMO' WHERE singleton;\nCOMMIT;")
            applied['__schema__'] = sha(ROOT / 'docs/reference/TechZone_PostgreSQL.sql'); save(journal, applied)
        elif not applied:
            raise Failure('Existing database without this installation migration journal; review before adopting it')
        for migration in sorted((ROOT / 'docs/migrations').glob('*.sql')):
            digest = sha(migration)
            if migration.name in applied:
                if applied[migration.name] != digest: raise Failure('Applied migration changed: ' + migration.name)
                continue
            self.sql(migration.read_text('utf8')); applied[migration.name] = digest; save(journal, applied)
        if self.sql('select environment from catalog_environment where singleton;') != 'DEMO':
            raise Failure('Demo launcher refuses a development/production/test database')

    def prepare_models(self):
        locks = json.loads((ROOT / 'tools/startup/model-lock.json').read_text('utf8'))
        for role, lock in locks.items():
            folder = self.models / lock['folder']; folder.mkdir(parents=True, exist_ok=True)
            valid = lambda: all((folder / f).is_file() and sha(folder / f) == digest for f, digest in lock['files'].items())
            if not valid():
                print('Download pinned model: ' + role, flush=True)
                self.run(['docker', 'run', '--rm', '--user', '0:0', '--mount', f'type=bind,src={folder},dst=/models',
                    'techzone-main-' + role + ':local', '--download-only'], 'download-' + role, timeout=3600)
            if not valid(): raise Failure('Model checksum mismatch: ' + role)
            print('Pinned checkpoint: ' + role + ' OK', flush=True)
        return locks

    def build_images(self):
        journal=STATE/'images.json'
        applied=json.loads(journal.read_text('utf8')) if journal.exists() else {}
        changed=[]; signatures={}
        for role in ('app','keycloak','text','voice','image'):
            if role=='app':
                files=[ROOT/'pom.xml',ROOT/'docker/backend.Dockerfile',ROOT/'docker/HttpProbe.java',*sorted((ROOT/'src/main').rglob('*'))]
            elif role=='keycloak':files=[ROOT/'docker/keycloak.Dockerfile']
            else:
                folder={'text':'semantic','voice':'voice','image':'image'}[role]
                files=[ROOT/'docker/workers.Dockerfile',*sorted((ROOT/'tools'/folder).glob('*.py')),ROOT/'tools'/folder/'requirements.txt']
            files=[ROOT/'.dockerignore',*[f for f in files if f.is_file()]]
            signatures[role]=hashlib.sha256(''.join(f.relative_to(ROOT).as_posix()+':'+sha(f)+'\n' for f in files).encode()).hexdigest()
            inspect=self.run(['docker','image','inspect','--format','{{.Id}}','techzone-main-'+role+':local'],'image-check',capture=True,check=False)
            if inspect.returncode or applied.get(role)!={'source':signatures[role],'image':inspect.stdout.strip()}:changed.append(role)
        if changed:
            print('Build Docker images: '+', '.join(changed),flush=True)
            self.dc('build',*changed,name='build',timeout=5400)
            for role in changed:
                image=self.run(['docker','image','inspect','--format','{{.Id}}','techzone-main-'+role+':local'],'image-check',capture=True).stdout.strip()
                applied[role]=dict(source=signatures[role],image=image)
            save(journal,applied)
        else: print('Docker images: CURRENT (no rebuild)',flush=True)

    def metadata(self, role):
        port = {'text':8091, 'voice':8092, 'image':8093}[role]
        script = f"import urllib.request; print(urllib.request.urlopen('http://127.0.0.1:{port}/metadata',timeout=5).read().decode())"
        return json.loads(self.dc('exec', '-T', role, 'python', '-c', script, name='metadata-' + role, capture=True, timeout=15).stdout)

    def audit_source(self):
        source=ROOT/'data/catalog/techzone-crawled-v1-snapshot.json'
        journal=STATE/'source-audit.json'
        signature=dict(source=sha(source),app=json.loads((STATE/'images.json').read_text('utf8'))['app']['source'])
        if journal.exists() and json.loads(journal.read_text('utf8'))==signature:
            print('Technical source audit: CURRENT (no commercial approval)',flush=True);return
        result=self.dc('run','--rm','--no-deps','app','--techzone.catalog.command=quality-report',
            '--techzone.catalog.source-key=TECHZONE_TGDD_V1','--techzone.catalog.source-location=file:/catalog/source/techzone-crawled-v1-snapshot.json',
            name='catalog-quality',capture=True)
        start=result.stdout.find('{\n  "sourceKey"')
        if start<0:raise Failure('Catalog quality report missing; no data promoted')
        report,_=json.JSONDecoder().raw_decode(result.stdout[start:])
        save(STATE/'catalog-quality.json',report);save(journal,signature)
        print(f"Technical source: {report['sourceRecords']} records, {report['eligibleVariantCount']} eligible for review, {report['reviewCount']} REVIEW; commercial approvals=0",flush=True)

    def catalog(self):
        args=['run','--rm','--no-deps','app','--techzone.catalog.command='+self.args.command]
        for prop in self.args.property:
            if not prop.startswith('techzone.catalog.') or '=' not in prop:raise Failure('Only techzone.catalog.* CLI properties are accepted')
            args.append('--'+prop)
        result=self.dc(*args,name='catalog-'+self.args.command,capture=True)
        # CLI output is operator data, not a provider secret. Never print expanded env.
        print(result.stdout,flush=True);return 0

    def start(self):
        owned = {r['Service'] for r in self.containers() if r.get('State') == 'running'}
        for service, key in (('app', 'http'), ('keycloak', 'auth')):
            if service not in owned:
                with socket.socket() as probe:
                    try: probe.bind(('127.0.0.1', self.settings[key]))
                    except OSError as error: raise Failure(f"Port {self.settings[key]} is occupied by a service outside this installation") from error
        realm = json.loads((ROOT / 'docker/realm-template.json').read_text('utf8'))
        client = next(c for c in realm['clients'] if c['clientId'] == 'techzone-storefront')
        origins = [f"http://{host}:{self.settings['http']}" for host in ('localhost', '127.0.0.1')]
        client.update(redirectUris=[origin + '/*' for origin in origins], webOrigins=origins)
        client['attributes']['post.logout.redirect.uris'] = '+'
        realm['users']=[dict(id=f'11111111-1111-4111-8111-{i:012d}',username=f'demo{i}@techzone.invalid',
            email=f'demo{i}@techzone.invalid',emailVerified=True,enabled=True,firstName='Demo',lastName=str(i),
            credentials=[dict(type='password',value='DemoTechZone2026!',temporary=False)]) for i in (1,2)]
        save(STATE / 'realm.json', realm)
        self.build_images()
        locks = self.prepare_models()
        self.dc('up', '-d', 'postgres', name='postgres-start')
        self.wait(lambda: any(r['Service']=='postgres' and r.get('Health')=='healthy' for r in self.containers()), 'PostgreSQL')
        self.schema()
        # Dependencies are already initialized above. Do not recursively recreate the DB
        # (or AI workers later) after readiness was verified in this ordered startup.
        self.dc('up', '--no-deps', '-d', 'keycloak', 'text', 'voice', 'image', 'state-init', name='workers-start')
        self.wait(lambda: any(r['Service']=='state-init' and r.get('State')=='exited' and r.get('ExitCode')==0
            for r in self.containers()), 'Runtime volume initialization')
        self.wait(lambda: self.http(self.url('/realms/techzone/.well-known/openid-configuration', auth=True)), 'Keycloak')
        for role, lock in locks.items():
            metadata = self.wait(lambda: self.metadata(role), role, seconds=600)
            for key in ('modelId', 'revision', 'recipe'):
                if metadata[key] != lock[key]: raise Failure('Unexpected model metadata: ' + role + '/' + key)
            save(STATE / ('metadata-' + role + '.json'), metadata)
        from startup.demo_catalog import prepare, prepare_compatibility
        prepare(self,ROOT,STATE,save,sha)
        prepare_compatibility(self,ROOT,STATE,save,sha)
        from startup.collaborative_demo import prepare as prepare_collaborative
        prepare_collaborative(self,ROOT,STATE,save,sha)
        for role in ('text', 'image'):
            result = self.dc('run', '--rm', '--no-deps', 'app', '--techzone.catalog.command=check-' + role + '-vectors',
                name='check-' + role + '-index', check=False)
            if result.returncode:
                self.dc('run', '--rm', '--no-deps', 'app', '--techzone.catalog.command=build-' + role + '-vectors', name='build-' + role + '-index')
            else: print(role + ' index: CURRENT (reused)', flush=True)
        self.dc('up', '--no-deps', '-d', 'app', name='app-start')
        self.wait(lambda: self.http(self.url('/api/storefront/config')), 'Spring Boot')
        print('Demo login: demo1@techzone.invalid / DemoTechZone2026! (or demo2@techzone.invalid)',flush=True)
        print('Collaborative demo: demo-cf@techzone.invalid / DemoTechZone2026!',flush=True)
        return self.status()

    def status(self):
        rows = self.containers()
        services = {r['Service']: dict(state=r.get('State'), health=r.get('Health')) for r in rows}
        if services and all(row['state']!='running' for row in services.values()):
            save(STATE/'status.json',dict(status='STOPPED',services=services,url=self.url('/')))
            print('STOPPED — owned demo installation; persistent data retained',flush=True);return 0
        failed = any(services.get(k, {}).get('state') != 'running' or services.get(k, {}).get('health') == 'unhealthy'
            for k in ('postgres', 'keycloak', 'text', 'voice', 'image', 'app'))
        try:
            self.http(self.url('/realms/techzone/.well-known/openid-configuration', auth=True))
            for role in ('text','voice','image'): self.metadata(role)
            config = self.http(self.url('/api/storefront/config'))
            if config['testMode'] or config['authenticationMode'] != 'jwt' or config['deploymentMode'] != 'demo':
                raise Failure('Application is not the demo JWT runtime')
            ready = self.http(self.url('/api/storefront/readiness'))
        except (OSError, ValueError, Failure): ready = dict(status='FAILED', missing=['SERVICE_UNAVAILABLE']); failed = True
        result = dict(status='FAILED' if failed else ready['status'], services=services, readiness=ready, url=self.url('/'))
        save(STATE / 'status.json', result)
        print(json.dumps(result, indent=2), flush=True)
        print('Storefront: ' + self.url('/') + '\nIdentity: ' + self.url('/admin/', auth=True), flush=True)
        print('Private operator credentials: out/demo/settings.json (never commit/share)', flush=True)
        return 1 if failed else (0 if ready['status'] == 'READY' else 2)

    def stop(self):
        self.dc('stop', name='stop')
        print('STOPPED owned TechZone demo containers; databases, accounts and models retained', flush=True)
        return 0

    def doctor(self):
        return self.status()

    def inbox(self):
        result=self.dc('exec','-T','app','sh','-c',
            'find /data/notification-inbox -type f -name "order-*.txt" -exec cat {} \\;',name='inbox',capture=True)
        print(result.stdout or 'Demo inbox is empty; complete a checkout first.',flush=True)
        return 0

def main():
    if hasattr(sys.stdout,'reconfigure'):sys.stdout.reconfigure(encoding='utf8')
    if hasattr(sys.stderr,'reconfigure'):sys.stderr.reconfigure(encoding='utf8')
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('action', choices=['start', 'stop', 'status','catalog','configure','doctor','inbox'], nargs='?', default='start')
    parser.add_argument('--http-port', type=int, default=0)
    parser.add_argument('--auth-port', type=int, default=0)
    parser.add_argument('--model-root', default='')
    parser.add_argument('--command',choices=['preview','quality-report','import','approve-commerce','verify-spec','import-licensed-images','refresh-index','build-text-vectors','build-image-vectors','check-text-vectors','check-image-vectors'],default='quality-report')
    parser.add_argument('--property',action='append',default=[])
    parser.add_argument('--report',default='',help='doctor: readiness check (same as status); no provider credentials required')
    args = parser.parse_args()
    try:
        with exclusive():
            if args.action=='configure':
                print('DEMO uses generated local database/IdP configuration. No .env/provider account required. Run start.',flush=True)
                return 0
            instance = Main(args)
            return getattr(instance, args.action)()
    except Busy as error:
        print('FAILED: '+str(error),file=sys.stderr);return 1
    except (Failure, OSError, ValueError) as error:
        STATE.mkdir(parents=True, exist_ok=True)
        if args.action not in ('configure','doctor'):save(STATE / 'status.json', dict(status='FAILED', error=str(error)))
        print('FAILED: ' + str(error), file=sys.stderr); return 1

if __name__ == '__main__': sys.exit(main())
