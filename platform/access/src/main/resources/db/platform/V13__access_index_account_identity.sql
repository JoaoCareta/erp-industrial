-- A conta é buscada pelo emissor e pelo sujeito a cada linha de histórico que mostra quem fez o registro. Com as duas colunas
-- em `longtext`, a chave única passava do limite do InnoDB (3072 bytes) e o MariaDB a criava em HASH, que só confere a
-- repetição: a busca lia todas as contas. O emissor tem o tamanho de `tenant.issuer`; o sujeito do Keycloak é um UUID (36). As
-- duas chaves cabem no limite (2812 e 2560 bytes) e voltam como índices comuns, com os mesmos nomes. Um valor maior que a
-- coluna faz a migração falhar, sem cortar nada. A versão anterior da API lê e grava igual.
alter table account
    modify issuer varchar(512) character set utf8mb4 collate utf8mb4_nopad_bin not null,
    modify subject varchar(191) character set utf8mb4 collate utf8mb4_nopad_bin not null,
    drop index issuer,
    drop index account_directory_login,
    add unique key issuer (issuer, subject),
    add unique key account_directory_login (issuer, directory_login);
