FROM python:3.11.9-slim-bookworm AS base
ENV PYTHONUNBUFFERED=1 PYTHONDONTWRITEBYTECODE=1 TOKENIZERS_PARALLELISM=false HF_HUB_DISABLE_TELEMETRY=1
RUN groupadd --gid 10001 techzone && useradd --uid 10001 --gid techzone --create-home techzone
WORKDIR /worker
HEALTHCHECK --interval=15s --timeout=5s --start-period=180s --retries=20 CMD python -c "import os,urllib.request; urllib.request.urlopen('http://127.0.0.1:'+os.environ['WORKER_PORT']+'/metadata',timeout=4).read()"

FROM base AS torch
RUN pip install --no-cache-dir --index-url https://download.pytorch.org/whl/cpu torch==2.14.0+cpu

FROM torch AS text
COPY tools/semantic/requirements.txt ./requirements.txt
RUN pip install --no-cache-dir -r requirements.txt && pip check
COPY tools/semantic/model_server.py tools/semantic/query_cache.py ./
ENV WORKER_PORT=8091
USER 10001:10001
ENTRYPOINT ["python","model_server.py","--host","0.0.0.0","--model-dir","/models","--port","8091","--threads","4"]

FROM base AS voice
COPY tools/voice/requirements.txt ./requirements.txt
RUN pip install --no-cache-dir -r requirements.txt && pip check
COPY tools/voice/asr_server.py ./
ENV WORKER_PORT=8092
USER 10001:10001
ENTRYPOINT ["python","asr_server.py","--host","0.0.0.0","--model-dir","/models","--port","8092","--threads","4"]

FROM torch AS image
COPY tools/image/requirements.txt ./requirements.txt
RUN pip install --no-cache-dir -r requirements.txt && pip check
COPY tools/image/model_server.py ./
ENV WORKER_PORT=8093
USER 10001:10001
ENTRYPOINT ["python","model_server.py","--host","0.0.0.0","--model-dir","/models","--port","8093","--threads","4"]
