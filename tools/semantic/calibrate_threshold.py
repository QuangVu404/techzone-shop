"""DEV-only cosine calibration proxy; never reads held-out retrieval outcomes or alters qrels."""
import argparse,json,statistics,urllib.request
from pathlib import Path
from evaluate_search import metrics


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--queries",type=Path,required=True);p.add_argument("--index",type=Path,required=True)
    p.add_argument("--encoder-url",required=True);p.add_argument("--output",type=Path,required=True)
    a=p.parse_args()
    if a.output.exists():p.error("Choose a new output; preserve previous calibration evidence")
    data=json.loads(a.queries.read_text(encoding="utf-8"));dev=[q for q in data["queries"] if q["split"]=="dev"]
    index=json.loads(a.index.read_text(encoding="utf-8"))["payload"]
    request=urllib.request.Request(a.encoder_url.rstrip("/")+"/encode",json.dumps({"texts":[q["query"] for q in dev],"kind":"query"}).encode(),{"Content-Type":"application/json"})
    response=json.load(urllib.request.urlopen(request,timeout=60))
    if any(response.get(k)!=v for k,v in index["model"].items()):raise ValueError("Encoder differs from index")
    raw=[]
    for q,vector in zip(dev,response["vectors"]):
        scores=sorted([(sum(x*y for x,y in zip(vector,r["vector"])),r["document"]) for r in index["rows"]],key=lambda x:(-x[0],x[1]["variantId"]))
        raw.append(dict(id=q["id"],highestCosine=scores[0][0],highestSku=scores[0][1]["sku"]))
        q["scores"]=scores
    sweep=[]
    for threshold in [.75,.78,.80,.82,.84,.86,.88,.90]:
        positive=[];negative=[]
        for q in dev:
            candidates=[d for score,d in q["scores"] if score>=threshold][:100]
            filters=q["filters"]
            if set(filters)-{"category","ramMin"}:raise ValueError("This frozen DEV protocol supports category/RAM filters only")
            if "category" in filters:candidates=[d for d in candidates if d["category"]==filters["category"]]
            if "ramMin" in filters:
                minimum=float(filters["ramMin"].removesuffix("GB"))
                candidates=[d for d in candidates if float(next((s["value"] for s in d["technicalSpecifications"] if s["key"]=="RAM"),"0"))>=minimum]
            skus=[d["sku"] for d in candidates]
            exact=[r["document"]["sku"] for r in index["rows"] if r["document"]["sku"].lower()==q["query"].lower()]
            skus=exact+[s for s in skus if s not in exact]
            if q["judgments"]:positive.append(metrics(skus,q["judgments"],5)["ndcgAtK"])
            else:negative.append(not skus)
        ndcg=statistics.mean(positive);empty=statistics.mean(negative)
        sweep.append(dict(threshold=threshold,devNdcgAt5=ndcg,devNoMatchAccuracy=empty,objective=(ndcg+empty)/2))
    selected=max(sweep,key=lambda r:(r["objective"],r["threshold"]))
    result=dict(protocol="DEV-only cosine proxy plus exact SKU anchor, not full HTTP RRF; maximize mean of positive-query NDCG@5 and no-match accuracy; ties choose higher threshold",rawDevTopScores=raw,sweep=sweep,selected=selected,model=index["model"],datasetVersion=data["version"])
    a.output.parent.mkdir(parents=True,exist_ok=True);a.output.write_text(json.dumps(result,ensure_ascii=False,indent=2)+"\n",encoding="utf-8")
    print(json.dumps(selected))


if __name__=="__main__":main()
