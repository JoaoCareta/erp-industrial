-- Terceiro dia (12/12/2026, Q1-11): "Encerrar com a perda" libera o lote pelas peças devolvidas, que podem ser menos que as
-- enviadas. O encerramento é um registro próprio e só de inclusão, com o autor como em todo registro do módulo: um por lote
-- (a chave única), com o id do comando de encerrar, que a repetição idempotente reconhece. O lote é liberado como na
-- conclusão normal: `release_date` é o dia do clique e `release_event` a última devolução que trouxe peças (a chave estrangeira
-- para `external_return` continua valendo), então o lançamento da Gestão tem o mesmo id de um lote concluído e nunca lança duas
-- vezes. A visão de lançamentos passa a lançar a soma das devolvidas do lote (nos lotes completos é igual à quantidade enviada,
-- então nada muda neles) e o saldo pendente do lote por conclusão já liberado é zero. Só acrescenta: a versão anterior da API
-- continua válida (ADR 0011, M5). As visões mantêm as colunas: a leitura do Painel não muda.
create table external_closure (
  plant_id varchar(255) not null,
  id uuid not null,
  shipment_id uuid not null,
  closed_on date not null,
  actor_subject longtext not null,
  actor_issuer longtext not null,
  primary key (plant_id, id),
  unique key ix_external_closure_shipment (plant_id, shipment_id),
  constraint fk_external_closure_shipment foreign key (plant_id, shipment_id) references external_shipment (plant_id, id)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;

create trigger external_closure_append_only_delete before delete on external_closure for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno';

create trigger external_closure_append_only_update before update on external_closure for each row
signal sqlstate '45000' set message_text = 'Lançamento só aceita inclusão; corrija por estorno';

create or replace view outsourcing_management_posting as
select s.plant_id,'outsourcing' as metric,s.release_event as id,s.id as source_id,cast(null as uuid) as dispatch_id,'release' as kind,
       s.release_date as event_date,
       concat(s.partner,' · OS-',lpad(o.number,greatest(4,char_length(o.number)),'0')) as label,
       (select coalesce(sum(r.returned),0) from external_return r where r.plant_id=s.plant_id and r.shipment_id=s.id) as quantity,
       s.unit_price,
       s.unit_price*(select coalesce(sum(r.returned),0) from external_return r where r.plant_id=s.plant_id and r.shipment_id=s.id) as amount
from external_shipment s join order_label o on o.plant_id=s.plant_id and o.id=s.order_id where s.release_event is not null;

create or replace view external_lot_balance as
select s.plant_id,s.id,s.order_id,s.plant_lot_number as lot_number,s.partner,s.contract_unit,s.quantity,
       coalesce(r.delivered,0) as delivered,coalesce(r.lost,0) as lost,
       if(s.release_on_completion and s.release_date is not null,0,
          s.quantity-coalesce(r.delivered,0)-if(s.release_on_completion,0,coalesce(r.lost,0))) as pending
from external_shipment s left join
    (select plant_id,shipment_id,sum(returned) as delivered,sum(lost) as lost from external_return group by plant_id,shipment_id) r
    on r.plant_id=s.plant_id and r.shipment_id=s.id;
