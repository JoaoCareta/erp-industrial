-- Excluir versão da ficha (ADR 0020): a versão excluída some das listas e o número dela não volta. O corpo publicado só é
-- apagado quando nenhuma OS o usa, e quem diz isso é a chave estrangeira da OS.
create table removed_publication (
    product_id uuid not null,
    version int not null,
    removed_at datetime(6) not null default utc_timestamp(6),
    actor_subject longtext not null,
    actor_issuer longtext not null,
    primary key (product_id, version),
    foreign key (product_id) references item (id)
) engine = InnoDB;

-- As publicações que a Engenharia oferece: todas, menos as excluídas. A condição existe só aqui.
create view current_publication as
select p.product_id,p.version,p.draft_id,p.actor,p.published_at,p.body,p.actor_issuer,p.actor_snapshot
    from publication p
    where not exists (select 1 from removed_publication r where r.product_id = p.product_id and r.version = p.version);

DELIMITER $$

create trigger removed_publication_append_only_update before update on removed_publication for each row
signal sqlstate '45000' set message_text = 'Versão excluída não volta'$$

-- A publicação continua imutável: só sai do banco a versão que já foi excluída pela Engenharia.
create or replace trigger immutable_publication_delete before delete on publication for each row
begin
    if not exists (select 1 from removed_publication where product_id = old.product_id and version = old.version) then
        signal sqlstate '45000' set message_text = 'Publicações são imutáveis';
    end if;
end$$

DELIMITER ;
