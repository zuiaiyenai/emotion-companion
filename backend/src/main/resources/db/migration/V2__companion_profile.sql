CREATE TABLE companion_profile (
    user_id varchar(36) PRIMARY KEY REFERENCES app_user(id) ON DELETE CASCADE,
    name varchar(16) NOT NULL,
    tone varchar(16) NOT NULL CHECK (tone IN ('gentle','bright','steady')),
    support varchar(16) NOT NULL CHECK (support IN ('listen','untangle','small_step'))
);
