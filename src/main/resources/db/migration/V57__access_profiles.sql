-- Perfil: conjunto nomeado de permissões, editável pela administração. `unit` vale para a unidade inteira;
-- `sectors` vale só nos setores das equipes da pessoa (a equipe diz onde ela trabalha, o perfil diz o que pode fazer).
create table access_profile (
    id uuid primary key,
    plant_id varchar(255) not null,
    name varchar(128) not null,
    description varchar(255) not null default '',
    scope enum('unit','sectors') not null,
    revision int not null default 1,
    unique(plant_id,id),
    unique(plant_id,name),
    foreign key(plant_id) references plant(id)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;

create table access_profile_right (
    profile_id uuid not null,
    permission_key varchar(80) not null,
    primary key(profile_id,permission_key),
    foreign key(profile_id) references access_profile(id) on delete cascade
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;

alter table user_policy
    add column profile_id uuid,
    add constraint user_policy_profile foreign key(plant_id,profile_id) references access_profile(plant_id,id);

-- Perfis prontos em cada unidade existente; a administração ajusta ou exclui como quiser.
insert into access_profile(id,plant_id,name,description,scope)
select uuid(),p.id,d.name,d.description,d.scope from plant p cross join json_table('[
    ["Produção","Vê as OS do seu setor e aponta o que produziu. Sem custos.","sectors"],
    ["Encarregado de produção","Acompanha o setor: OS, Kanban, conferência de kits, peças e equipe. Não cria nem altera OS e não vê custos.","sectors"],
    ["Administrativo","Cria e altera OS, vê custos e preços, edita canais e comissões, compras, vendas e estoque. Não administra usuários.","unit"],
    ["Vendas","Acompanha OS e produção sem alterar, registra vendas e vê preços. Sem custos.","unit"]
]', '$[*]' columns(name varchar(128) path '$[0]', description varchar(255) path '$[1]', scope varchar(16) path '$[2]')) d;

insert into access_profile_right(profile_id,permission_key)
select a.id,k.permission_key from access_profile a join json_table('[
    ["Produção","orders.open"],["Produção","board.open"],["Produção","board.report"],

    ["Encarregado de produção","dashboard.open"],["Encarregado de produção","dashboard.data.people"],
    ["Encarregado de produção","team.open"],["Encarregado de produção","team.data.people"],
    ["Encarregado de produção","orders.open"],["Encarregado de produção","orders.report"],
    ["Encarregado de produção","orders.receive"],["Encarregado de produção","orders.data.people"],
    ["Encarregado de produção","board.open"],["Encarregado de produção","board.report"],
    ["Encarregado de produção","board.data.people"],
    ["Encarregado de produção","planning.open"],["Encarregado de produção","planning.write"],
    ["Encarregado de produção","planning.data.people"],
    ["Encarregado de produção","stock.open"],["Encarregado de produção","stock.data.people"],
    ["Encarregado de produção","outsourcing.open"],["Encarregado de produção","outsourcing.data.people"],

    ["Administrativo","orders.open"],["Administrativo","orders.create"],["Administrativo","orders.release"],
    ["Administrativo","orders.receive"],["Administrativo","orders.correct"],["Administrativo","orders.close"],
    ["Administrativo","orders.data.costs"],["Administrativo","orders.data.people"],
    ["Administrativo","board.open"],["Administrativo","board.data.costs"],["Administrativo","board.data.prices"],
    ["Administrativo","board.data.margin"],["Administrativo","board.data.people"],
    ["Administrativo","costs.open"],["Administrativo","costs.simulate"],["Administrativo","costs.write"],
    ["Administrativo","costs.data.costs"],["Administrativo","costs.data.prices"],["Administrativo","costs.data.margin"],
    ["Administrativo","team.open"],["Administrativo","team.data.people"],
    ["Administrativo","dashboard.open"],["Administrativo","dashboard.data.management"],
    ["Administrativo","dashboard.data.costs"],["Administrativo","dashboard.data.prices"],
    ["Administrativo","dashboard.data.people"],
    ["Administrativo","planning.open"],["Administrativo","planning.data.people"],
    ["Administrativo","outsourcing.open"],["Administrativo","outsourcing.write"],
    ["Administrativo","outsourcing.data.costs"],["Administrativo","outsourcing.data.prices"],
    ["Administrativo","outsourcing.data.people"],
    ["Administrativo","purchases.open"],["Administrativo","purchases.write"],
    ["Administrativo","purchases.data.prices"],["Administrativo","purchases.data.people"],
    ["Administrativo","sales.open"],["Administrativo","sales.write"],["Administrativo","sales.data.prices"],
    ["Administrativo","sales.data.margin"],["Administrativo","sales.data.people"],
    ["Administrativo","engineering.open"],["Administrativo","engineering.data.people"],
    ["Administrativo","stock.open"],["Administrativo","stock.write"],["Administrativo","stock.data.costs"],
    ["Administrativo","stock.data.people"],

    ["Vendas","orders.open"],["Vendas","orders.data.people"],
    ["Vendas","board.open"],["Vendas","board.data.people"],
    ["Vendas","dashboard.open"],["Vendas","dashboard.data.people"],
    ["Vendas","planning.open"],["Vendas","planning.data.people"],
    ["Vendas","outsourcing.open"],["Vendas","outsourcing.data.people"],
    ["Vendas","sales.open"],["Vendas","sales.write"],["Vendas","sales.data.prices"],
    ["Vendas","sales.data.margin"],["Vendas","sales.data.people"],
    ["Vendas","engineering.open"],["Vendas","engineering.data.people"],
    ["Vendas","stock.open"],["Vendas","stock.data.people"]
]', '$[*]' columns(profile varchar(128) path '$[0]', permission_key varchar(80) path '$[1]')) k on convert(k.profile using utf8mb4) collate utf8mb4_nopad_bin=a.name;
