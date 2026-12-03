"""Local Vietnamese ASR. Audio stays in memory; requests and transcripts are never logged."""
import argparse
import hashlib
import io
import json
import multiprocessing as mp
import queue
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

MODEL = "Systran/faster-whisper-small"
REVISION = "536b0662742c02347bc0e980a01041f333bce120"
RECIPE = "vi-int8-beam5-vad-v1"
MAX_BYTES = 10 * 1024 * 1024


def signature(data):
    if data[:4] == b"RIFF" and data[8:12] == b"WAVE": return "wav"
    if data[:4] == b"fLaC": return "flac"
    if data[:4] == b"OggS": return "ogg"
    if data[:4] == b"\x1aE\xdf\xa3": return "webm"
    if data[:3] == b"ID3" or (len(data) > 1 and data[0] == 255 and data[1] & 0xe0 == 0xe0): return "mp3"
    return None


class MediaError(Exception):
    def __init__(self, code): self.code = code


def decode(data, max_seconds):
    """Decode bounded frames, not container duration metadata. No ffmpeg subprocess or URL input."""
    import av
    import numpy as np
    if not data: raise MediaError("EMPTY_AUDIO")
    if not signature(data): raise MediaError("UNSUPPORTED_MEDIA")
    frames, count = [], 0
    try:
        with av.open(io.BytesIO(data)) as container:
            if not container.streams.audio or container.streams.video: raise MediaError("INVALID_AUDIO")
            resampler = av.AudioResampler(format="s16", layout="mono", rate=16000)
            for frame in container.decode(audio=0):
                for converted in resampler.resample(frame):
                    row = converted.to_ndarray().reshape(-1)
                    count += len(row)
                    if count > int(max_seconds * 16000): raise MediaError("AUDIO_TOO_LONG")
                    frames.append(row)
            for converted in resampler.resample(None):
                row = converted.to_ndarray().reshape(-1)
                count += len(row)
                if count > int(max_seconds * 16000): raise MediaError("AUDIO_TOO_LONG")
                frames.append(row)
    except MediaError: raise
    except Exception: raise MediaError("INVALID_AUDIO") from None
    if count == 0: raise MediaError("EMPTY_AUDIO")
    audio = np.concatenate(frames).astype(np.float32) / 32768.0
    if not np.isfinite(audio).all(): raise MediaError("INVALID_AUDIO")
    if float(np.sqrt(np.mean(audio ** 2))) < 0.0001: raise MediaError("NO_SPEECH")
    return audio, count / 16000


def inference_worker(model_dir, threads, incoming, outgoing):
    """Separate process allows hard cancellation, including decoder or native inference hangs."""
    import av
    import ctranslate2
    import faster_whisper
    import numpy
    import onnxruntime
    from faster_whisper import WhisperModel
    files = {}
    for name in ["model.bin", "config.json", "tokenizer.json", "vocabulary.txt"]:
        with (Path(model_dir) / name).open("rb") as stream:
            files[name] = hashlib.file_digest(stream, "sha256").hexdigest()
    vad = Path(faster_whisper.__file__).parent / "assets/silero_vad_v6.onnx"
    if not vad.exists():
        vad = next((Path(faster_whisper.__file__).parent / "assets").glob("*.onnx"))
    with vad.open("rb") as stream: files["vad"] = hashlib.file_digest(stream, "sha256").hexdigest()
    runtime = dict(fasterWhisper=faster_whisper.__version__, ctranslate2=ctranslate2.__version__,
                   av=av.__version__, numpy=numpy.__version__, onnxruntime=onnxruntime.__version__)
    fingerprint = hashlib.sha256(json.dumps(dict(files=files, runtime=runtime, recipe=RECIPE,
                                                  modelId=MODEL, revision=REVISION), sort_keys=True).encode()).hexdigest()
    metadata = dict(modelId=MODEL, revision=REVISION, recipe=RECIPE, modelFingerprint=fingerprint,
                    runtime=runtime, fileSha256=files, device="cpu", computeType="int8", threads=threads)
    model = WhisperModel(str(model_dir), device="cpu", compute_type="int8", cpu_threads=threads,
                         num_workers=1, local_files_only=True)
    outgoing.put((200, metadata))
    while True:
        data, max_seconds = incoming.get()
        start = time.perf_counter()
        try:
            audio, duration = decode(data, max_seconds)
            segments, _ = model.transcribe(audio, language="vi", task="transcribe", beam_size=5,
                                            temperature=0, vad_filter=True,
                                            condition_on_previous_text=False,
                                            vad_parameters=dict(min_silence_duration_ms=500))
            text = " ".join(segment.text.strip() for segment in segments).strip()
            if not text: raise MediaError("NO_SPEECH")
            outgoing.put((200, dict(metadata, transcript=text, language="vi", durationSeconds=duration,
                                     asrLatencyMs=(time.perf_counter()-start)*1000)))
        except MediaError as error:
            status = 415 if error.code == "UNSUPPORTED_MEDIA" else 413 if error.code == "AUDIO_TOO_LONG" else 422
            outgoing.put((status, dict(code=error.code)))
        except Exception:
            outgoing.put((503, dict(code="ASR_UNAVAILABLE")))


