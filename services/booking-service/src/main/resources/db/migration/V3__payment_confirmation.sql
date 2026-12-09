alter table bookings add column payment_attempt_id uuid;
alter table bookings add column checkout_state varchar(16);
alter table bookings add column checkout_retry_at timestamp with time zone;
alter table bookings add column confirmed_at timestamp with time zone;
alter table bookings add column confirmed_event_start timestamp with time zone;
alter table bookings add column confirmed_venue varchar(255);
alter table bookings add column tickets_issued boolean default false not null;
alter table bookings add constraint ck_bookings_checkout check (
    (checkout_state is null and payment_attempt_id is null) or
    (checkout_state in ('PENDING','CONFIRMED','EXPIRED','CONFLICT') and payment_attempt_id is not null)
);
create unique index uq_booking_payment_attempt on bookings(payment_attempt_id);
create index ix_booking_checkout_retry on bookings(checkout_retry_at,id);
