create table booking_confirmation_outbox (
    message_id uuid primary key,
    booking_id bigint not null unique,
    event_id bigint not null,
    correlation_id uuid not null,
    occurred_at timestamp with time zone not null,
    published_at timestamp with time zone
);
create index ix_booking_confirmation_outbox_pending
    on booking_confirmation_outbox(published_at, occurred_at, message_id);
