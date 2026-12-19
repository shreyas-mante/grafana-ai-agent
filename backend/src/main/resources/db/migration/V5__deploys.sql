-- Deploy Guard: every deploy reported by CI is watched for a few minutes and judged healthy or worse.
create table deploys (
    id varchar(40) primary key,
    workspace_id varchar(40) not null references workspaces(id) on delete cascade,
    service varchar(100) not null,
    commit_sha varchar(40),
    version varchar(100),
    environment varchar(50),
    deployed_at timestamp not null,
    status varchar(20) not null,        -- WATCHING, HEALTHY, WORSE, UNKNOWN
    check_at timestamp,                 -- when the next check is due (null once judged)
    checks int not null default 0,
    verdict text,                       -- JSON: what was compared and why
    investigation_id varchar(40),
    created_at timestamp not null
);
create index deploys_ws on deploys(workspace_id, deployed_at);
create index deploys_due on deploys(status, check_at);
