-- Auditoria P4.2: lançamentos, conferências, vendas e o histórico de acesso só aceitam inclusão.
-- Apagar é sempre recusado. Alterar só vale para as colunas de estado que o ERP mantém (baixa, cancelamento,
-- resolução, contador de negativas); o resto da linha é imutável. A correção é sempre um lançamento de estorno.
-- Testes que simulam dados legados removem e recriam estes triggers (ver LedgerRewrite nos testes).
DELIMITER $$

create trigger access_audit_append_only_delete before delete on access_audit for each row
    signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger access_audit_append_only_update before update on access_audit for each row
begin
    if not (old.result = 'denied'
        and old.id <=> new.id
        and old.occurred_at <=> new.occurred_at
        and old.actor <=> new.actor
        and old.issuer <=> new.issuer
        and old.actor_name <=> new.actor_name
        and old.group_id <=> new.group_id
        and old.plant_id <=> new.plant_id
        and old.action <=> new.action
        and old.target <=> new.target
        and old.result <=> new.result
        and old.reason <=> new.reason
        and old.ip <=> new.ip
        and old.correlation <=> new.correlation) then
        signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno';
    end if;
end$$

create trigger stock_movement_append_only_delete before delete on stock_movement for each row
    signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger stock_movement_append_only_update before update on stock_movement for each row
    signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger production_stage_report_append_only_delete before delete on production_stage_report for each row
    signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger production_stage_report_append_only_update before update on production_stage_report for each row
    signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger piece_movement_append_only_delete before delete on piece_movement for each row
    signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger piece_movement_append_only_update before update on piece_movement for each row
    signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger assembly_receipt_append_only_delete before delete on assembly_receipt for each row
    signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

-- A apropriação da conferência às separações é refeita na recontagem: só a quantidade muda.
create trigger assembly_receipt_append_only_update before update on assembly_receipt for each row
begin
    if not (old.plant_id <=> new.plant_id
        and old.order_id <=> new.order_id
        and old.separation_id <=> new.separation_id
        and old.receipt_id <=> new.receipt_id) then
        signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno';
    end if;
end$$

create trigger internal_receipt_append_only_delete before delete on internal_receipt for each row
    signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger internal_receipt_append_only_update before update on internal_receipt for each row
    signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger external_return_append_only_delete before delete on external_return for each row
    signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger external_return_append_only_update before update on external_return for each row
    signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger sale_dispatch_append_only_delete before delete on sale_dispatch for each row
    signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger sale_dispatch_append_only_update before update on sale_dispatch for each row
    signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger sale_return_event_append_only_delete before delete on sale_return_event for each row
    signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger sale_return_event_append_only_update before update on sale_return_event for each row
    signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger material_purchase_append_only_delete before delete on material_purchase for each row
    signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger material_purchase_append_only_update before update on material_purchase for each row
    signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger internal_consumption_append_only_delete before delete on internal_consumption for each row
    signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger internal_consumption_append_only_update before update on internal_consumption for each row
    signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger external_supplement_append_only_delete before delete on external_supplement for each row
    signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger external_supplement_append_only_update before update on external_supplement for each row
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
        and old.contract_unit <=> new.contract_unit
        and old.release_on_completion <=> new.release_on_completion) then
        signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno';
    end if;
end$$

DELIMITER ;
