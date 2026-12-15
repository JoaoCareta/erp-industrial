-- Produtividade por setor (15/12/2026): o horário de trabalho da equipe, com vigência. Cada linha vale de `since` até a próxima
-- da mesma equipe e guarda o setor que a equipe tinha. `shifts` são os horários do dia (dias, entrada, saída e intervalo); a lista
-- vazia encerra as horas. Sem chave para a equipe nem para o setor: as horas passadas ficam quando a equipe é excluída, e as do
-- setor excluído ficam fora da leitura. A versão anterior da API não lê a tabela.
create table team_schedule (
    plant_id varchar(255) not null,
    team_id uuid not null,
    since date not null,
    sector_id varchar(255) not null,
    stations int not null,
    shifts longtext character set utf8mb4 collate utf8mb4_bin not null,
    primary key (team_id, since),
    key ix_team_schedule_plant (plant_id, since),
    constraint fk_team_schedule_plant foreign key (plant_id) references plant (id),
    constraint ck_team_schedule_stations check (stations between 1 and 999),
    constraint ck_team_schedule_shifts check (json_valid(shifts))
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;
