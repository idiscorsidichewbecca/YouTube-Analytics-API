-- Apply transactionally to the dedicated Growth Hub database before deploying this release.
-- Backwards compatible schema additions; no report or task history is deleted.
alter table public.gh_push_device add column if not exists youtube_since timestamptz;
alter table public.gh_push_device add column if not exists last_notice_id varchar(150);
create table if not exists public.gh_push_youtube_sent (
 device_hash varchar(64) not null references public.gh_push_device(device_hash) on delete cascade,
 video_id varchar(11) not null check(video_id ~ '^[A-Za-z0-9_-]{11}$'),
 claimed_at timestamptz not null default now(),
 sent_at timestamptz,
 primary key(device_hash,video_id)
);
grant select,insert,update on public.gh_push_youtube_sent to chewbecca_growth_app;

-- Preserve decisions, IDs, revisions, audit actors, historical report evidence and cooldown registry.
update public.gh_task set member_id='matteo-galli' where member_id='matteo-segalla';
update public.gh_proposal_registry set member_id='matteo-galli' where member_id='matteo-segalla';
update public.gh_member set responsibility='Performance, community, ricavi e ottimizzazioni' where id='matteo-galli';
update public.gh_member set responsibility='Nessuna attività assegnata' where id='matteo-segalla';
update public.gh_push_device set topics='',youtube_since=null,last_title=null,last_notice_id=null
 where member_id='matteo-segalla';
