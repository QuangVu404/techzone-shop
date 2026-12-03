"""Real HTTP/media acceptance and isolated native ASR cancellation proof. No DB writes."""
import argparse
import io
import json
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path
from types import SimpleNamespace
from asr_server import Engine
from evaluate_voice import transcribe, search
from test_media import wav


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--url",default="http://127.0.0.1:18080")
    parser.add_argument("--model-dir",type=Path,default=Path("out/models/faster-whisper-small"))
    parser.add_argument("--audio",type=Path,default=Path("out/voice-evaluation-audio/S07.wav"))
    parser.add_argument("--output",type=Path,required=True)
    args=parser.parse_args();checks=[]

    def check(name,data,expected):
        start=time.perf_counter()
        try:
            value=transcribe(args.url,data);status=200
        except urllib.error.HTTPError as error:
            status=error.code;value=json.loads(error.read())
        if status!=expected:raise AssertionError((name,status,value))
        checks.append(dict(name=name,status=status,latencyMs=(time.perf_counter()-start)*1000,
                           code=value.get("code"),typedInputAvailable=value.get("textInputAvailable")))

    check("empty",b"",422)
    check("disguised wav",b"<html>not audio</html>",415)
    check("corrupt WAV",b"RIFF0000WAVEbroken",422)
    check("silence",wav(1,True),422)
    check("tone without speech",wav(1),422)
    check("duration >30s",wav(30.1),413)
    check("actual bytes >10MiB",b"RIFF0000WAVE"+bytes(10*1024*1024),413)
    request=urllib.request.Request(args.url+"/api/products/search/voice/transcriptions",b"--sample--\r\n",headers={"Content-Type":"multipart/form-data; boundary=sample"})
    try:urllib.request.urlopen(request,timeout=10);raise AssertionError("missing audio accepted")
    except urllib.error.HTTPError as error:
        assert error.code==400;checks.append(dict(name="missing part",status=error.code))
    # Real speech sample, not a fake recognizer. Conversion is only in this evaluation tool.
    import av
    import numpy as np
    with av.open(str(args.audio)) as source:
        resampler=av.AudioResampler(format="fltp",layout="mono",rate=16000)
        samples=[]
        for frame in source.decode(audio=0):
            for output in resampler.resample(frame):samples.append(output.to_ndarray())
        for output in resampler.resample(None):samples.append(output.to_ndarray())
    signal=np.concatenate(samples,axis=1)
    check("PCM WAV real ASR",args.audio.read_bytes(),200)
    for fmt,codec in [("flac","flac"),("ogg","libopus"),("webm","libopus"),("mp3","libmp3lame")]:
        buffer=io.BytesIO()
        with av.open(buffer,"w",format=fmt) as target:
            stream=target.add_stream(codec,rate=16000);stream.layout="mono"
            frame=av.AudioFrame.from_ndarray(signal,format="fltp",layout="mono");frame.sample_rate=16000
            for packet in stream.encode(frame):target.mux(packet)
            for packet in stream.encode():target.mux(packet)
        check(fmt+" real decode/ASR",buffer.getvalue(),200)
    engine=Engine(SimpleNamespace(model_dir=args.model_dir,threads=4,max_seconds=30,timeout_seconds=0.000001))
    pid1=engine.process.pid
    status,body=engine.recognize(args.audio.read_bytes())
    assert status==503 and body["code"]=="ASR_TIMEOUT" and not engine.process.is_alive()
    status,body=engine.recognize(args.audio.read_bytes());pid2=engine.process.pid
    assert status==503 and pid1!=pid2 and not engine.process.is_alive()
    checks.append(dict(name="real native timeout kills process and reloads next request",status=503,firstWorkerPid=pid1,secondWorkerPid=pid2))
    engine.stop()
    args.output.write_text(json.dumps(dict(checks=checks),indent=2),encoding="utf8")
    print("PASS",len(checks),"real HTTP/media/native cancellation checks")


if __name__=="__main__":main()
