-- C2 (decisão de 04/12/2026): "Apontar produção" em Ordens de produção (orders.report) sai do catálogo de permissões;
-- o apontamento só existe no Kanban (board.report). Regras pessoais, equipes e perfis que ainda guardam a chave a perdem,
-- para que a próxima edição deles não seja recusada por chave fora do catálogo. A chave não liberava nada sem a rota
-- `?view=orders`, que também saiu: ninguém perde acesso. Idempotente: rodar de novo não apaga nada.
delete from person_rule where permission_key = 'orders.report';
delete from access_team_right where permission_key = 'orders.report';
delete from access_profile_right where permission_key = 'orders.report';
