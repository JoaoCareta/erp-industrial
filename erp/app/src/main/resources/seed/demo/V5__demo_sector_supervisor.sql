-- Dia na fábrica, A1-09: o "Encarregado de produção" de demonstração é um perfil por setor, onde conferir kits, planejar,
-- terceiros e estoque não valem (só valem na unidade inteira). A descrição deixa de prometer a conferência de kits, e o
-- perfil ganha o estorno do apontamento, que vale no setor. As chaves que não valem no setor ficam guardadas: a próxima
-- edição do perfil pela tela as tira. Idempotente.
update access_profile
    set description = 'Acompanha o setor: OS, Kanban com apontamento e estorno do apontamento, e equipe. Não cria nem altera OS e não vê custos.'
    where name = 'Encarregado de produção' and scope = 'sectors'
        and description = 'Acompanha o setor: OS, Kanban, conferência de kits, peças e equipe. Não cria nem altera OS e não vê custos.';
insert ignore into access_profile_right(profile_id,permission_key,plant_id)
    select id,'board.reverse',plant_id from access_profile where name = 'Encarregado de produção' and scope = 'sectors';
