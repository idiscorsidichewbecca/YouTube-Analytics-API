-- Additive Instagram editorial operations and shared read-only social snapshot.
ALTER TABLE gh_task DROP CONSTRAINT gh_task_kind_check;
ALTER TABLE gh_task ADD CONSTRAINT gh_task_kind_check CHECK(kind IN ('MANUAL','VIDEO_TITLE','VIDEO_DESCRIPTION','COMMENT_REPLY','PLAYLIST_CREATE','PLAYLIST_ADD','PLAYLIST_MOVE','LOCALIZATION_ADD','CAPTION_ADD','VIDEO_THUMBNAIL','IG_COMMENT_REPLY','IG_COMMENT_HIDE','IG_CAPTION_EDIT'));
ALTER TABLE gh_task ADD CONSTRAINT gh_task_ig_payload_check CHECK (kind NOT IN ('IG_COMMENT_REPLY','IG_COMMENT_HIDE','IG_CAPTION_EDIT') OR durable_payload IS NOT NULL);
CREATE TABLE gh_social_dashboard (
  week_id varchar(36) PRIMARY KEY REFERENCES gh_week(id) ON DELETE CASCADE,
  evidence_json text NOT NULL CHECK(octet_length(evidence_json) BETWEEN 2 AND 65536),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CHECK(jsonb_typeof(evidence_json::jsonb)='object')
);
GRANT SELECT ON gh_social_dashboard TO chewbecca_growth_app;
UPDATE gh_member SET responsibility='Produzione, retention, Reel e caption Instagram' WHERE id='simone';
UPDATE gh_member SET responsibility='Performance, playlist e community YouTube/Instagram' WHERE id='matteo-galli';
UPDATE gh_member SET responsibility='Consulenza copertine YouTube e nuove pubblicazioni Instagram' WHERE id='filippo';
