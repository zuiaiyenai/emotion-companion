#!/bin/sh
set -eu
psql -X -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" \
    --set "knowledge_password=$KNOWLEDGE_PASSWORD" <<'SQL'
CREATE EXTENSION IF NOT EXISTS vector;
CREATE SCHEMA knowledge;
CREATE ROLE companion_retriever LOGIN PASSWORD :'knowledge_password';
GRANT USAGE ON SCHEMA knowledge TO companion_retriever;
ALTER DEFAULT PRIVILEGES IN SCHEMA knowledge GRANT SELECT ON TABLES TO companion_retriever;
SQL
