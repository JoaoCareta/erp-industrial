create table cost_stage_rate (
    plant_id varchar(255) not null, stage varchar(80) not null,
    rate decimal(15,2) not null check(rate >= 0),
    primary key(plant_id,stage),
    foreign key(plant_id) references plant(id)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;

create table product_base_price (
    group_id varchar(255) not null, plant_id varchar(255) not null, product_id uuid not null,
    price_cents bigint not null check(price_cents between 1 and 999999999999999),
    primary key(plant_id,product_id),
    foreign key(group_id,plant_id) references plant(group_id,id),
    foreign key(group_id,product_id) references item(group_id,id)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;
