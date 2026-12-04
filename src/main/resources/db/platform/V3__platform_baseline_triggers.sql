-- Baseline do corte (ADR 0011): os gatilhos de platform, por último. O corte carrega os dados antes deles,
-- porque os gatilhos de inclusão recalculam a numeração da unidade e o grupo.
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

create trigger access_profile_right_plant before insert on access_profile_right for each row
set new.plant_id = (select plant_id from access_profile where id = new.profile_id)$$

create trigger removed_record_append_only_delete before delete on removed_record for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger removed_record_append_only_update before update on removed_record for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

DELIMITER ;
