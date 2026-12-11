-- Dia na fábrica (A1-40, 11/12/2026): duas remessas da mesma venda no mesmo dia só se distinguiam pela quantidade. A
-- remessa passa a guardar quando foi registrada. As gravadas antes desta versão ficam sem a hora (nula), porque não se
-- sabe quando foram feitas; o padrão vale só para as novas, então a versão anterior da API continua gravando sem conhecer
-- a coluna (ADR 0011, M5). O gatilho de só inclusão não muda: a coluna nunca é atualizada.
alter table sale_dispatch add column recorded_at datetime(6) null;
alter table sale_dispatch modify column recorded_at datetime(6) null default utc_timestamp(6);
