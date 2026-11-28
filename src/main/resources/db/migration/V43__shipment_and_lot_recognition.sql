insert into operational_action(action) values ('dashboard.management');

alter table finished_stock add sale_reserved bigint not null default 0 check(sale_reserved >= 0),
    add sale_returned bigint not null default 0 check(sale_returned >= 0);

-- Earlier sales already reduced stock. Their records have no verified shipping date.
alter table product_sale add legacy boolean not null default true,
    add shipped int not null default 0, add adjusted int not null default 0, add inspected int not null default 0,
    add cancelled_on date, add cancelled_by longtext, add cancelled_issuer longtext,
    add check(shipped between 0 and quantity and adjusted between 0 and shipped and inspected between 0 and shipped);
update product_sale set shipped=quantity where legacy and shipped=0;
alter table product_sale alter column legacy set default false;

create table sale_dispatch (
    plant_id varchar(255) not null, sale_id uuid not null, id uuid not null, event_date date not null,
    quantity int not null check(quantity>0), actor_subject longtext not null, actor_issuer longtext not null,
    primary key(plant_id,sale_id,id), index(plant_id,event_date),
    foreign key(plant_id,sale_id) references product_sale(plant_id,request_id)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;

create table sale_return_event (
    plant_id varchar(255) not null, sale_id uuid not null, dispatch_id uuid not null, id uuid not null,
    kind varchar(12) not null, event_date date not null, quantity int not null check(quantity>0),
    damaged int not null default 0, reason varchar(500) not null, actor_subject longtext not null, actor_issuer longtext not null,
    primary key(plant_id,sale_id,dispatch_id,kind,id), index(plant_id,event_date),
    check(kind in ('adjustment','inspection') and damaged between 0 and quantity and (kind='inspection' or damaged=0)),
    foreign key(plant_id,sale_id,dispatch_id) references sale_dispatch(plant_id,sale_id,id)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;

-- Previous piece contracts valued individual returns. Keep their agreed method and ledger.
alter table external_shipment add lot_number bigint not null auto_increment unique,
    add contract_unit varchar(5) not null default 'piece' check(contract_unit in ('piece','kit')),
    add release_on_completion boolean not null default false,
    add release_date date, add release_event uuid,
    add foreign key(plant_id,id,release_event) references external_return(plant_id,shipment_id,id);
alter table external_shipment alter column release_on_completion set default true;

alter table external_return add kit_order_id uuid, add kit_receipt_id uuid,
    add unique(plant_id,kit_order_id,kit_receipt_id),
    add foreign key(plant_id,kit_order_id,kit_receipt_id) references finished_kit_receipt(plant_id,order_id,request_id);

create table external_supplement (
    plant_id varchar(255) not null, shipment_id uuid not null, id uuid not null, supplied date not null,
    quantity int not null check(quantity>0), note varchar(500) not null, actor_subject longtext not null, actor_issuer longtext not null,
    primary key(plant_id,shipment_id,id), foreign key(plant_id,shipment_id) references external_shipment(plant_id,id)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;

create view external_lot_balance as
select s.plant_id,s.id,s.order_id,s.lot_number,s.partner,s.contract_unit,s.quantity,
       coalesce(r.delivered,0) as delivered,coalesce(r.lost,0) as lost,
       s.quantity-coalesce(r.delivered,0)-if(s.release_on_completion,0,coalesce(r.lost,0)) as pending
from external_shipment s left join
    (select plant_id,shipment_id,sum(returned) as delivered,sum(lost) as lost from external_return group by plant_id,shipment_id) r
    on r.plant_id=s.plant_id and r.shipment_id=s.id;

create view management_posting as
select d.plant_id,'sales' as metric,d.id,d.sale_id as source_id,d.id as dispatch_id,'shipment' as kind,d.event_date,
       concat(i.name,' · ',s.channel) as label,d.quantity,s.unit_price,d.quantity*s.unit_price as amount
from sale_dispatch d join product_sale s on s.plant_id=d.plant_id and s.request_id=d.sale_id join item i on i.id=s.product_id
union all
select e.plant_id,'sales',e.id,e.sale_id,e.dispatch_id,'adjustment',e.event_date,concat(i.name,' · ',e.reason),-e.quantity,s.unit_price,-e.quantity*s.unit_price
from sale_return_event e join product_sale s on s.plant_id=e.plant_id and s.request_id=e.sale_id join item i on i.id=s.product_id
where e.kind='adjustment'
union all
select s.plant_id,'outsourcing',s.release_event,s.id,null,'release',s.release_date,concat(s.partner,' · OS ',o.number),s.quantity,s.unit_price,s.quantity*s.unit_price
from external_shipment s join production_order o on o.plant_id=s.plant_id and o.id=s.order_id where s.release_event is not null;
