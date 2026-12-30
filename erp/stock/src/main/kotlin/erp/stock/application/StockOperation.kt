package erp.stock.application

import erp.access.api.AuditedOperation

/** As operações do Estoque que vão para a auditoria do Acesso, pela chave gravada. */
enum class StockOperation(override val key: String) : AuditedOperation {
    STOCK_REVERSAL("stock.reverse"),

    /** Só nas linhas antigas da auditoria: o custo do inventário inicial virou o preço de Compras (Composição, 1.4). */
    STOCK_OPENING_COST_CHANGE("stock.opening-cost.change"),
}
