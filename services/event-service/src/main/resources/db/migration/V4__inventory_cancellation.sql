alter table inventory_holds add column cancellation_authorized_at timestamp with time zone;
alter table inventory_holds add column released_at timestamp with time zone;
alter table inventory_holds add constraint ck_inventory_release
    check (released_at is null or cancellation_authorized_at is not null);
