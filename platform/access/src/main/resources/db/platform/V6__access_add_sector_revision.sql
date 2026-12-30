-- A revisão do setor (ADR 0043): quem salva manda a que a tela mostrava, e a segunda edição da mesma é recusada. O setor já
-- gravado, e o que a versão anterior da API ainda criar, começa em 1.
alter table sector add column revision int not null default 1;
