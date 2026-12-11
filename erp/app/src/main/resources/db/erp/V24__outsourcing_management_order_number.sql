-- Varredura (11/12/2026, A13): a Gestão do Painel mostrava a OS da liberação do lote como "OS 4", e as outras telas como
-- "OS-0004". A visão passa a escrever o número como elas: quatro dígitos com zeros à esquerda, sem cortar o número maior.
-- Mesmas colunas: a leitura do Painel não muda (ADR 0011).
create or replace view outsourcing_management_posting as
select s.plant_id,'outsourcing' as metric,s.release_event as id,s.id as source_id,cast(null as uuid) as dispatch_id,'release' as kind,
       s.release_date as event_date,
       concat(s.partner,' · OS-',lpad(o.number,greatest(4,char_length(o.number)),'0')) as label,
       s.quantity,s.unit_price,s.quantity*s.unit_price as amount
from external_shipment s join order_label o on o.plant_id=s.plant_id and o.id=s.order_id where s.release_event is not null;
