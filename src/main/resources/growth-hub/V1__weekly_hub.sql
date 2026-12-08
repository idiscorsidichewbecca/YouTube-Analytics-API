create table gh_member (id varchar(32) primary key, display_name varchar(80) not null, responsibility varchar(80) not null, token_hash varchar(64) unique, active boolean not null default false);

insert into gh_member(id,display_name,responsibility) values ('simone','Simone','Produzione e pubblicazioni'),('matteo-galli','Matteo Galli','Performance e crescita'),('matteo-segalla','Matteo Segalla','Ottimizzazioni e monetizzazione'),('filippo','Filippo','Copertine e Shorts'),('pietro','Pietro','Instagram e community'),('nicola','Nicola','SEO e contenuti');

create table gh_schedule (id integer primary key check (id=1), report_day integer not null check(report_day between 1 and 7), report_time time not null, execution_time time not null, enabled boolean not null default false, revision integer not null default 1, updated_at timestamptz not null default now());

insert into gh_schedule(id,report_day,report_time,execution_time,enabled) values (1,7,'15:00','07:00',false);

create table gh_week (id varchar(36) primary key, week_start date not null unique, scheduled_at timestamptz not null, execute_at timestamptz not null, status varchar(24) not null check(status in ('GENERATING','READY','PARTIAL','FAILED')), channel_id varchar(64) not null, created_at timestamptz not null default now(), expires_at timestamptz not null, finished_at timestamptz);

create table gh_report (id varchar(36) primary key, week_id varchar(36) not null references gh_week(id) on delete cascade, member_id varchar(32) not null references gh_member(id), status varchar(20) not null check(status in ('READY','PARTIAL','UNAVAILABLE')), title varchar(200) not null, summary varchar(4000) not null, evidence_json text not null check(octet_length(evidence_json)<=65536), created_at timestamptz not null default now(), unique(week_id,member_id));

create table gh_task (id varchar(36) primary key, week_id varchar(36) not null references gh_week(id) on delete cascade, member_id varchar(32) not null references gh_member(id), kind varchar(32) not null check(kind in ('MANUAL','VIDEO_TITLE','VIDEO_DESCRIPTION','COMMENT_REPLY')), target_id varchar(200) not null, dedupe_key varchar(160) not null, title varchar(200) not null, reason varchar(2000) not null, before_text text, after_text text, source_id varchar(64), source_revision integer, source_choice varchar(1), status varchar(24) not null check(status in ('PENDING','APPROVED','REJECTED','DONE','EXECUTING','APPLIED','DRY_RUN','STALE','FAILED','UNKNOWN','EXPIRED')), revision integer not null default 1, created_at timestamptz not null default now(), decided_at timestamptz, decided_by varchar(32), execution_started_at timestamptz, completed_at timestamptz, result_code varchar(80), unique(week_id,dedupe_key), check((kind='MANUAL' and source_id is null) or (kind<>'MANUAL' and source_id is not null and source_revision is not null and after_text is not null)));

create index gh_task_queue on gh_task(status,week_id,created_at);

create index gh_task_person on gh_task(member_id,week_id,created_at);

create table gh_audit (id varchar(36) primary key, week_id varchar(36) not null references gh_week(id) on delete cascade, task_id varchar(36) not null, member_id varchar(32) not null, revision integer not null, event varchar(32) not null, created_at timestamptz not null default now());
