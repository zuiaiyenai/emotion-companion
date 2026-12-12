-- Once per dedicated installation, after Flyway has migrated the database.
-- Supply runtime_user with psql -v and COMPANION_RUNTIME_PASSWORD in the local environment.
\set ON_ERROR_STOP on
\getenv runtime_password COMPANION_RUNTIME_PASSWORD
BEGIN;
CREATE ROLE :"runtime_user" LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION PASSWORD :'runtime_password';
GRANT CONNECT ON DATABASE :"DBNAME" TO :"runtime_user";
GRANT USAGE ON SCHEMA public TO :"runtime_user";
GRANT SELECT, INSERT, DELETE ON app_user TO :"runtime_user";
GRANT SELECT, INSERT ON chat_message TO :"runtime_user";
-- The memory quota serializes on app_user with FOR UPDATE, which needs one updateable column.
GRANT UPDATE (id) ON app_user TO :"runtime_user";
GRANT SELECT, INSERT, UPDATE ON companion_profile TO :"runtime_user";
GRANT SELECT, INSERT, UPDATE ON chat_turn TO :"runtime_user";
GRANT SELECT, INSERT, UPDATE, DELETE ON conversation, user_memory TO :"runtime_user";
GRANT SELECT, INSERT, UPDATE ON followup_settings, followup_execution TO :"runtime_user";
GRANT SELECT, INSERT, UPDATE, DELETE ON companion_agreement TO :"runtime_user";
GRANT SELECT, INSERT, UPDATE ON memory_settings TO :"runtime_user";
GRANT SELECT, INSERT, UPDATE, DELETE ON communication_style, companion_style_selection TO :"runtime_user";
COMMIT;
