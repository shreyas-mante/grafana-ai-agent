-- Sign in with Google: the Google account id (OIDC "sub") and whether the user has a password.
alter table users add column google_sub varchar(64);
alter table users add column has_password boolean default true not null;
create unique index users_google_sub on users(google_sub);
