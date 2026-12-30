package erp.stock.application

import erp.access.api.AuditedOperation

/** As operações do Estoque que vão para a auditoria do Acesso, pela chave gravada. */
enum class StockOperation(override val key: String) : AuditedOperation {
    STOCK_REVERSAL("stock.reverse"),

    /** O ajuste do estoque pelo administrador (ADR 0055), nos quatro saldos: o detalhe diz o item e de quanto para quanto. */
    STOCK_ADJUST("stock.adjust"),

    /** Só nas linhas antigas da auditoria: o custo do inventário inicial virou o preço de Compras. */
    STOCK_OPENING_COST_CHANGE("stock.opening-cost.change"),
}
