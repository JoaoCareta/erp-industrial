alter table external_shipment add material_id uuid, add material_unit uuid,
    add foreign key(material_id) references item(id), add foreign key(material_unit) references item(id);
alter table external_return add stock_movement_id uuid,
    add unique(plant_id,stock_movement_id),
    add foreign key(plant_id,stock_movement_id) references stock_movement(plant_id,request_id);

-- Recover the match for in-flight shipments from the immutable order and its own catalog.
-- Previous receipts may already have been posted manually. Preserve those balances.
update external_shipment s
join production_order o on o.plant_id=s.plant_id and o.id=s.order_id
join plant p on p.id=s.plant_id
join (select m.group_id,lower(m.name) as label,min(cast(m.id as char)) as material,min(cast(m.unit_id as char)) as unit
      from item m join item u on u.id=m.unit_id and u.active
      where m.kind='material' and m.active group by m.group_id,lower(m.name) having count(*)=1) ref
  on ref.group_id=p.group_id and ref.label=lower(json_unquote(json_extract(o.pieces,concat('$[',s.piece_index,'].name'))))
set s.material_id=ref.material,s.material_unit=ref.unit;
