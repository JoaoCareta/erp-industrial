-- Terceiro dia (12/12/2026, Q1-11): "Encerrar com a perda" libera o lote pelas peças devolvidas, que podem ser menos que as
-- enviadas. A visão de lançamentos da Gestão passa a lançar a soma das devolvidas do lote (nos lotes completos é igual à
-- quantidade enviada, então nada muda neles), e o saldo pendente do lote por conclusão já liberado é zero.
-- `release_event` era sempre o id da última devolução (chave estrangeira para `external_return`); no encerramento com a perda
-- é o id do comando de encerrar (que a repetição idempotente reconhece), não o de uma devolução. A chave estrangeira sai, o que
-- só afrouxa a regra (a versão anterior da API continua gravando a última devolução, ADR 0011, M5); o domínio garante a origem.
-- As visões mantêm as colunas: a leitura do Painel não muda.
alter table external_shipment drop foreign key external_shipment_ibfk_4;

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
