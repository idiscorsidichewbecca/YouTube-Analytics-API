create table gh_login (
 username varchar(64) primary key,
 member_id varchar(32) unique references gh_member(id),
 password_hash varchar(100),
 must_change boolean not null default true,
 session_hash varchar(64) unique,
 session_expires_at timestamptz,
 failed_attempts integer not null default 0,
 locked_until timestamptz,
 check ((username='admin' and member_id is null) or (username<>'admin' and member_id is not null))
);

-- Identity only. Credentials must be provisioned by an authenticated administrator.
insert into gh_login(username,member_id) values
('simone','simone'),('matteo.galli','matteo-galli'),('matteo.segalla','matteo-segalla'),
('filippo','filippo'),('pietro','pietro'),('nicola','nicola'),('admin',null);
