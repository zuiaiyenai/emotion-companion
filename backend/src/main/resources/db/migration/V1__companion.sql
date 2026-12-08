CREATE TABLE app_user (
    id varchar(36) PRIMARY KEY,
    username varchar(40) NOT NULL UNIQUE,
    password_hash varchar(100) NOT NULL
);

CREATE TABLE conversation (
    id varchar(36) PRIMARY KEY,
    user_id varchar(36) NOT NULL REFERENCES app_user(id),
    title varchar(80) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX conversation_owner_idx ON conversation(user_id, updated_at DESC);

CREATE TABLE chat_turn (
    id varchar(36) PRIMARY KEY,
    conversation_id varchar(36) NOT NULL REFERENCES conversation(id) ON DELETE CASCADE,
    client_message_id varchar(64) NOT NULL,
    status varchar(10) NOT NULL CHECK (status IN ('generating', 'completed', 'failed')),
    created_at timestamptz NOT NULL DEFAULT now(),
    deadline timestamptz NOT NULL,
    UNIQUE (conversation_id, client_message_id)
);
CREATE UNIQUE INDEX one_generating_turn ON chat_turn(conversation_id) WHERE status = 'generating';

CREATE TABLE chat_message (
    id varchar(36) PRIMARY KEY,
    turn_id varchar(36) NOT NULL REFERENCES chat_turn(id) ON DELETE CASCADE,
    role varchar(9) NOT NULL CHECK (role IN ('user', 'assistant')),
    text text NOT NULL,
    sources_json text NOT NULL DEFAULT '[]',
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(turn_id, role)
);

CREATE TABLE user_memory (
    id varchar(36) PRIMARY KEY,
    user_id varchar(36) NOT NULL REFERENCES app_user(id),
    source_message_id varchar(36) REFERENCES chat_message(id) ON DELETE CASCADE,
    text varchar(300) NOT NULL,
    enabled boolean NOT NULL DEFAULT true,
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX memory_owner_idx ON user_memory(user_id, updated_at DESC);

CREATE TABLE knowledge.card (
    id varchar(50) PRIMARY KEY,
    title varchar(120) NOT NULL,
    body text NOT NULL,
    source_url text NOT NULL,
    license text NOT NULL,
    embedding vector(512) NOT NULL
);
