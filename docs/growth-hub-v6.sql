-- Additive migration for authenticated thumbnail selection.
ALTER TABLE gh_task DROP CONSTRAINT gh_task_kind_check;
ALTER TABLE gh_task ADD CONSTRAINT gh_task_kind_check CHECK(kind IN ('MANUAL','VIDEO_TITLE','VIDEO_DESCRIPTION','COMMENT_REPLY','PLAYLIST_CREATE','PLAYLIST_ADD','PLAYLIST_MOVE','LOCALIZATION_ADD','CAPTION_ADD','VIDEO_THUMBNAIL'));
CREATE TABLE gh_thumbnail_image (
  task_id varchar(36) NOT NULL REFERENCES gh_task(id) ON DELETE CASCADE,
  choice varchar(1) NOT NULL CHECK(choice IN ('A','B','C')),
  image bytea NOT NULL CHECK(octet_length(image) BETWEEN 1 AND 400000),
  PRIMARY KEY(task_id,choice)
);
GRANT SELECT, INSERT, DELETE ON gh_thumbnail_image TO chewbecca_growth_app;
UPDATE gh_member SET responsibility='Copertine YouTube · scelta e approvazione' WHERE id='filippo';
