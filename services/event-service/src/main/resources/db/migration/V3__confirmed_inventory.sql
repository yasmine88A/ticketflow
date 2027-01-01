alter table inventory_holds add column confirmed_payment_id uuid;
alter table inventory_holds add column confirmed_at timestamp with time zone;
alter table inventory_holds add constraint ck_inventory_confirmation
    check ((confirmed_payment_id is null and confirmed_at is null)
        or (confirmed_payment_id is not null and confirmed_at is not null and outcome = 'HELD'));
create unique index uq_confirmed_inventory_payment on inventory_holds(confirmed_payment_id);
