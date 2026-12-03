"""Measure the real multipart SD10 endpoint, then ordinary UC01 GET with the same hard filters."""
import argparse
import hashlib
import json
import math
import platform
import re
import statistics
import time
import unicodedata
import urllib.parse
import urllib.request
import uuid
from datetime import datetime, timezone
from pathlib import Path


def normalize(text):
    text=unicodedata.normalize("NFC",text).lower()
    return " ".join("".join(" " if unicodedata.category(char)[0] in "PS" else char for char in text).split())


def distance(left,right):
    row=list(range(len(right)+1))
    for i,a in enumerate(left,1):
        new=[i]
        for j,b in enumerate(right,1):new.append(min(new[-1]+1,row[j]+1,row[j-1]+(a!=b)))
        row=new
    return row[-1]


def edit_counts(reference,actual):
    r,a=normalize(reference),normalize(actual)
    # Vietnamese WER uses whitespace syllable tokens; CER excludes spaces.
    return dict(wordErrors=distance(r.split(),a.split()),referenceWords=len(r.split()),
                characterErrors=distance(r.replace(" ",""),a.replace(" ","")),referenceCharacters=len(r.replace(" ","")))


def get(url):
    with urllib.request.urlopen(url,timeout=60) as response:return json.load(response)


def transcribe(url,data):
    boundary="voice-eval-"+uuid.uuid4().hex
    body=(f'--{boundary}\r\nContent-Disposition: form-data; name="audio"; filename="sample.wav"\r\nContent-Type: audio/wav\r\n\r\n').encode()+data+f'\r\n--{boundary}--\r\n'.encode()
    request=urllib.request.Request(url+"/api/products/search/voice/transcriptions",body,headers={"Content-Type":"multipart/form-data; boundary="+boundary})
    with urllib.request.urlopen(request,timeout=65) as response:return json.load(response)


def search(url,text,filters):
    start=time.perf_counter()
    result=get(url+"/api/products?"+urllib.parse.urlencode(dict(query=text,size=5,**filters)))
    return result,(time.perf_counter()-start)*1000


