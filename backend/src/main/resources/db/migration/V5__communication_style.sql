CREATE TABLE communication_style (
    id varchar(36) PRIMARY KEY,
    user_id varchar(36) NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    name varchar(32) NOT NULL,
    description varchar(240) NOT NULL,
    features jsonb NOT NULL CHECK (jsonb_typeof(features) = 'object'),
    source varchar(16) NOT NULL CHECK (source IN ('description','excerpt','txt')),
    confirmed boolean NOT NULL CHECK (confirmed),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (user_id,id)
);
CREATE INDEX style_owner_updated_idx ON communication_style(user_id,updated_at DESC,id);

CREATE TABLE companion_style_selection (
    user_id varchar(36) PRIMARY KEY REFERENCES app_user(id) ON DELETE CASCADE,
    style_id varchar(36) NOT NULL,
    paused boolean NOT NULL,
    FOREIGN KEY (user_id,style_id) REFERENCES communication_style(user_id,id) ON DELETE CASCADE
);
