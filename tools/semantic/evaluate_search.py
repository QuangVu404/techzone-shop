"""Measure real GET /api/products across three independently configured local application instances."""
import argparse,hashlib,json,math,platform,random,statistics,time,urllib.parse,urllib.request
from datetime import datetime,timezone
from pathlib import Path
from build_eval_dataset import fingerprint


def metrics(skus,gold,k):
    relevant={s for s,g in gold.items() if g>0}
    hit=sum(s in relevant for s in skus[:k]);grades=[gold.get(s,0) for s in skus[:k]]
    dcg=sum((2**g-1)/math.log2(i+2) for i,g in enumerate(grades))
    ideal=sum((2**g-1)/math.log2(i+2) for i,g in enumerate(sorted(gold.values(),reverse=True)[:k]))
    first=next((i+1 for i,s in enumerate(skus) if s in relevant),None)
    return dict(precisionAtK=hit/k,recallAtK=hit/len(relevant) if relevant else None,
                mrr=1/first if first else 0,ndcgAtK=dcg/ideal if ideal else None)


def percentile(values,p):
    ordered=sorted(values);return ordered[max(0,math.ceil(len(ordered)*p)-1)]


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--queries",type=Path,required=True);p.add_argument("--manifest",type=Path,required=True)
    p.add_argument("--keyword-url",required=True);p.add_argument("--semantic-url",required=True);p.add_argument("--hybrid-url",required=True)
    p.add_argument("--output",type=Path,required=True);p.add_argument("--k",type=int,default=5);p.add_argument("--repeats",type=int,default=3)
    p.add_argument("--split",choices=["all","dev","test"],default="all")
    p.add_argument("--candidate-limit",type=int,default=100)
    p.add_argument("--vector-index",type=Path,required=True);p.add_argument("--encoder-url",required=True)
    p.add_argument("--min-cosine",type=float,default=.82)
    a=p.parse_args();dataset=json.loads(a.queries.read_text(encoding="utf-8"))
    manifest=[json.loads(l) for l in a.manifest.read_text(encoding="utf-8").splitlines()]
    if fingerprint(manifest)!=dataset["catalogFingerprint"]:raise ValueError("Judgments and current catalog differ")
    corpus={r["sku"] for r in manifest}
    if any(not set(q["judgments"])<=corpus for q in dataset["queries"]):raise ValueError("Unknown judged SKU")
    urls={"KEYWORD":a.keyword_url,"SEMANTIC":a.semantic_url,"HYBRID":a.hybrid_url}
    index_bytes=a.vector_index.read_bytes();index=json.loads(index_bytes)
    with urllib.request.urlopen(a.encoder_url.rstrip("/")+"/metadata",timeout=10) as response:encoder=json.load(response)
    if any(encoder.get(k)!=v for k,v in index["payload"]["model"].items()):raise ValueError("Live encoder and vector index model differ")
    observations=[];rng=random.Random(20261125)
    for q in dataset["queries"]:
        if a.split!="all" and a.split!=q["split"]:continue
        modes=list(urls);rng.shuffle(modes)
        for mode in modes:
            samples=[];result=None;reference=None
            for repetition in range(a.repeats+1):
                params={"query":q["query"],"size":str(a.k),**q["filters"]}
                url=urls[mode].rstrip("/")+"/api/products?"+urllib.parse.urlencode(params)
                started=time.perf_counter_ns()
                with urllib.request.urlopen(url,timeout=20) as response:result=json.load(response)
                elapsed=(time.perf_counter_ns()-started)/1_000_000
                skus=[v["sku"] for v in result["items"]]
                if len(set(skus))!=len(skus):raise ValueError("Duplicate SKU in page")
                if mode!="KEYWORD" and result["total"] is not None:raise RuntimeError("Unexpected keyword fallback invalidates semantic measurement")
                if repetition==0:cold=elapsed;reference=skus
                else:
                    if skus!=reference:raise ValueError("Unstable ranking across repeated requests")
                    samples.append(elapsed)
            ranking=[]
            for page in range(max(1,math.ceil(2*a.candidate_limit/100))):
                params={"query":q["query"],"size":"100","page":str(page),**q["filters"]}
                with urllib.request.urlopen(urls[mode].rstrip("/")+"/api/products?"+urllib.parse.urlencode(params),timeout=20) as response:
                    ranked=json.load(response)
                if mode!="KEYWORD" and ranked["total"] is not None:raise RuntimeError("Fallback while reading full ranking")
                ranking.extend(v["sku"] for v in ranked["items"])
                if len(ranked["items"])<100:break
            if len(ranking)!=len(set(ranking)) or ranking[:a.k]!=reference:raise ValueError("Inconsistent full ranking and measured page")
            observations.append(dict(queryId=q["id"],split=q["split"],category=q["category"],mode=mode,skus=reference,rankedSkus=ranking,
                                     metrics=metrics(ranking,q["judgments"],a.k),positiveJudgments=len(q["judgments"]),
                                     coldLatencyMs=cold,latencyMs=samples,total=result["total"]))
            print(q["id"],mode,round(statistics.mean(samples),2),flush=True)
    summaries={}
    for split in ["dev","test"]:
        summaries[split]={}
        for mode in urls:
            rows=[r for r in observations if r["split"]==split and r["mode"]==mode]
            if not rows:continue
            positive=[r for r in rows if r["positiveJudgments"]];negative=[r for r in rows if not r["positiveJudgments"]]
            timings=[t for r in rows for t in r["latencyMs"]]
            values={key:statistics.mean(r["metrics"][key] for r in positive) for key in ["precisionAtK","recallAtK","mrr","ndcgAtK"]}
            summaries[split][mode]={**values,"positiveQueries":len(positive),"noMatchQueries":len(negative),
                                   "noMatchAccuracy":sum(not r["skus"] for r in negative)/len(negative) if negative else None,
                                   "latencyMeanMs":statistics.mean(timings),"latencyP50Ms":percentile(timings,.50),"latencyP95Ms":percentile(timings,.95)}
    if a.vector_index.read_bytes()!=index_bytes:raise ValueError("Index changed during measurement")
    output=dict(measuredAt=datetime.now(timezone.utc).isoformat(),datasetVersion=dataset["version"],queriesSha256=hashlib.sha256(a.queries.read_bytes()).hexdigest(),
                manifestSha256=hashlib.sha256(a.manifest.read_bytes()).hexdigest(),catalogFingerprint=dataset["catalogFingerprint"],k=a.k,warmRepeats=a.repeats,
                latencyScope="Real HTTP end-to-end; initial request per query/mode recorded separately, warm requests averaged; no query embedding cache",
                metricsPolicy="Macro mean over positive-judgment queries; precision denominator K; zero-positive queries scored separately by noMatchAccuracy; MRR uses complete returned candidate ranking read in separate untimed pages (at most 2*candidateLimit)",
                candidateLimit=a.candidate_limit,
                model=encoder,indexVersion=index["contentSha256"],indexFileSha256=hashlib.sha256(index_bytes).hexdigest(),
                catalogSnapshot=index["payload"]["catalogSnapshot"],minCosine=a.min_cosine,rrfK=60,debugLogging=False,
                host=dict(platform=platform.platform(),processor=platform.processor(),python=platform.python_version()),urls=urls,summary=summaries,observations=observations)
    a.output.parent.mkdir(parents=True,exist_ok=True);a.output.write_text(json.dumps(output,ensure_ascii=False,indent=2)+"\n",encoding="utf-8")
    print(json.dumps(summaries,indent=2))


if __name__=="__main__":main()
