ALTER TABLE conversation
    DROP CONSTRAINT conversation_user_id_fkey,
    ADD CONSTRAINT conversation_user_id_fkey FOREIGN KEY (user_id) REFERENCES app_user(id) ON DELETE CASCADE;

ALTER TABLE user_memory
    DROP CONSTRAINT user_memory_user_id_fkey,
    ADD CONSTRAINT user_memory_user_id_fkey FOREIGN KEY (user_id) REFERENCES app_user(id) ON DELETE CASCADE;
