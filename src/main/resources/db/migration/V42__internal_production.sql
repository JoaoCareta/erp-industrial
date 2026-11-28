-- Without a published output UUID, an existing order continues to receive finished kits.
-- Historical confirmations and physical movements remain in their original ledgers.
alter table production_order add stock_output json null;

alter table stock_movement drop constraint stock_movement_kind,
    add constraint stock_movement_kind check (
        (kind in ('opening','receipt','internal') and quantity > 0 and source_id is null and order_id is null and report_id is null)
        or (kind='reversal' and quantity < 0 and source_id is not null and order_id is null and report_id is null)
        or (kind='consumption' and quantity < 0 and source_id is null and order_id is not null and report_id is not null)
    );

create table internal_order_cost (
    plant_id varchar(255) not null, order_id uuid not null,
    estimated_unit_cost decimal(18,6) not null check (estimated_unit_cost >= 0),
    estimate_source varchar(500) not null, estimated_by longtext not null, estimated_issuer longtext not null,
    estimated_at datetime(6) not null default (utc_timestamp(6)), final_total decimal(18,2) check(final_total >= 0),
    primary key(plant_id,order_id),
    foreign key(plant_id,order_id) references production_order(plant_id,id)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;

create table internal_receipt (
    plant_id varchar(255) not null, order_id uuid not null, request_id uuid not null,
    material_id uuid not null, unit_id uuid not null,
    accepted int not null, lost int not null,
    check(accepted >= 0 and lost >= 0 and (accepted > 0 or lost > 0)),
    movement_id uuid, check((accepted > 0) = (movement_id is not null)),
    actor_name longtext not null, actor_subject longtext not null, actor_issuer longtext not null,
    received_at datetime(6) not null,
    primary key(plant_id,order_id,request_id), unique(plant_id,movement_id),
    foreign key(plant_id,order_id) references internal_order_cost(plant_id,order_id),
    foreign key(plant_id,material_id,movement_id) references stock_movement(plant_id,material_id,request_id)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;

create table internal_consumption (
    plant_id varchar(255) not null, receipt_movement uuid not null, consumption_movement uuid not null,
    quantity decimal(18,6) not null check(quantity > 0),
    primary key(plant_id,receipt_movement,consumption_movement),
    foreign key(plant_id,receipt_movement) references internal_receipt(plant_id,movement_id),
    foreign key(plant_id,consumption_movement) references stock_movement(plant_id,request_id)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;
