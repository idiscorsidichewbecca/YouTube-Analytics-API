-- Growth Hub: additive durable payload and shared channel rating.
-- Apply to the isolated chewbecca_growth database before deployment, in one transaction.
ALTER TABLE gh_task ADD COLUMN IF NOT EXISTS durable_payload text;
ALTER TABLE gh_task ADD COLUMN IF NOT EXISTS provider_result_id varchar(200);
ALTER TABLE gh_task DROP CONSTRAINT gh_task_kind_check;
ALTER TABLE gh_task ADD CONSTRAINT gh_task_kind_check CHECK(kind IN ('MANUAL','VIDEO_TITLE','VIDEO_DESCRIPTION','COMMENT_REPLY','PLAYLIST_CREATE','PLAYLIST_ADD','PLAYLIST_MOVE','LOCALIZATION_ADD','CAPTION_ADD'));
ALTER TABLE gh_task ADD CONSTRAINT gh_task_durable_payload_check CHECK(
  (durable_payload IS NULL OR octet_length(durable_payload)<=65536)
  AND (kind NOT IN ('PLAYLIST_CREATE','PLAYLIST_ADD','PLAYLIST_MOVE','LOCALIZATION_ADD','CAPTION_ADD') OR durable_payload IS NOT NULL)
) NOT VALID;
CREATE TABLE IF NOT EXISTS gh_channel_score(
  id integer PRIMARY KEY CHECK(id=1),
  channel_id varchar(200) NOT NULL,
  evidence_json text NOT NULL CHECK(octet_length(evidence_json)<=16384),
  updated_at timestamptz NOT NULL
);
GRANT SELECT, INSERT, UPDATE ON gh_channel_score TO chewbecca_growth_app;
UPDATE gh_member SET responsibility='Performance, playlist, traduzioni e commenti' WHERE id='matteo-galli';
UPDATE gh_member SET responsibility='SEO, capitoli e collegamenti tra video' WHERE id='nicola';
UPDATE gh_member SET responsibility='Produzione, pubblicazioni e retention' WHERE id='simone';
