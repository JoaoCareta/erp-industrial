-- Dia na fábrica, A1-10 (decisão de 11/12/2026): o estorno do apontamento ganha caixa própria, "Estornar apontamento"
-- (board.reverse), que vale por setor; antes ele vinha com "Corrigir conferência" (orders.correct), que só vale na unidade
-- inteira. Quem tinha a correção na unidade inteira (regra pessoal sem setor ou perfil da unidade) recebe o estorno na
-- unidade inteira, com a mesma decisão: ninguém perde o estorno. A correção num setor ou numa equipe não valia e não é
-- copiada. Idempotente: rodar de novo não muda nada.
insert ignore into person_rule(plant_id,account_id,permission_key,sector_id,decision)
    select plant_id,account_id,'board.reverse',null,decision from person_rule
    where permission_key = 'orders.correct' and sector_id is null;
insert ignore into access_profile_right(profile_id,permission_key,plant_id)
    select r.profile_id,'board.reverse',r.plant_id from access_profile_right r
    join access_profile f on f.id = r.profile_id and f.scope = 'unit'
    where r.permission_key = 'orders.correct';
