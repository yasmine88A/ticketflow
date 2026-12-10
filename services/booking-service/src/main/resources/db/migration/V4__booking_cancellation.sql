alter table bookings add column cancellation_state varchar(20);
alter table bookings add column cancellation_retry_at timestamp with time zone;
alter table bookings add column cancellation_refusal varchar(32);
alter table bookings add column cancelled_at timestamp with time zone;
alter table bookings add column refund_amount_mad numeric(20,2);
create index ix_booking_cancellation_retry on bookings(cancellation_retry_at,id);
