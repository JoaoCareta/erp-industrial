-- Auditoria P7.5: o banco garante que cada registro só aponta para dados do próprio grupo (ou da própria unidade),
-- mesmo que um bug na aplicação misture ids. Os gatilhos preenchem a coluna nova a partir da unidade ou do item, então
-- as inclusões da aplicação não mudam.
-- Repetível: a primeira tentativa em produção parou na foto (V49 criou item_photo sem collation, e o servidor usa
-- uca1400_ai_ci); colunas e chaves que já existirem são mantidas.

-- Conta de estoque: material do mesmo grupo da unidade.
alter table stock_account add column if not exists group_id varchar(255);
update stock_account a join plant p on p.id=a.plant_id set a.group_id=p.group_id;
alter table stock_account modify group_id varchar(255) not null default '',
    add constraint stock_account_plant_group foreign key if not exists (group_id, plant_id) references plant(group_id, id),
    add constraint stock_account_material_group foreign key if not exists (group_id, material_id) references item(group_id, id);

-- Foto: do mesmo grupo do item.
alter table item_photo add column if not exists group_id varchar(255);
-- A chave estrangeira exige a mesma collation de item.
alter table item_photo convert to character set utf8mb4 collate utf8mb4_nopad_bin;
update item_photo f join item i on i.id=f.item_id set f.group_id=i.group_id;
alter table item_photo modify group_id varchar(255) not null default '',
    add constraint item_photo_item_group foreign key (group_id, item_id) references item(group_id, id) on delete cascade;

-- Direito de perfil: da mesma unidade do perfil.
alter table access_profile_right add column if not exists plant_id varchar(255);
update access_profile_right r join access_profile p on p.id=r.profile_id set r.plant_id=p.plant_id;
alter table access_profile_right modify plant_id varchar(255) not null default '',
    add constraint access_profile_right_plant foreign key (plant_id, profile_id) references access_profile(plant_id, id) on delete cascade;

-- OS: produto (e, por ele, a publicação) do mesmo grupo da unidade.
alter table production_order add column if not exists group_id varchar(255);
update production_order o join plant p on p.id=o.plant_id set o.group_id=p.group_id;
alter table production_order modify group_id varchar(255) not null default '',
    add constraint production_order_plant_group foreign key (group_id, plant_id) references plant(group_id, id),
    add constraint production_order_product_group foreign key (group_id, product_id) references item(group_id, id);

DELIMITER $$

create trigger stock_account_group before insert on stock_account for each row
    set new.group_id = (select group_id from plant where id = new.plant_id)$$

create trigger item_photo_group before insert on item_photo for each row
    set new.group_id = (select group_id from item where id = new.item_id)$$

create trigger access_profile_right_plant before insert on access_profile_right for each row
    set new.plant_id = (select plant_id from access_profile where id = new.profile_id)$$

drop trigger production_order_plant_number$$

create trigger production_order_plant_number before insert on production_order for each row
begin
    declare locked varchar(255);
    declare grp varchar(255);
    select id, group_id into locked, grp from plant where id = new.plant_id for update;
    set new.group_id = grp;
    set new.plant_number = (select coalesce(max(plant_number), 0) + 1 from production_order where plant_id = new.plant_id);
end$$

DELIMITER ;
