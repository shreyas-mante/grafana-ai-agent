-- Lets a password change sign out sessions that were started before it.
alter table users add column password_changed_at timestamp;
