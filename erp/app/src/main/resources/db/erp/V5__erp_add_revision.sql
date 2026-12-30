-- A revisão do cadastro da Engenharia, da máquina e da preventiva (ADR 0043): quem salva manda a que a tela mostrava, e a
-- segunda edição da mesma é recusada. O registro já gravado, e o que a versão anterior da API ainda criar, começa em 1.
alter table item add column revision int not null default 1;
alter table machine add column revision int not null default 1;
alter table machine_plan add column revision int not null default 1;
