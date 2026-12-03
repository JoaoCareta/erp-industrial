-- Auditoria P4.5: conta, equipe e perfil removidos deixam a ficha completa (membros, direitos, regras) guardada.
-- A remoção continua tirando o efeito na hora; a ficha fica nesta tabela, que só aceita inclusão.
create table removed_record (
    sequence_id bigint auto_increment primary key,
    kind enum('account','team','profile') not null,
    plant_id varchar(255) null,
    record_id uuid not null,
    removed_at datetime(6) not null default (utc_timestamp(6)),
    snapshot json not null,
    index removed_record_lookup (kind, record_id)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;

DELIMITER $$
create trigger removed_record_append_only_delete before delete on removed_record for each row
    signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger removed_record_append_only_update before update on removed_record for each row
    signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$
DELIMITER ;
