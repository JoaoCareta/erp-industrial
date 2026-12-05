-- C3 (decisão de 04/12/2026): "Nomes dos responsáveis" (*.data.people) sai do catálogo de Planejamento, Terceiros e
-- Compras, cujas telas não mostram autor. Regras pessoais, equipes e perfis que ainda guardam essas chaves as perdem,
-- para que a próxima edição deles não seja recusada por chave fora do catálogo. Ninguém perde acesso: gravar passa a
-- exigir só os campos que restam no módulo. Idempotente: rodar de novo não apaga nada.
delete from person_rule where permission_key in ('planning.data.people', 'outsourcing.data.people', 'purchases.data.people');
delete from access_team_right where permission_key in ('planning.data.people', 'outsourcing.data.people', 'purchases.data.people');
delete from access_profile_right where permission_key in ('planning.data.people', 'outsourcing.data.people', 'purchases.data.people');