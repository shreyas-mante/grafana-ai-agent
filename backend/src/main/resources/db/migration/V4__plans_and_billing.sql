-- Plans: free by default; paid plans run until plan_expires_at (monthly, renewed on payment).
alter table workspaces add column plan varchar(20) default 'free' not null;
alter table workspaces add column plan_expires_at timestamp;

-- Monthly usage per workspace (period = YYYY-MM, UTC). Only built-in AI tokens are counted.
create table workspace_usage (
    workspace_id varchar(40) not null,
    period varchar(7) not null,
    ai_tokens bigint default 0 not null,
    investigations int default 0 not null,
    primary key (workspace_id, period)
);

-- UPI payments, approved by a platform admin.
create table upgrade_requests (
    id varchar(40) primary key,
    workspace_id varchar(40) not null,
    plan varchar(20) not null,
    amount_inr int not null,
    utr varchar(32) not null,
    requested_by varchar(254) not null,
    status varchar(12) not null,
    note varchar(300),
    created_at timestamp not null,
    decided_at timestamp,
    decided_by varchar(254)
);
create index upgrade_requests_status on upgrade_requests(status, created_at);
create unique index upgrade_requests_utr on upgrade_requests(utr);
