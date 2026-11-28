create table assembly_separation (
    plant_id varchar(255) not null, order_id uuid not null, id uuid not null,
    quantity int not null check(quantity>0), cancelled boolean not null default false,
    created_at datetime(6) not null default utc_timestamp(6), actor_issuer longtext not null,
    actor_subject longtext not null, cancelled_at datetime(6), cancelled_by longtext, cancelled_issuer longtext,
    primary key(plant_id,order_id,id),
    foreign key(plant_id,order_id) references production_order(plant_id,id)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;

create table assembly_component (
    plant_id varchar(255) not null, order_id uuid not null, separation_id uuid not null,
    part_id uuid not null, per_kit int not null check(per_kit>0),
    primary key(plant_id,order_id,separation_id,part_id),
    foreign key(plant_id,order_id,separation_id) references assembly_separation(plant_id,order_id,id),
    foreign key(plant_id,part_id) references piece_account(plant_id,part_id)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;

create table assembly_receipt (
    plant_id varchar(255) not null, order_id uuid not null, separation_id uuid not null,
    receipt_id uuid not null, quantity int not null check(quantity>=0),
    primary key(plant_id,order_id,separation_id,receipt_id),
    foreign key(plant_id,order_id,separation_id) references assembly_separation(plant_id,order_id,id),
    foreign key(plant_id,order_id,receipt_id) references finished_kit_receipt(plant_id,order_id,request_id)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;

create view assembly_separation_balance as
select s.plant_id,s.order_id,s.id,s.quantity,s.cancelled,s.created_at,coalesce(sum(a.quantity),0) consumed
from assembly_separation s left join assembly_receipt a
on a.plant_id=s.plant_id and a.order_id=s.order_id and a.separation_id=s.id
group by s.plant_id,s.order_id,s.id,s.quantity,s.cancelled,s.created_at;
