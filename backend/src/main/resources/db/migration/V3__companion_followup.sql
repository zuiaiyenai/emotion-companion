ALTER TABLE conversation ADD CONSTRAINT conversation_id_owner_unique UNIQUE (id, user_id);

CREATE TABLE followup_settings (
    user_id varchar(36) PRIMARY KEY REFERENCES app_user(id) ON DELETE CASCADE,
    enabled boolean NOT NULL,
    zone_id varchar(64) NOT NULL,
    quiet_start time,
    quiet_end time,
    daily_limit smallint NOT NULL CHECK (daily_limit BETWEEN 1 AND 3),
    CHECK ((quiet_start IS NULL AND quiet_end IS NULL)
        OR (quiet_start IS NOT NULL AND quiet_end IS NOT NULL AND quiet_start <> quiet_end))
);

CREATE TABLE companion_agreement (
    id varchar(36) PRIMARY KEY,
    user_id varchar(36) NOT NULL,
    conversation_id varchar(36) NOT NULL,
    source_message_id varchar(36) NOT NULL REFERENCES chat_message(id) ON DELETE CASCADE UNIQUE,
    context_message_id varchar(36) REFERENCES chat_message(id) ON DELETE SET NULL,
    content varchar(300) NOT NULL,
    planned_at timestamptz NOT NULL,
    zone_id varchar(64) NOT NULL,
    status varchar(10) NOT NULL CHECK (status IN ('pending','paused','completed','canceled','failed')),
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts BETWEEN 0 AND 3),
    next_attempt_at timestamptz NOT NULL,
    lease_until timestamptz,
    lease_token varchar(36),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    canceled_at timestamptz,
    FOREIGN KEY (conversation_id, user_id) REFERENCES conversation(id, user_id) ON DELETE CASCADE,
    CHECK ((lease_token IS NULL) = (lease_until IS NULL))
);
CREATE INDEX agreement_due_idx ON companion_agreement(next_attempt_at, id) WHERE status = 'pending';
CREATE INDEX agreement_owner_idx ON companion_agreement(user_id, created_at DESC, id);
CREATE INDEX agreement_conversation_idx ON companion_agreement(conversation_id, user_id);
CREATE INDEX agreement_context_idx ON companion_agreement(context_message_id) WHERE context_message_id IS NOT NULL;

CREATE TABLE followup_execution (
    id varchar(36) PRIMARY KEY,
    agreement_id varchar(36) UNIQUE REFERENCES companion_agreement(id) ON DELETE SET NULL,
    user_id varchar(36) NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    message_id varchar(36) UNIQUE REFERENCES chat_message(id) ON DELETE SET NULL,
    executed_at timestamptz NOT NULL,
    attempts integer NOT NULL CHECK (attempts BETWEEN 1 AND 3),
    read_at timestamptz,
    CHECK (agreement_id IS NULL OR id = agreement_id)
);
CREATE INDEX followup_execution_daily_idx ON followup_execution(user_id, executed_at DESC);
CREATE INDEX followup_execution_unread_idx ON followup_execution(user_id, executed_at DESC)
    WHERE read_at IS NULL AND message_id IS NOT NULL;
