-- Base do reset (ADR 0036): os gatilhos de erp, por último. O reset carrega os dados antes deles, porque os
-- gatilhos de inclusão recalculam a numeração da unidade e o grupo.
DELIMITER $$

create trigger assembly_receipt_append_only_delete before delete on assembly_receipt for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger assembly_receipt_append_only_update before update on assembly_receipt for each row
begin
    if not (old.plant_id <=> new.plant_id
        and old.order_id <=> new.order_id
        and old.separation_id <=> new.separation_id
        and old.receipt_id <=> new.receipt_id) then
        signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno';
    end if;
end$$

create trigger assembly_separation_append_only_delete before delete on assembly_separation for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger assembly_separation_append_only_update before update on assembly_separation for each row
begin
    if not (old.plant_id <=> new.plant_id
        and old.order_id <=> new.order_id
        and old.id <=> new.id
        and old.quantity <=> new.quantity
        and old.created_at <=> new.created_at
        and old.actor_issuer <=> new.actor_issuer
        and old.actor_subject <=> new.actor_subject) then
        signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno';
    end if;
end$$

create trigger bundle_component_append_only_delete before delete on bundle_component for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger bundle_component_append_only_update before update on bundle_component for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger external_closure_append_only_delete before delete on external_closure for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger external_closure_append_only_update before update on external_closure for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger external_return_append_only_delete before delete on external_return for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger external_return_append_only_update before update on external_return for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger external_shipment_append_only_delete before delete on external_shipment for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger external_shipment_append_only_update before update on external_shipment for each row
begin
    if not (old.plant_id <=> new.plant_id
        and old.id <=> new.id
        and old.order_id <=> new.order_id
        and old.piece_index <=> new.piece_index
        and old.partner <=> new.partner
        and old.shipped <=> new.shipped
        and old.quantity <=> new.quantity
        and old.unit_price <=> new.unit_price
        and old.actor_subject <=> new.actor_subject
        and old.actor_issuer <=> new.actor_issuer
        and old.material_id <=> new.material_id
        and old.material_unit <=> new.material_unit
        and old.lot_number <=> new.lot_number
        and old.plant_lot_number <=> new.plant_lot_number
        and old.order_number <=> new.order_number
        and old.contract_unit <=> new.contract_unit
        and old.release_on_completion <=> new.release_on_completion) then
        signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno';
    end if;
end$$

create trigger external_shipment_plant_lot_number before insert on external_shipment for each row
begin
    declare locked varchar(255);
    select id into locked from plant where id = new.plant_id for update;
    set new.plant_lot_number =
        (select coalesce(max(plant_lot_number), 0) + 1 from external_shipment where plant_id = new.plant_id);
end$$

create trigger external_supplement_append_only_delete before delete on external_supplement for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger external_supplement_append_only_update before update on external_supplement for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger finished_kit_loss_append_only_delete before delete on finished_kit_loss for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger finished_kit_loss_append_only_update before update on finished_kit_loss for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger finished_kit_receipt_append_only_delete before delete on finished_kit_receipt for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger finished_kit_receipt_append_only_update before update on finished_kit_receipt for each row
begin
    if not (old.plant_id <=> new.plant_id
        and old.order_id <=> new.order_id
        and old.request_id <=> new.request_id
        and old.quantity <=> new.quantity
        and old.actor_name <=> new.actor_name
        and old.actor_subject <=> new.actor_subject
        and old.actor_issuer <=> new.actor_issuer
        and old.received_at <=> new.received_at) then
        signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno';
    end if;
end$$

-- A publicação continua imutável: só sai do banco a versão que já foi excluída pela Engenharia.
create trigger immutable_publication_delete before delete on publication for each row
begin
    if not exists (select 1 from removed_publication where product_id = old.product_id and version = old.version) then
        signal sqlstate '45000' set message_text = 'Publicações são imutáveis';
    end if;
end$$

create trigger immutable_publication_update before update on publication for each row
signal sqlstate '45000' set message_text = 'Publicações são imutáveis'$$

