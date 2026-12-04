-- Uma linha por grupo que a publicação de ficha trava antes de ler o catálogo. Duas publicações do mesmo grupo nunca
-- correm juntas, então nenhuma delas deixa de ver a outra ao conferir ciclos entre fichas.
create table catalog_lock (
    group_id varchar(255) primary key,
    foreign key (group_id) references business_group(id)
);
