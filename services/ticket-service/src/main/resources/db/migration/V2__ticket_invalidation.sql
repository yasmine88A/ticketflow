create table ticket_order_guards (
    booking_id bigint primary key,
    invalidated_at timestamp with time zone
);
