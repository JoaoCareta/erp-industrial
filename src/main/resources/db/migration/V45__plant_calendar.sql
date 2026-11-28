-- A missing override retains the São Paulo calendar used by existing plants.
create table plant_calendar (
    plant_id varchar(255) primary key,
    time_zone varchar(100) not null,
    foreign key(plant_id) references plant(id)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_nopad_bin;
