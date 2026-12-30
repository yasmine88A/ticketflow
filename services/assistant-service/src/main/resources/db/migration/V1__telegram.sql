create table telegram_lock (id integer primary key);
insert into telegram_lock values (1);

create table telegram_link (
    owner_subject varchar(255) primary key,
    chat_id bigint not null unique
);

create table telegram_link_code (
    owner_subject varchar(255) primary key,
    code_hash varchar(64) not null unique,
    expires_at timestamp with time zone not null
);

create table telegram_update (
    update_id bigint primary key,
    chat_id bigint not null,
    processed_at timestamp with time zone not null
);
create index telegram_update_by_chat on telegram_update (chat_id, processed_at);
create index telegram_update_by_date on telegram_update (processed_at);
