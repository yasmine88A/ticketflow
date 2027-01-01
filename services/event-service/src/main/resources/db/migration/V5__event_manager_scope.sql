alter table events add column manager_subject varchar(255);
create index ix_events_manager on events(manager_subject, id);