create trigger internal_consumption_append_only_delete before delete on internal_consumption for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger internal_consumption_append_only_update before update on internal_consumption for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger internal_receipt_append_only_delete before delete on internal_receipt for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger internal_receipt_append_only_update before update on internal_receipt for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger item_photo_group before insert on item_photo for each row
set new.group_id = (select group_id from item where id = new.item_id)$$

create trigger kit_correction_append_only_delete before delete on kit_correction for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger kit_correction_append_only_update before update on kit_correction for each row
begin
    if not (old.plant_id <=> new.plant_id
        and old.order_id <=> new.order_id
        and old.id <=> new.id
        and old.receipt_id <=> new.receipt_id
        and old.revision <=> new.revision
        and old.prior <=> new.prior
        and old.counted <=> new.counted
        and old.reason <=> new.reason
        and old.actor_subject <=> new.actor_subject
        and old.actor_issuer <=> new.actor_issuer
        and old.created_at <=> new.created_at) then
        signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno';
    end if;
end$$

create trigger machine_maintenance_append_only_delete before delete on machine_maintenance for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger machine_maintenance_append_only_update before update on machine_maintenance for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger machine_maintenance_reversal_append_only_delete before delete on machine_maintenance_reversal for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger machine_maintenance_reversal_append_only_update before update on machine_maintenance_reversal for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger material_purchase_append_only_delete before delete on material_purchase for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger material_purchase_append_only_update before update on material_purchase for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger piece_movement_append_only_delete before delete on piece_movement for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger piece_movement_append_only_update before update on piece_movement for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger product_sale_append_only_delete before delete on product_sale for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger product_sale_append_only_update before update on product_sale for each row
begin
    if not (old.plant_id <=> new.plant_id
        and old.request_id <=> new.request_id
        and old.product_id <=> new.product_id
        and old.sale_date <=> new.sale_date
        and old.channel <=> new.channel
        and old.quantity <=> new.quantity
        and old.unit_price <=> new.unit_price
        and old.actor_subject <=> new.actor_subject
        and old.actor_issuer <=> new.actor_issuer
        and old.created_at <=> new.created_at
        and old.legacy <=> new.legacy
        and old.channel_id <=> new.channel_id
        and old.reference_price <=> new.reference_price) then
        signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno';
    end if;
end$$

create trigger production_closure_material_append_only_delete before delete on production_closure_material for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger production_closure_material_append_only_update before update on production_closure_material for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger production_order_plant_number before insert on production_order for each row
begin
    declare locked varchar(255);
    declare grp varchar(255);
    select id, group_id into locked, grp from plant where id = new.plant_id for update;
    set new.group_id = grp;
    set new.plant_number = (select coalesce(max(plant_number), 0) + 1 from production_order where plant_id = new.plant_id);
end$$

create trigger production_report_material_append_only_delete before delete on production_report_material for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger production_report_material_append_only_update before update on production_report_material for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger production_report_reversal_append_only_delete before delete on production_report_reversal for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger production_report_reversal_append_only_update before update on production_report_reversal for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger production_report_worked_fix_append_only_delete before delete on production_report_worked_fix for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger production_report_worked_fix_append_only_update before update on production_report_worked_fix for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger production_stage_report_append_only_delete before delete on production_stage_report for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger production_stage_report_append_only_update before update on production_stage_report for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger removed_publication_append_only_update before update on removed_publication for each row
signal sqlstate '45000' set message_text = 'Versão excluída não volta'$$

create trigger sale_dispatch_append_only_delete before delete on sale_dispatch for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger sale_dispatch_append_only_update before update on sale_dispatch for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger sale_inspection_reversal_append_only_delete before delete on sale_inspection_reversal for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger sale_inspection_reversal_append_only_update before update on sale_inspection_reversal for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger sale_return_event_append_only_delete before delete on sale_return_event for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger sale_return_event_append_only_update before update on sale_return_event for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger stock_account_group before insert on stock_account for each row
set new.group_id = (select group_id from plant where id = new.plant_id)$$

create trigger stock_movement_append_only_delete before delete on stock_movement for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger stock_movement_append_only_update before update on stock_movement for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

DELIMITER ;
