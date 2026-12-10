create table simulated_refunds (
    payment_attempt_id uuid primary key references payment_attempts(id),
    booking_id bigint not null unique,
    amount_mad numeric(20,2) not null check (amount_mad >= 0),
    refunded_at timestamp with time zone not null
);