def latencies(values):
    ordered=sorted(values)
    return dict(medianMs=statistics.median(values),p95Ms=ordered[math.ceil(.95*len(values))-1],minMs=min(values),maxMs=max(values))


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--manifest",type=Path,required=True)
    parser.add_argument("--url",default="http://127.0.0.1:18080")
    parser.add_argument("--asr-url",default="http://127.0.0.1:18092")
    parser.add_argument("--vector-index",type=Path,required=True)
    parser.add_argument("--output",type=Path,required=True)
    args=parser.parse_args()
    source=args.manifest.read_bytes();manifest=json.loads(source)
    index=json.loads(args.vector_index.read_bytes());rows=[]
    metadata=get(args.asr_url+"/metadata")
    # Warm up once using an explicitly excluded synthetic clip. No reference text is sent to ASR.
    transcribe(args.url,Path(manifest["clips"][0]["audio"]).read_bytes())
    for clip in manifest["clips"]:
        data=Path(clip["audio"]).read_bytes()
        if hashlib.sha256(data).hexdigest()!=clip["sha256"]:raise ValueError("Audio changed")
        start=time.perf_counter();response=transcribe(args.url,data);asr_ms=(time.perf_counter()-start)*1000
        actual=response["transcription"];text=actual["transcript"]
        if actual["modelFingerprint"]!=metadata["modelFingerprint"]:raise ValueError("ASR model changed")
        recognized,recognized_ms=search(args.url,text,clip["filters"])
        flow_ms=(time.perf_counter()-start)*1000
        reference,reference_ms=search(args.url,clip["reference"],clip["filters"])
        # This represents explicit confirmation of the returned text; no separate retrieval API exists.
        confirmed,confirmed_ms=search(args.url,text,clip["filters"])
        if confirmed!=recognized:raise ValueError("Confirmed transcript differs from direct identical text")
        if reference["total"] is not None or recognized["total"] is not None:raise ValueError("Hybrid unexpectedly fell back during evaluation")
        r=[p["sku"] for p in reference["items"]];a=[p["sku"] for p in recognized["items"]]
        entities=clip["entities"]
        entity_hits=sum(normalize(entity) in normalize(text) for entity in entities)
        rows.append(dict(id=clip["id"],kind=clip["kind"],reference=clip["reference"],transcript=text,filters=clip["filters"],
                         **edit_counts(clip["reference"],text),entityHits=entity_hits,entityCount=len(entities),
                         asrLatencyMs=asr_ms,referenceSearchLatencyMs=reference_ms,transcriptSearchLatencyMs=recognized_ms,
                         flowLatencyMs=flow_ms,confirmedEqualsDirect=True,referenceSkus=r,asrSkus=a,
                         top1Agreement=(r[:1]==a[:1]),orderedTop5Agreement=r==a,
                         overlapAt5=len(set(r)&set(a))/len(set(r)) if r else (1.0 if not a else 0.0)))
        print(clip["id"],round(asr_ms),text,flush=True)
    groups={}
    for kind in ["human","synthetic"]:
        selected=[row for row in rows if row["kind"]==kind]
        words=sum(r["referenceWords"] for r in selected);chars=sum(r["referenceCharacters"] for r in selected)
        entity_count=sum(r["entityCount"] for r in selected)
        groups[kind]=dict(clips=len(selected),referenceWords=words,referenceCharacters=chars,
                          wer=sum(r["wordErrors"] for r in selected)/words,cer=sum(r["characterErrors"] for r in selected)/chars,
                          entityHits=sum(r["entityHits"] for r in selected),entityCount=entity_count,
                          entityAccuracy=sum(r["entityHits"] for r in selected)/entity_count if entity_count else None,
                          asrLatency=latencies([r["asrLatencyMs"] for r in selected]),flowLatency=latencies([r["flowLatencyMs"] for r in selected]),
                          top1Agreement=sum(r["top1Agreement"] for r in selected)/len(selected),
                          orderedTop5Agreement=sum(r["orderedTop5Agreement"] for r in selected)/len(selected),
                          meanReferenceOverlapAt5=statistics.mean(r["overlapAt5"] for r in selected))
    import psutil
    processor_name=platform.processor()
    if platform.system()=="Windows":
        import winreg
        with winreg.OpenKey(winreg.HKEY_LOCAL_MACHINE,r"HARDWARE\DESCRIPTION\System\CentralProcessor\0") as key:
            processor_name=winreg.QueryValueEx(key,"ProcessorNameString")[0]
    result=dict(version=manifest["version"],measuredAt=datetime.now(timezone.utc).isoformat(),asr=metadata,
                datasetSha256=hashlib.sha256(source).hexdigest(),queryDefinitionSha256=manifest["queryDefinitionSha256"],
                vectorIndexSha256=hashlib.sha256(args.vector_index.read_bytes()).hexdigest(),indexVersion=index.get("indexVersion"),
                machine=dict(os=platform.platform(),processor=processor_name,physicalCores=psutil.cpu_count(logical=False),
                             logicalCores=psutil.cpu_count(),memoryGiB=psutil.virtual_memory().total/1024**3,python=platform.python_version()),
                policy="One measured pass after one excluded synthetic warmup; serial requests, CPU, no reference prompt/hotwords. WER whitespace Vietnamese syllables; NFC lower; punctuation/symbols replaced by spaces; CER excludes spaces. Entity exact normalized contiguous substring. No number/brand synonym repair. Latency excludes human review. Human speech is out-of-domain, entity metrics unavailable. All GETs HYBRID, size5, identical explicit filters, no inferred price/RAM filters.",
                groups=groups,rows=rows)
    args.output.parent.mkdir(parents=True,exist_ok=True)
    args.output.write_text(json.dumps(result,ensure_ascii=False,indent=2),encoding="utf8")


if __name__=="__main__":main()
