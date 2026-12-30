-- O saldo de material fica gravado (ADR 0046): o físico na conta, somado pelo próprio lançamento, e o que resta de cada
-- reserva numa coluna calculada. A leitura do saldo não soma mais o razão inteiro.
alter table stock_account add column physical decimal(18,6) not null default 0;

DELIMITER $$

-- Na mesma instrução e na mesma transação do lançamento, venha ele de onde vier, inclusive da versão anterior da API.
create trigger stock_movement_physical after insert on stock_movement for each row
update stock_account set physical = physical + new.quantity
    where plant_id = new.plant_id and material_id = new.material_id$$

DELIMITER ;

-- Depois do gatilho, para um lançamento feito no meio não ficar de fora. A conta sem lançamento fica em zero; lançamento sem
-- conta não existe (stock_movement_ibfk_1). Uma soma que não coubesse na coluna pararia a migração, em vez de gravar outro
-- número.
update stock_account a
    join (select plant_id, material_id, sum(quantity) as total from stock_movement group by plant_id, material_id) ledger
        on ledger.plant_id = a.plant_id and ledger.material_id = a.material_id
    set a.physical = ledger.total;

alter table stock_reservation
    add column remaining decimal(18,6) generated always as (quantity - consumed - relinquished) stored,
    add key ix_stock_reservation_remaining_material (plant_id, remaining, material_id);

-- As baixas de uma janela, pela data.
alter table stock_movement add key ix_stock_movement_kind_occurred_at (plant_id, kind, occurred_at);
