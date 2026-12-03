"""Loopback-only E5 encoder. No query logging, business writes or remote inference."""
import argparse
import hashlib
import json
import threading
from query_cache import QueryVectorCache
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

MODEL = "intfloat/multilingual-e5-small"
REVISION = "fd1525a9fd15316a2d503bf26ab031a61d056e98"
RECIPE = "e5-mean-l2-512-v1"


def download(destination):
    from huggingface_hub import snapshot_download
    snapshot_download(MODEL, revision=REVISION, local_dir=destination,
                      allow_patterns=["config.json", "model.safetensors", "tokenizer*.json",
                                      "special_tokens_map.json", "sentencepiece.bpe.model"])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--model-dir", type=Path, default=Path("out/models/multilingual-e5-small"))
    parser.add_argument("--download-only", action="store_true")
    parser.add_argument("--port", type=int, default=8091)
    parser.add_argument("--threads", type=int, default=2)
    parser.add_argument("--host", default="127.0.0.1", help="Bind address; containers use 0.0.0.0 on their private network")
    parser.add_argument("--query-cache-size",type=int,default=128)
    parser.add_argument("--query-cache-ttl-seconds",type=float,default=60)
    args = parser.parse_args()
    if args.download_only:
        download(args.model_dir)
        print(json.dumps({"model": MODEL, "revision": REVISION, "directory": str(args.model_dir)}))
        return
    import torch
    import transformers
    from transformers import AutoModel, AutoTokenizer
    torch.set_num_threads(args.threads)
    torch.set_num_interop_threads(1)
    tokenizer = AutoTokenizer.from_pretrained(args.model_dir, local_files_only=True, trust_remote_code=False)
    model = AutoModel.from_pretrained(args.model_dir, local_files_only=True, trust_remote_code=False, use_safetensors=True)
    model.eval()
    files = {}
    for name in ["config.json", "model.safetensors", "tokenizer.json", "tokenizer_config.json", "special_tokens_map.json", "sentencepiece.bpe.model"]:
        with (args.model_dir / name).open("rb") as stream:
            files[name] = hashlib.file_digest(stream, "sha256").hexdigest()
    fingerprint_input = dict(files=files, modelId=MODEL, revision=REVISION, recipe=RECIPE,
                             torchVersion=torch.__version__, transformersVersion=transformers.__version__)
    digest = hashlib.sha256(json.dumps(fingerprint_input, sort_keys=True).encode()).hexdigest()
    metadata = dict(modelId=MODEL, revision=REVISION, modelFingerprint=digest, dimensions=384,
                    recipe=RECIPE, torchVersion=torch.__version__, transformersVersion=transformers.__version__, fileSha256=files)
    gate = threading.Lock()
    query_cache=QueryVectorCache(args.query_cache_size,args.query_cache_ttl_seconds)
    metadata['queryCache']=dict(capacity=args.query_cache_size,ttlSeconds=args.query_cache_ttl_seconds,storage='bounded-memory-only')

    def encode(texts, kind):
        prefix = "query: " if kind == "query" else "passage: "
        tokens = tokenizer([prefix + text for text in texts], max_length=512,
                           padding=True, truncation=True, return_tensors="pt")
        with torch.inference_mode():
            hidden = model(**tokens).last_hidden_state
            mask = tokens["attention_mask"].unsqueeze(-1)
            pooled = (hidden * mask).sum(dim=1) / mask.sum(dim=1)
            return torch.nn.functional.normalize(pooled, p=2, dim=1).tolist()

    # Warm the real model before announcing readiness, without saving user queries.
    encode(["thiết bị điện tử"], "query")

    class Handler(BaseHTTPRequestHandler):
        def log_message(self, *_):
            pass

        def respond(self, code, value):
            body = json.dumps(value, ensure_ascii=False, allow_nan=False).encode("utf-8")
            self.send_response(code)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            try:
                self.wfile.write(body)
            except (BrokenPipeError, ConnectionResetError):
                pass

        def do_GET(self):
            self.respond(200, metadata) if self.path == "/metadata" else self.respond(404, {"error": "Unknown route"})

        def do_POST(self):
            if self.path != "/encode":
                self.respond(404, {"error": "Unknown route"})
                return
            try:
                size = int(self.headers.get("Content-Length", "0"))
                if not 0 < size <= 1_048_576:
                    raise ValueError()
                value = json.loads(self.rfile.read(size))
                texts, kind = value["texts"], value["kind"]
                if kind not in ("query", "passage") or not isinstance(texts, list) or not 1 <= len(texts) <= 32:
                    raise ValueError()
                if any(not isinstance(t, str) or not t.strip() or len(t) > 16_000 for t in texts):
                    raise ValueError()
            except (ValueError, KeyError, TypeError):
                self.respond(400, {"error": "Invalid encoder request"})
                return
            cache_key=(digest,tuple(texts)) if kind=='query' else None
            cached=query_cache.get(cache_key) if cache_key else None
            if cached is not None:
                self.respond(200,{**metadata,'vectors':cached});return
            if not gate.acquire(timeout=0.05):
                self.respond(503, {"error": "Encoder busy"})
                return
            try:
                cached=query_cache.get(cache_key) if cache_key else None
                vectors=cached if cached is not None else encode(texts,kind)
                if cache_key and cached is None:query_cache.put(cache_key,vectors)
                self.respond(200, {**metadata, "vectors": vectors})
            except Exception:
                self.respond(503, {"error": "Encoder unavailable"})
            finally:
                gate.release()

    server = ThreadingHTTPServer((args.host, args.port), Handler)
    server.daemon_threads = True
    print(json.dumps({**metadata, "listen": f"{args.host}:{args.port}"}), flush=True)
    server.serve_forever()


if __name__ == "__main__":
    main()