class Engine:
    def __init__(self, args):
        self.args = args
        self.process = None
        self.start()

    def start(self):
        self.incoming, self.outgoing = mp.Queue(1), mp.Queue(1)
        self.process = mp.Process(target=inference_worker, args=(str(self.args.model_dir), self.args.threads,
                                                               self.incoming, self.outgoing), daemon=True)
        self.process.start()
        status, self.metadata = self.outgoing.get(timeout=120)
        if status != 200: raise RuntimeError("ASR startup failed")

    def stop(self):
        if self.process and self.process.is_alive():
            self.process.terminate()
            self.process.join(timeout=5)
        self.incoming.close()
        self.outgoing.close()

    def recognize(self, data):
        if not self.process.is_alive(): self.start()
        self.incoming.put((data, self.args.max_seconds))
        try: return self.outgoing.get(timeout=self.args.timeout_seconds)
        except queue.Empty:
            self.stop()
            # Next request reloads the pinned model. The expired native call is no longer running.
            return 503, dict(code="ASR_TIMEOUT")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--model-dir", type=Path, default=Path("out/models/faster-whisper-small"))
    parser.add_argument("--download-only", action="store_true")
    parser.add_argument("--port", type=int, default=8092)
    parser.add_argument("--threads", type=int, default=4)
    parser.add_argument("--host", default="127.0.0.1", help="Bind address; private container network only")
    parser.add_argument("--max-seconds", type=float, default=30)
    parser.add_argument("--timeout-seconds", type=float, default=45)
    args = parser.parse_args()
    if args.download_only:
        from huggingface_hub import snapshot_download
        snapshot_download(MODEL, revision=REVISION, local_dir=args.model_dir,
                          allow_patterns=["model.bin", "config.json", "tokenizer.json", "vocabulary.txt", "README.md"])
        print(json.dumps(dict(modelId=MODEL, revision=REVISION)))
        return
    if not 0 < args.max_seconds <= 30 or not 0 < args.timeout_seconds <= 120 or args.threads < 1:
        parser.error("Invalid ASR resource limits")
    engine, gate = Engine(args), threading.Lock()

    class Handler(BaseHTTPRequestHandler):
        def log_message(self, *_): pass

        def respond(self, status, body):
            payload = json.dumps(body, ensure_ascii=False, allow_nan=False).encode("utf8")
            self.send_response(status)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(payload)))
            self.end_headers()
            try: self.wfile.write(payload)
            except (BrokenPipeError, ConnectionResetError): pass

        def do_GET(self):
            self.respond(200, engine.metadata) if self.path == "/metadata" else self.respond(404, dict(code="NOT_FOUND"))

        def do_POST(self):
            self.connection.settimeout(10)
            if self.path != "/transcribe":
                self.respond(404, dict(code="NOT_FOUND")); return
            try: length = int(self.headers.get("Content-Length", "0"))
            except ValueError: length = 0
            if not 0 < length <= MAX_BYTES:
                self.respond(413 if length > MAX_BYTES else 422, dict(code="TOO_LARGE" if length > MAX_BYTES else "EMPTY_AUDIO")); return
            if not gate.acquire(blocking=False):
                self.respond(503, dict(code="ASR_BUSY")); return
            try:
                data = self.rfile.read(length)
                if len(data) != length: self.respond(422, dict(code="INVALID_AUDIO")); return
                status, result = engine.recognize(data)
                self.respond(status, result)
            except Exception: self.respond(503, dict(code="ASR_UNAVAILABLE"))
            finally: gate.release()

    server = ThreadingHTTPServer((args.host, args.port), Handler)
    print(json.dumps(dict(ready=True, port=args.port, **engine.metadata)), flush=True)
    try: server.serve_forever()
    finally:
        server.server_close()
        engine.stop()


if __name__ == "__main__":
    mp.freeze_support()
    main()
