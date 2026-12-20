create function gh_valid_quiz_set(items jsonb) returns boolean language sql immutable strict as $$
 select case when jsonb_typeof(items) <> 'array' then false else
   jsonb_array_length(items)=4 and pg_column_size(items)<16000 and
   (select count(distinct lower(btrim(q->>'question')))=4 and bool_and(coalesce(
      jsonb_typeof(q->'question')='string' and length(btrim(q->>'question')) between 10 and 150
      and q->'correct' in ('"A"'::jsonb,'"B"'::jsonb,'"C"'::jsonb)
      and case when jsonb_typeof(q->'options')='array' then
        jsonb_array_length(q->'options')=3 and
        (select count(distinct lower(btrim(a#>>'{}')))=3 and bool_and(jsonb_typeof(a)='string' and length(btrim(a#>>'{}')) between 1 and 45)
          from jsonb_array_elements(q->'options') a)
      else false end,false)) from jsonb_array_elements(items) q)
 end
$$;

create table gh_filippo_quiz (
 week_start date primary key check(extract(isodow from week_start)=1),
 items jsonb not null check(gh_valid_quiz_set(items)),
 created_at timestamptz not null default now()
);

create table gh_push_key (
 id integer primary key check(id=1), encrypted_key text not null
);

create table gh_push_device (
 device_hash varchar(64) primary key,
 member_id varchar(32) not null references gh_member(id),
 encrypted_endpoint text not null,
 topics varchar(200) not null,
 updated_at timestamptz not null default now(),
 last_event varchar(80), last_title varchar(150), last_sent timestamptz
);

grant select on gh_filippo_quiz to chewbecca_growth_app;
grant select,insert on gh_push_key to chewbecca_growth_app;
grant select,insert,update,delete on gh_push_device to chewbecca_growth_app;
update gh_member set responsibility='Quiz Star Wars e nuove uscite Instagram' where id='filippo';
