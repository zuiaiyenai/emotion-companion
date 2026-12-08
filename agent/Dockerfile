FROM python:3.12-slim
WORKDIR /app
COPY requirements*.txt ./
RUN pip install --no-cache-dir -r requirements-rag.txt
COPY companion_agent companion_agent
COPY knowledge knowledge
RUN useradd --create-home agent && mkdir -p .cache && chown agent .cache
USER agent
CMD ["python","-m","uvicorn","companion_agent.main:app","--host","0.0.0.0","--port","8010"]
