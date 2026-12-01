create table item_photo (
    item_id uuid primary key,
    media_type varchar(16) not null check (media_type in ('image/png','image/jpeg')),
    image_data mediumblob not null,
    foreign key (item_id) references item(id) on delete cascade
) engine=InnoDB;
