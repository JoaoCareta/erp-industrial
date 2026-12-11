-- Dia na fábrica (11/12/2026, A2-28): o histórico de peças mostrava cada lançamento sem data nem pessoa. A visão dá o nome de
-- quem lançou como as outras visões de autor (kit_correction_author), com "(Removido)" para a conta removida; o movimento de
-- sistema sem conta fica sem nome.
-- Só acrescenta: a versão anterior da API continua válida (ADR 0011, M5).
create view piece_movement_author as
select m.*, case when coalesce(a.removed,false) then concat(a.name,' (Removido)') else a.name end as display_actor
from piece_movement m left join account_display a on a.issuer=m.actor_issuer and a.subject=m.actor_subject;
