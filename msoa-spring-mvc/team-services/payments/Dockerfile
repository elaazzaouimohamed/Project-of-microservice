FROM python:3.12-slim
ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1 PAYMENT_DB=/data/payments.db REQUIRE_JWT=true
WORKDIR /srv
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt && mkdir /data && chown 10001:10001 /data
COPY main.py storage.py security.py messaging.py service_token.py ./
USER 10001:10001
EXPOSE 8085
HEALTHCHECK --interval=10s --timeout=4s --retries=5 CMD python -c "import urllib.request; urllib.request.urlopen('http://127.0.0.1:8085/health', timeout=3)"
CMD ["uvicorn","main:app","--host","0.0.0.0","--port","8085"]
