-- Dia na fábrica, A1-10: os perfis de demonstração da unidade inteira que corrigem a conferência também estornam o
-- apontamento. A demonstração roda depois da plataforma, então a cópia da plataforma (V9__access_add_board_reverse) não a
-- alcança numa instalação nova. Idempotente.
insert ignore into access_profile_right(profile_id,permission_key,plant_id)
    select r.profile_id,'board.reverse',r.plant_id from access_profile_right r
    join access_profile f on f.id = r.profile_id and f.scope = 'unit'
    where r.permission_key = 'orders.correct';
