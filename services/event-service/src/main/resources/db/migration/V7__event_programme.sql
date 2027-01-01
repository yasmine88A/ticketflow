alter table events add column organizer_name varchar(160);
alter table events add column ends_at timestamp with time zone;
alter table events add column attendance_notes varchar(1600);
