-- Varredura V18: o setor guarda a chave do pedido que o criou. Só o reenvio desse pedido devolve o setor; outro pedido com
-- o mesmo nome é recusado. Os setores que já existem ficam sem chave.
alter table sector add column request_key uuid default null;
