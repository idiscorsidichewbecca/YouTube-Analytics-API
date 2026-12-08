alter table gh_login add column invite_hash varchar(64);
alter table gh_login add column invite_expires_at timestamptz;
