-- E-mail da pessoa, espelhado do diretório: é para ele que vai o link de "Esqueceu sua senha?".
alter table account add column email varchar(254) null;
