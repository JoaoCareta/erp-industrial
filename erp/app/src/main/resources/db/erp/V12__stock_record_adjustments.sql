-- O ajuste do estoque (ADR 0055): o administrador diz quanto há de verdade, e a diferença vira um lançamento do próprio saldo.

-- Matéria-prima e produto intermediário: um tipo a mais no razão, com o sinal da diferença. O gatilho do físico já o soma.
alter table stock_movement
    drop constraint stock_movement_kind,
    add constraint ck_stock_movement_kind check (
        kind in ('opening','receipt','internal') and quantity > 0 and source_id is null and order_id is null and report_id is null
        or kind = 'adjustment' and quantity <> 0 and source_id is null and order_id is null and report_id is null
        or kind = 'reversal' and quantity < 0 and source_id is not null and order_id is null and report_id is null
        or kind = 'consumption' and quantity < 0 and source_id is null and order_id is not null and report_id is not null
        or kind = 'return' and quantity > 0 and source_id is not null and order_id is not null and report_id is not null);

-- Produto acabado: a soma das diferenças, para mais ou para menos. O inventário inicial (`opening`) não muda. A versão anterior da
-- API não conhece a coluna, e nela o ajuste vale zero.
alter table finished_stock
    add column adjusted bigint not null default 0,
    drop constraint CONSTRAINT_1,
    drop constraint ck_finished_stock_bundle,
    add constraint ck_finished_stock_balance check (
        opening >= 0 and produced >= 0 and sold >= 0 and bundle_separated >= 0 and bundle_used >= 0
        and sold + bundle_used <= opening + produced + adjusted);

create table finished_adjustment (
    sequence_id bigint not null auto_increment primary key,
    plant_id varchar(255) not null,
    request_id uuid not null,
    product_id uuid not null,
    previous bigint not null,
    target bigint not null,
    actor_issuer longtext not null,
    actor_subject longtext not null,
    occurred_at datetime(6) not null default utc_timestamp(6),
    unique key ix_finished_adjustment_request (plant_id, request_id),
    key ix_finished_adjustment_page (plant_id, product_id, sequence_id),
    constraint fk_finished_adjustment_stock foreign key (plant_id, product_id) references finished_stock (plant_id, product_id),
    constraint ck_finished_adjustment_target check (target >= 0 and target <> previous)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;

create view finished_adjustment_author as
select m.*, case when coalesce(a.removed,false) then concat(a.name,' (Removido)') else a.name end as display_actor
from finished_adjustment m left join account_display a on a.issuer=m.actor_issuer and a.subject=m.actor_subject;

DELIMITER $$

-- Na mesma instrução e na mesma transação do ajuste, como o físico do material.
create trigger finished_adjustment_into_stock after insert on finished_adjustment for each row
update finished_stock set adjusted = adjusted + new.target - new.previous
    where plant_id = new.plant_id and product_id = new.product_id$$

create trigger finished_adjustment_append_only_delete before delete on finished_adjustment for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

create trigger finished_adjustment_append_only_update before update on finished_adjustment for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno'$$

DELIMITER ;
