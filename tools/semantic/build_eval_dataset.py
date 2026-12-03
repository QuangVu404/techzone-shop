"""Freeze agent-curated Vietnamese judgments from source-declared catalog facts, before retrieval measurement."""
import argparse, hashlib, json
from pathlib import Path


def fingerprint(rows):
    projection=[{k:r[k] for k in ["sku","productName","brand","category","technicalSpecifications","dataSources"]} for r in rows]
    return hashlib.sha256(json.dumps(sorted(projection,key=lambda r:r["sku"]),ensure_ascii=False,sort_keys=True,separators=(",",":")).encode()).hexdigest()


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--manifest",type=Path,required=True);p.add_argument("--output",type=Path,required=True)
    a=p.parse_args()
    if a.output.exists():p.error("Judgments already exist; use a new version instead of silently relabelling")
    rows=[json.loads(l) for l in a.manifest.read_text(encoding="utf-8").splitlines()]
    def spec(r,k):return next((str(s["value"]) for s in r["technicalSpecifications"] if s["key"]==k),"")
    def num(r,k):
        try:return float(spec(r,k))
        except ValueError:return 0
    def cat(r,c):return r["category"]==c
    def brand(r,b):return r["brand"].lower()==b.lower()
    def name(r,s):return s.lower() in r["productName"].lower()
    def only(c):return lambda r:2 if cat(r,c) else 0
    def none(r):return 0
    definitions=[
        ("DEV01","brand","laptop Acer",{},lambda r:2 if cat(r,"Computer") and brand(r,"Acer") else 0,"Computer + Acer"),
        ("DEV02","synonym","màn hình máy tính",{},only("Peripheral"),"All current Peripheral records are source monitors"),
        ("DEV03","exact_sku","TZ-TA-CMP-017D6F1605",{},lambda r:3 if r["sku"]=="TZ-TA-CMP-017D6F1605" else 0,"Exact SKU"),
        ("DEV04","no_match","điện thoại Samsung",{},none,"No Samsung smartphone in this snapshot"),
        ("DEV05","no_match","tủ lạnh giữ thực phẩm",{},none,"No refrigerators in catalog"),
        ("DEV06","hard_filters","điện thoại nhiều bộ nhớ",{"category":"Smartphone","ramMin":"8GB"},lambda r:2 if cat(r,"Smartphone") and num(r,"RAM")>=8 else 0,"Smartphone, source RAM >= 8 GB"),
        ("T01","exact_sku","TZ-TA-PHO-19686C546E",{},lambda r:3 if r["sku"]=="TZ-TA-PHO-19686C546E" else 0,"Exact SKU"),
        ("T02","exact_sku","TZ-TA-PER-1248B02490",{},lambda r:3 if r["sku"]=="TZ-TA-PER-1248B02490" else 0,"Exact SKU"),
        ("T03","model","Acer Chromebook 14",{},lambda r:3 if name(r,"Acer Chromebook 14") else 0,"Source model name contains Acer Chromebook 14"),
        ("T04","model","Dell Inspiron 5378",{},lambda r:3 if name(r,"Dell Inspiron 5378") else 0,"Source model name contains Dell Inspiron 5378"),
        ("T05","brand_specs","laptop Asus RAM 16GB",{"category":"Computer","brand":"Asus","ramMin":"16GB"},lambda r:2 if cat(r,"Computer") and brand(r,"Asus") and num(r,"RAM")>=16 else 0,"Computer + Asus + RAM >=16"),
        ("T06","brand_specs","màn hình LG độ phân giải 4K",{"category":"Peripheral","brand":"LG","spec":"DISPLAY_RESOLUTION=3840x2160"},lambda r:2 if cat(r,"Peripheral") and brand(r,"LG") and spec(r,"DISPLAY_RESOLUTION")=="3840x2160" else 0,"LG monitor with explicit 3840x2160 source resolution"),
        ("T07","brand_specs","máy tính dùng Intel Core i7",{"category":"Computer"},lambda r:2 if cat(r,"Computer") and "core i7" in spec(r,"CPU").lower() else 0,"Explicit CPU text includes Core i7"),
        ("T08","brand_specs","điện thoại Asus",{"category":"Smartphone","brand":"Asus"},lambda r:2 if cat(r,"Smartphone") and brand(r,"Asus") else 0,"Smartphone + Asus"),
        ("T09","usage","laptop có card đồ họa rời để chơi game",{},lambda r:(3 if num(r,"RAM")>=16 else 2) if cat(r,"Computer") and spec(r,"GPU_TYPE")=="Dedicated" else 0,"Proxy judgment: dedicated source GPU, RAM>=16 gets higher grade; not a verified gaming benchmark"),
        ("T10","usage","máy tính lập trình đa nhiệm RAM 16GB",{},lambda r:2 if cat(r,"Computer") and num(r,"RAM")>=16 else 0,"Proxy judgment: Computer and source RAM>=16; no claim of independently verified suitability"),
        ("T11","usage","màn hình rộng để mở nhiều cửa sổ cùng lúc",{},lambda r:2 if cat(r,"Peripheral") and spec(r,"ASPECT_RATIO") in ("21:9","32:9") else 0,"Wide source aspect ratio 21:9 or 32:9"),
        ("T12","usage","laptop nhỏ gọn màn hình 14 inch trở xuống",{},lambda r:2 if cat(r,"Computer") and 0<num(r,"DISPLAY_SIZE")<=14 else 0,"Source display size <=14; not an inferred weight claim"),
        ("T13","usage","điện thoại kết nối mạng 5G",{},lambda r:2 if cat(r,"Smartphone") and (name(r,"5G") or spec(r,"CELLULAR")=="5G") else 0,"Source name or explicit cellular field says 5G"),
        ("T14","usage","màn hình chơi game tần số quét từ 144Hz",{},lambda r:2 if cat(r,"Peripheral") and num(r,"REFRESH_RATE")>=144 else 0,"Explicit source refresh rate >=144Hz"),
        ("T15","synonym","thiết bị di động để gọi điện",{},only("Smartphone"),"Smartphone category"),
        ("T16","synonym","máy vi tính xách tay",{},only("Computer"),"Current Computer source records are laptops"),
        ("T17","synonym","thiết bị hiển thị cho máy tính để bàn",{},only("Peripheral"),"Current Peripheral source records are monitors"),
        ("T18","synonym","màn hình có cổng USB C",{},lambda r:2 if cat(r,"Peripheral") and "usb-c" in spec(r,"PORTS").lower() else 0,"Explicit source USB-C port"),
        ("T19","hard_filters","máy tính RAM lớn và ổ lưu trữ từ một terabyte",{"category":"Computer","ramMin":"16GB","storageMin":"1TB"},lambda r:2 if cat(r,"Computer") and num(r,"RAM")>=16 and num(r,"STORAGE")>=1000 else 0,"Computer + RAM>=16 + storage>=1000 decimal GB"),
        ("T20","no_match","máy tính còn hàng",{"inStock":"true"},none,"This demo import creates no inventory"),
        ("T21","no_match","điện thoại Samsung Galaxy",{"brand":"Samsung"},none,"Brand absent from current snapshot"),
        ("T22","no_match","máy giặt lồng ngang",{},none,"No washing machines"),
        ("T23","no_match","bàn phím cơ RGB",{},none,"No keyboard in this source snapshot"),
        ("T24","no_match","laptop giá không đồng",{"maxPrice":"0"},none,"No variant meets this explicit price hard filter"),
    ]
    queries=[]
    for ident,kind,text,filters,judge,basis in definitions:
        gold={r["sku"]:judge(r) for r in rows if judge(r)>0}
        if kind!="no_match" and not gold:raise ValueError(f"No positive judgments for {ident}")
        queries.append(dict(id=ident,split="dev" if ident.startswith("DEV") else "test",category=kind,query=text,filters=filters,judgments=gold,basis=basis))
    result=dict(version="UC01_TEXT_V1",language="vi",catalogFingerprint=fingerprint(rows),sourceRecordsInManifest=len(rows),
                annotation="Agent-curated deterministic criteria frozen before measurements; source-declared facts, no independent human adjudication or technical verification",queries=queries)
    a.output.parent.mkdir(parents=True,exist_ok=True)
    a.output.write_text(json.dumps(result,ensure_ascii=False,indent=2)+"\n",encoding="utf-8")
    print(json.dumps({"queries":len(queries),"test":sum(q["split"]=="test" for q in queries),"catalogFingerprint":result["catalogFingerprint"]}))


if __name__=="__main__":main()
