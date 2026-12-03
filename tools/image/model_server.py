"""Loopback SigLIP image encoder. No URL fetching, query image files or request logging."""
import argparse
import hashlib
import io
import json
import multiprocessing as mp
import queue
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

MODEL="google/siglip-base-patch16-224"
REVISION="7fd15f0689c79d79e38b1c2e2e2370a7bf2761ed"
RECIPE="siglip-exif-white-rgb-bicubic224-l2-v1"
MAX_BYTES=8*1024*1024
MAX_PIXELS=20_000_000


class MediaError(Exception):
    def __init__(self,status,code):self.status=status;self.code=code


def pixels(data):
    from PIL import Image,ImageOps,UnidentifiedImageError
    if not data:raise MediaError(422,"EMPTY_IMAGE")
    try:
        with Image.open(io.BytesIO(data)) as source:
            if source.format not in {"PNG","JPEG"} or getattr(source,"n_frames",1)!=1:raise MediaError(415,"UNSUPPORTED_MEDIA")
            if not 0<source.width*source.height<=MAX_PIXELS:raise MediaError(413,"TOO_MANY_PIXELS")
            source.load()
            oriented=ImageOps.exif_transpose(source).convert("RGBA")
            background=Image.new("RGBA",oriented.size,"white");background.alpha_composite(oriented)
            rgb=background.convert("RGB")
            # Only pixels enter preprocessing; metadata is not forwarded to the model.
            return Image.frombytes("RGB",rgb.size,rgb.tobytes())
    except MediaError:raise
    except Image.DecompressionBombError:raise MediaError(413,"TOO_MANY_PIXELS") from None
    except Exception:raise MediaError(422,"INVALID_IMAGE") from None


def worker(model_dir,threads,incoming,outgoing):
    import torch,transformers,PIL
    from transformers import SiglipModel,SiglipImageProcessor
    torch.set_num_threads(threads);torch.set_num_interop_threads(1)
    model=SiglipModel.from_pretrained(model_dir,local_files_only=True,trust_remote_code=False,use_safetensors=True).eval()
    processor=SiglipImageProcessor.from_pretrained(model_dir,local_files_only=True)
    hashes={}
    for name in ["config.json","preprocessor_config.json","model.safetensors"]:
        with (Path(model_dir)/name).open("rb") as stream:hashes[name]=hashlib.file_digest(stream,"sha256").hexdigest()
    runtime=dict(torch=torch.__version__,transformers=transformers.__version__,pillow=PIL.__version__)
    fingerprint=hashlib.sha256(json.dumps(dict(modelId=MODEL,revision=REVISION,recipe=RECIPE,files=hashes,runtime=runtime),sort_keys=True).encode()).hexdigest()
    metadata=dict(modelId=MODEL,revision=REVISION,recipe=RECIPE,modelFingerprint=fingerprint,dimensions=768,runtime=runtime,
                  fileSha256=hashes,device="cpu",threads=threads)
    def encode(image):
        with torch.inference_mode():
            features=model.get_image_features(**processor(images=image,return_tensors="pt"))
            return torch.nn.functional.normalize(features,p=2,dim=1)[0].tolist()
    from PIL import Image
    encode(Image.new("RGB",(224,224),"white"))
    outgoing.put((200,metadata))
    while True:
        data=incoming.get()
        try:outgoing.put((200,dict(metadata,vector=encode(pixels(data)))))
        except MediaError as error:outgoing.put((error.status,dict(code=error.code)))
        except Exception:outgoing.put((503,dict(code="ENCODER_UNAVAILABLE")))


class Engine:
    def __init__(self,args):self.args=args;self.process=None;self.start()
    def start(self):
        self.incoming,self.outgoing=mp.Queue(1),mp.Queue(1)
        self.process=mp.Process(target=worker,args=(str(self.args.model_dir),self.args.threads,self.incoming,self.outgoing),daemon=True)
        self.process.start();status,self.metadata=self.outgoing.get(timeout=120)
        if status!=200:raise RuntimeError("Image encoder initialization failed")
    def stop(self):
        if self.process and self.process.is_alive():self.process.terminate();self.process.join(timeout=5)
        self.incoming.close();self.outgoing.close()
    def encode(self,data):
        if not self.process.is_alive():self.start()
        self.incoming.put(data)
        try:return self.outgoing.get(timeout=self.args.timeout_seconds)
        except queue.Empty:self.stop();return 503,dict(code="ENCODER_TIMEOUT")


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--model-dir",type=Path,default=Path("out/models/siglip-base-patch16-224"))
    parser.add_argument("--download-only",action="store_true")
    parser.add_argument("--port",type=int,default=8093)
    parser.add_argument("--threads",type=int,default=4)
    parser.add_argument("--host",default="127.0.0.1",help="Bind address; private container network only")
    parser.add_argument("--timeout-seconds",type=float,default=15)
    args=parser.parse_args()
    if args.download_only:
        from huggingface_hub import snapshot_download
        snapshot_download(MODEL,revision=REVISION,local_dir=args.model_dir,
                          allow_patterns=["model.safetensors","config.json","preprocessor_config.json","README.md"])
        print(json.dumps(dict(modelId=MODEL,revision=REVISION)));return
    if args.threads<1 or not 0<args.timeout_seconds<=60:parser.error("Invalid resource limits")
    engine=Engine(args);gate=threading.Lock()
    class Handler(BaseHTTPRequestHandler):
        def log_message(self,*_):pass
        def respond(self,status,value):
            body=json.dumps(value,allow_nan=False).encode()
            self.send_response(status);self.send_header("Content-Type","application/json");self.send_header("Content-Length",str(len(body)));self.end_headers()
            try:self.wfile.write(body)
            except (BrokenPipeError,ConnectionResetError):pass
        def do_GET(self):self.respond(200,engine.metadata) if self.path=="/metadata" else self.respond(404,dict(code="NOT_FOUND"))
        def do_POST(self):
            self.connection.settimeout(10)
            if self.path!="/encode":self.respond(404,dict(code="NOT_FOUND"));return
            try:length=int(self.headers.get("Content-Length","0"))
            except ValueError:length=0
            if not 0<length<=MAX_BYTES:self.respond(413 if length>MAX_BYTES else 422,dict(code="TOO_LARGE" if length>MAX_BYTES else "EMPTY_IMAGE"));return
            if not gate.acquire(blocking=False):self.respond(503,dict(code="ENCODER_BUSY"));return
            try:
                data=self.rfile.read(length)
                if len(data)!=length:self.respond(422,dict(code="INVALID_IMAGE"));return
                status,value=engine.encode(data);self.respond(status,value)
            except Exception:self.respond(503,dict(code="ENCODER_UNAVAILABLE"))
            finally:gate.release()
    server=ThreadingHTTPServer((args.host,args.port),Handler)
    print(json.dumps(dict(ready=True,port=args.port,**engine.metadata)),flush=True)
    try:server.serve_forever()
    finally:server.server_close();engine.stop()


if __name__=="__main__":mp.freeze_support();main()
