create table notification_channel_preference (
    owner_subject varchar(255) not null,
    kind varchar(20) not null,
    channel varchar(12) not null,
    enabled boolean not null,
    primary key (owner_subject, kind, channel)
);

create table notification_email_address (
    owner_subject varchar(255) primary key,
    email varchar(320) not null
);

create table notification_watch (
    booking_id bigint primary key,
    event_status varchar(16) not null,
    starts_at timestamp with time zone not null,
    venue varchar(255),
    revision integer not null
);

create table notification_delivery (
    id uuid primary key,
    dedupe_key varchar(200) not null unique,
    booking_id bigint not null,
    event_id bigint not null,
    owner_subject varchar(255) not null,
    kind varchar(20) not null,
    channel varchar(12) not null,
    message varchar(500) not null,
    expected_start timestamp with time zone,
    status varchar(16) not null check (status in ('PENDING', 'SIMULATED', 'DELIVERED', 'SKIPPED', 'FAILED')),
    attempts integer not null,
    next_attempt_at timestamp with time zone not null,
    updated_at timestamp with time zone not null
);

create index ix_delivery_due on notification_delivery(status, next_attempt_at);
create index ix_delivery_owner on notification_delivery(owner_subject, updated_at);
