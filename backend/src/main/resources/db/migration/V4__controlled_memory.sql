CREATE TABLE memory_settings (
    user_id varchar(36) PRIMARY KEY REFERENCES app_user(id) ON DELETE CASCADE,
    enabled boolean NOT NULL,
    paused text NOT NULL DEFAULT '',
    CHECK (string_to_array(paused, ',') <@ ARRAY['interest','preference','goal','other'])
);

ALTER TABLE companion_agreement ADD CONSTRAINT agreement_id_owner_unique UNIQUE (id, user_id);
ALTER TABLE user_memory
    ADD COLUMN category varchar(12) NOT NULL DEFAULT 'other'
        CHECK (category IN ('interest','preference','goal','other')),
    ADD COLUMN agreement_id varchar(36),
    ADD CONSTRAINT memory_agreement_owner_fk FOREIGN KEY (agreement_id,user_id)
        REFERENCES companion_agreement(id,user_id) ON DELETE SET NULL (agreement_id);
CREATE INDEX memory_agreement_idx ON user_memory(agreement_id, user_id) WHERE agreement_id IS NOT NULL;
CREATE INDEX memory_source_idx ON user_memory(source_message_id) WHERE source_message_id IS NOT NULL;

ALTER TABLE chat_turn
    ADD COLUMN memory_source_hidden boolean NOT NULL DEFAULT false,
    ADD COLUMN memory_reply_hidden boolean NOT NULL DEFAULT false,
    ADD COLUMN used_memory_id varchar(36) REFERENCES user_memory(id) ON DELETE SET NULL;
CREATE INDEX chat_turn_used_memory_idx ON chat_turn(used_memory_id) WHERE used_memory_id IS NOT NULL;

UPDATE chat_turn t SET memory_source_hidden = true
WHERE EXISTS (
    SELECT 1 FROM chat_message m JOIN user_memory u ON u.source_message_id=m.id WHERE m.turn_id=t.id
);

-- V1.3 did not track memory input per reply. Keep those replies available in the UI.
UPDATE chat_turn t SET memory_reply_hidden = true
WHERE EXISTS (
    SELECT 1 FROM conversation c JOIN user_memory u ON u.user_id=c.user_id WHERE c.id=t.conversation_id
);
