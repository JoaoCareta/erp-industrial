alter table account
    add column directory_login varchar(128),
    add column removed_at datetime(6),
    add unique key account_directory_login (issuer, directory_login);

create table user_policy (
    plant_id varchar(255) not null,
    account_id uuid not null,
    administrator boolean not null default false,
    revision int not null default 1,
    primary key(plant_id,account_id),
    foreign key(plant_id) references plant(id),
    foreign key(account_id) references account(id)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;

create table person_rule (
    plant_id varchar(255) not null,
    account_id uuid not null,
    permission_key varchar(80) not null,
    sector_id varchar(255),
    decision enum('allow','deny') not null,
    sector_scope varchar(256) as (if(sector_id is null,'0',concat('1',sector_id))) persistent,
    unique(plant_id,account_id,permission_key,sector_scope),
    foreign key(plant_id,account_id) references user_policy(plant_id,account_id) on delete cascade,
    foreign key(plant_id,sector_id) references sector(plant_id,id)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;

create table access_team (
    id uuid primary key,
    plant_id varchar(255) not null,
    sector_id varchar(255) not null,
    name varchar(128) not null,
    revision int not null default 1,
    unique(plant_id,id),
    unique(plant_id,sector_id,name),
    foreign key(plant_id,sector_id) references sector(plant_id,id)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;

create table access_team_member (
    plant_id varchar(255) not null,
    team_id uuid not null,
    account_id uuid not null,
    primary key(plant_id,team_id,account_id),
    foreign key(plant_id,team_id) references access_team(plant_id,id) on delete cascade,
    foreign key(plant_id,account_id) references user_policy(plant_id,account_id) on delete cascade
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;

create table access_team_right (
    team_id uuid not null,
    permission_key varchar(80) not null,
    primary key(team_id,permission_key),
    foreign key(team_id) references access_team(id) on delete cascade
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;
