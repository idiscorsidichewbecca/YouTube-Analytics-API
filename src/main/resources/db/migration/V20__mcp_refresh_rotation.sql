CREATE TABLE mcp_retired_refresh_token (
    token_hash varchar(64) PRIMARY KEY,
    authorization_id varchar(100) NOT NULL REFERENCES oauth2_authorization(id) ON DELETE CASCADE
);

CREATE INDEX mcp_retired_refresh_authorization_idx ON mcp_retired_refresh_token (authorization_id);
