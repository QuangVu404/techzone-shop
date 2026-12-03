#!/usr/bin/env python3
"""Check local Markdown files/anchors; optionally check external HTTP links.

Use --root on an extracted source ZIP to also check archive closure.
Network errors are reported separately from broken local links. Development
localhost URLs and example/template addresses are not public-link failures.
"""
import argparse
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
import html
import json
from pathlib import Path
import re
import unicodedata
from urllib.parse import unquote, urlsplit
from urllib.request import Request, urlopen
from urllib.error import HTTPError

EXCLUDE = {'target','out','deliverables','.git','.codex','.agents','__pycache__','node_modules'}


def content(path):
    text = path.read_text(encoding='utf-8-sig')
    return re.sub(r'^\s*(`{3,}|~{3,}).*?^\s*\1\s*$', '', text, flags=re.M | re.S)


def anchors(path):
    counts = Counter(); found = set()
    for heading in re.findall(r'^\s{0,3}#{1,6}\s+(.+?)\s*#*$', content(path), re.M):
        heading = re.sub(r'<[^>]+>', '', html.unescape(heading)).strip().lower()
        slug = unicodedata.normalize('NFC', re.sub(r'[^\w\-\s]', '', heading)).replace(' ', '-')
        index = counts[slug]; counts[slug] += 1
        found.add(slug + (f'-{index}' if index else ''))
    found.update(re.findall(r'(?:id|name)=["\']([^"\']+)["\']', path.read_text(encoding='utf-8-sig')))
    return found


def check(root, external=False):
    paths = sorted(p for p in root.rglob('*.md') if not EXCLUDE.intersection(p.relative_to(root).parts))
    errors=[]; urls=set(); checked=0; anchor_cache={}
    for path in paths:
        text=content(path)
        targets = re.findall(r'!?\[[^\]\n]*\]\(\s*(<[^>]+>|[^\s)]+)(?:\s+["\'][^\n]*?["\'])?\s*\)', text)
        targets += re.findall(r'^\s{0,3}\[[^\]]+\]:\s*(\S+)', text, re.M)
        targets += re.findall(r'<(https?://[^>\s]+)>', text)
        for target in targets:
            target=html.unescape(target.strip('<>'))
            parsed=urlsplit(target)
            if parsed.scheme in ('http','https'):
                urls.add(target); continue
            if parsed.scheme:
                continue
            checked+=1
            local = (path.parent/unquote(parsed.path)).resolve() if parsed.path else path
            if not local.exists():
                errors.append({'file':path.relative_to(root).as_posix(),'target':target,'reason':'MISSING_FILE'}); continue
            if parsed.fragment and local.suffix.lower()=='.md':
                known=anchor_cache.setdefault(local, anchors(local))
                if unquote(parsed.fragment) not in known:
                    errors.append({'file':path.relative_to(root).as_posix(),'target':target,'reason':'MISSING_ANCHOR'})
    result={'markdownFiles':len(paths),'localLinksChecked':checked,'localErrors':errors,'externalURLs':len(urls)}
    if external:
        def request(url):
            host=urlsplit(url).hostname or ''
            if host in ('localhost','127.0.0.1') or host.endswith(('.example','.test')) or 'example.com' in host or '<' in url:
                return {'url':url,'status':'DEVELOPMENT_OR_TEMPLATE'}
            try:
                with urlopen(Request(url,headers={'User-Agent':'TechZone-release-link-audit/1.0'}),timeout=20) as r:
                    return {'url':url,'status':r.status,'resolvedURL':r.url}
            except HTTPError as e:
                return {'url':url,'status':e.code}
            except Exception as e:
                return {'url':url,'status':'UNREACHABLE','reason':type(e).__name__}
        with ThreadPoolExecutor(max_workers=4) as pool:
            result['externalChecks']=list(pool.map(request,sorted(urls)))
    return result


if __name__=='__main__':
    import sys
    if hasattr(sys.stdout,'reconfigure'):sys.stdout.reconfigure(encoding='utf-8')
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--root',type=Path,default=Path('.'))
    p.add_argument('--external',action='store_true')
    p.add_argument('--output',type=Path)
    args=p.parse_args(); result=check(args.root.resolve(),args.external)
    output=json.dumps(result,ensure_ascii=False,indent=2)+'\n'
    if args.output:
        args.output.parent.mkdir(parents=True,exist_ok=True);args.output.write_text(output,encoding='utf-8')
        print(f'Markdown={result["markdownFiles"]}, local links={result["localLinksChecked"]}, local errors={len(result["localErrors"])}, external URLs={result["externalURLs"]}')
        for error in result['localErrors']:print(error)
    else:print(output)
    raise SystemExit(bool(result['localErrors']))
