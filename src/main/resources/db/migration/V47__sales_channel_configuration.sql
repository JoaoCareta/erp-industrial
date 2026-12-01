insert into operational_action(action) values ('costs.write');

create table sales_channel (
    plant_id varchar(255) not null, channel_id varchar(36) not null,
    name varchar(70) not null, name_key varchar(255) not null,
    active boolean not null check(active in (0,1)),
    commission_bp int check(commission_bp between 0 and 10000),
    fixed_cents bigint check(fixed_cents between 0 and 999999999999999),
    payment_bp int check(payment_bp between 0 and 10000),
    tax_bp int check(tax_bp between 0 and 10000),
    primary key(plant_id,channel_id), unique(plant_id,name_key),
    foreign key(plant_id) references plant(id)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;

create table product_channel_price (
    group_id varchar(255) not null, plant_id varchar(255) not null,
    product_id uuid not null, channel_id varchar(36) not null,
    reference_cents bigint check(reference_cents between 1 and 999999999999999),
    fixed_override_cents bigint check(fixed_override_cents between 0 and 999999999999999),
    primary key(plant_id,product_id,channel_id),
    foreign key(group_id,plant_id) references plant(group_id,id),
    foreign key(group_id,product_id) references item(group_id,id),
    foreign key(plant_id,channel_id) references sales_channel(plant_id,channel_id)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;
