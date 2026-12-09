create table payment_attempts (
    id uuid primary key,
    booking_id bigint not null,
    owner_subject varchar(255) not null,
    request_key uuid not null,
    scenario varchar(16) not null check (scenario in ('SUCCESS','FAILURE','CANCELLED')),
    status varchar(16) not null check (status in ('PROCESSING','SUCCEEDED','FAILED','CANCELLED','EXPIRED','REJECTED')),
    approved_booking_id bigint unique,
    amount_mad numeric(20,2) not null check (amount_mad >= 0),
    created_at timestamp with time zone not null,
    updated_at timestamp with time zone not null,
    retry_at timestamp with time zone,
    unique (booking_id, request_key),
    check ((scenario = 'SUCCESS' and approved_booking_id is not null and approved_booking_id = booking_id)
        or (scenario <> 'SUCCESS' and approved_booking_id is null))
);
create index ix_payment_owner on payment_attempts(owner_subject, booking_id, created_at);
create index ix_payment_retry on payment_attempts(status, retry_at);
