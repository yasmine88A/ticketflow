create table notification_preferences (
    owner_subject varchar(255) primary key,
    confirmations_enabled boolean not null
);

create table booking_confirmation_notification (
    event_message_id uuid primary key,
    booking_id bigint not null unique,
    event_id bigint not null,
    correlation_id uuid not null,
    occurred_at timestamp with time zone not null,
    owner_subject varchar(255),
    status varchar(16) not null check (status in ('PENDING', 'SIMULATED', 'SKIPPED', 'FAILED')),
    attempts integer not null check (attempts >= 0),
    next_attempt_at timestamp with time zone not null,
    updated_at timestamp with time zone not null,
    failure_code varchar(32)
);

create index ix_notification_pending on booking_confirmation_notification(status, next_attempt_at, event_message_id);
create index ix_notification_owner on booking_confirmation_notification(owner_subject, updated_at);
