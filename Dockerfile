# TrackR web demo. Needs SARVAM_API_KEY as an environment variable on the host.
FROM python:3.12-slim
WORKDIR /app/backend
COPY backend/requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY backend/ .
RUN useradd --create-home trackr && chown -R trackr /app
USER trackr
ENV PORT=8000 TRACKR_DB=/tmp/trackr.db PYTHONUNBUFFERED=1
EXPOSE 8000
# One worker: the demo limits are counted in memory.
CMD uvicorn app.main:app --host 0.0.0.0 --port $PORT --workers 1 --proxy-headers --forwarded-allow-ips "*"
