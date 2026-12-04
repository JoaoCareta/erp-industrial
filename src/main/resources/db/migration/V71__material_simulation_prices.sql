-- Preço por unidade de referência que a fábrica digita na simulação de custo, por material. Não depende de compras:
-- a simulação usa este valor quando existe e só cai no custo das compras para material sem preço digitado.
-- (V70 é a demonstração local de clientes por endereço.)
create table cost_material_price (
    plant_id varchar(255) not null, material_id uuid not null,
    price decimal(15,2) not null check(price >= 0),
    primary key(plant_id,material_id),
    foreign key(plant_id) references plant(id)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;
