"""Acquire pinned licensed human clips and generate distinctly labelled local Vietnamese TTS."""
import argparse
import csv
import hashlib
import io
import json
import tarfile
import urllib.request
import wave
from pathlib import Path

FLEURS = "70bb2e84b976b7e960aa89f1c648e09c59f894dd"
PIPER = "5ec43b186ef915a195d3ddbcfd9916e76c503c3f"
ROOT = Path(__file__).resolve().parents[2]


def get(url, path):
    if not path.exists():
        path.parent.mkdir(parents=True, exist_ok=True)
        with urllib.request.urlopen(url, timeout=90) as response, path.open("wb") as output:
            while chunk := response.read(1024*1024): output.write(chunk)
    return path


def sha(path):
    with path.open("rb") as stream: return hashlib.file_digest(stream,"sha256").hexdigest()


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out",type=Path,default=Path("out/voice-evaluation-audio"))
    args=parser.parse_args(); args.out.mkdir(parents=True,exist_ok=True)
    labels=json.loads((ROOT/"docs/evaluation/uc01-voice-queries-v1.json").read_text(encoding="utf8"))
    voice_dir=ROOT/"out/models/piper-vi-vais1000"; voice_dir.mkdir(parents=True,exist_ok=True)
    base=f"https://huggingface.co/rhasspy/piper-voices/resolve/{PIPER}/vi/vi_VN/vais1000/medium/"
    for name in ["vi_VN-vais1000-medium.onnx","vi_VN-vais1000-medium.onnx.json","MODEL_CARD"]: get(base+name,voice_dir/name)
    from piper import PiperVoice, SynthesisConfig
    import numpy as np
    # A recorded seed is supplied for the stochastic ONNX synthesis graph.
    import onnxruntime as ort
    ort.set_seed(20261125);np.random.seed(20261125)
    voice=PiperVoice.load(str(voice_dir/"vi_VN-vais1000-medium.onnx"))
    clips=[]
    for query in labels["synthetic"]:
        path=args.out/(query["id"]+".wav")
        if not path.exists():
            with wave.open(str(path),"wb") as output:
                voice.synthesize_wav(query["reference"],output,syn_config=SynthesisConfig(noise_scale=0.5,noise_w_scale=0.333))
        clips.append(dict(query,kind="synthetic",audio=path.as_posix(),sha256=sha(path),source="Piper vi_VN-vais1000-medium",
                          sourceRevision=PIPER,license="Dataset and hifi_tts_92 base: CC-BY-4.0; evaluation use; no voice-weight redistribution"))
    manifest=get(f"https://huggingface.co/datasets/google/fleurs/resolve/{FLEURS}/data/vi_vn/test.tsv",args.out/"fleurs-test.tsv")
    rows={row[1]:row for row in csv.reader(io.StringIO(manifest.read_text(encoding="utf8")),delimiter="\t")}
    selected=args.out/"human-selection.json"
    if selected.exists():
        humans=json.loads(selected.read_text(encoding="utf8"))
        for human in humans:
            if sha(Path(human["audio"]))!=human["sha256"]:raise ValueError("Human audio hash mismatch")
    else:
        humans=[];sentence_ids=set()
        url=f"https://huggingface.co/datasets/google/fleurs/resolve/{FLEURS}/data/vi_vn/audio/test.tar.gz"
        with urllib.request.urlopen(url,timeout=90) as response, tarfile.open(fileobj=response,mode="r|gz") as archive:
            for member in archive:
                row=rows.get(Path(member.name).name)
                if not row or row[0] in sentence_ids or int(row[5])/16000>15:continue
                if not member.isfile() or member.size>2*1024*1024:continue
                path=args.out/("H%02d.wav"%(len(humans)+1))
                path.write_bytes(archive.extractfile(member).read())
                sentence_ids.add(row[0])
                humans.append(dict(id=path.stem,kind="human",reference=row[2],entities=[],filters={},audio=path.as_posix(),
                                   sha256=sha(path),source="Google FLEURS vi_vn test",sourceRevision=FLEURS,
                                   sourceFile=row[1],sentenceId=row[0],speakerGender=row[6],license="CC-BY-4.0"))
                if len(humans)==3:break
        if len(humans)!=3:raise ValueError("Not enough licensed human clips")
        selected.write_text(json.dumps(humans,ensure_ascii=False,indent=2),encoding="utf8")
    clips+=humans
    import av
    for clip in clips:
        with av.open(clip["audio"]) as audio:
            clip["durationSeconds"]=sum(frame.samples/frame.sample_rate for frame in audio.decode(audio=0))
    metadata=dict(version=labels["version"],queryDefinitionSha256=sha(ROOT/"docs/evaluation/uc01-voice-queries-v1.json"),
                  attribution="FLEURS: Google et al., CC-BY-4.0, read speech. Piper: Michael Hansen/Rhasspy; VAIS-1000; Hi-Fi TTS reader92 Cori Samuel (CC-BY-4.0).",
                  piperVersion=__import__("importlib.metadata",fromlist=["version"]).version("piper-tts"),
                  piperRevision=PIPER,piperModelSha256=sha(voice_dir/"vi_VN-vais1000-medium.onnx"),seed=20261125,clips=clips)
    (args.out/"manifest.json").write_text(json.dumps(metadata,ensure_ascii=False,indent=2),encoding="utf8")
    print(json.dumps(dict(clips=len(clips),manifest=str(args.out/"manifest.json"))))


if __name__=="__main__": main()
