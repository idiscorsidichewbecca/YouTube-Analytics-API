ALTER TABLE short_publication_drafts ADD COLUMN source_hash VARCHAR(64);
CREATE INDEX ix_short_source_hash ON short_publication_drafts(source_hash);
