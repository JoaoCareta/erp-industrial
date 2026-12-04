-- Callback do Flyway, sem checksum: roda na conexão de cada migração, antes dela. O servidor de produção cria
-- bancos com utf8mb4_uca1400_ai_ci; a V49 criou item_photo sem collation e a V68 falhou com errno 150. Alterar o
-- banco atual também atualiza a collation da sessão, que é a usada pelas tabelas novas.
alter database character set utf8mb4 collate utf8mb4_nopad_bin;
