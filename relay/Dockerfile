FROM python:3.13-alpine
COPY relay.py /relay.py
ENV BIND=0.0.0.0
USER nobody
HEALTHCHECK CMD wget -qO- http://127.0.0.1:8720/health || exit 1
CMD ["python3", "/relay.py"]
