create table ticket_orders (
    booking_id bigint primary key,
    owner_subject varchar(255) not null,
    event_id bigint not null,
    event_name varchar(255) not null,
    tier_label varchar(100) not null,
    quantity integer not null check (quantity between 1 and 100),
    confirmed_at timestamp with time zone not null,
    event_starts_at timestamp with time zone,
    venue varchar(255)
);
create table tickets (
    code uuid primary key,
    booking_id bigint not null references ticket_orders(booking_id),
    ordinal integer not null check (ordinal between 1 and 100),
    status varchar(16) not null check (status = 'ACTIVE'),
    issued_at timestamp with time zone not null,
    unique (booking_id, ordinal)
);
create index ix_ticket_orders_owner on ticket_orders(owner_subject,booking_id);
