package erp.production.domain

import erp.production.api.Consumption
import erp.shared.kernel.Quantity
import erp.shared.kernel.conflict
import erp.shared.kernel.ensureNoConflict

/**
 * Conferência do encerramento (Economia). Os apontamentos já baixaram o material inteiro da OS; o encerramento só pede a **perda**
 * de cada material, uma baixa a mais que soma em Excesso. A **sobra** é a reserva restante, que volta ao livre. Cada perda vira
 * uma linha com previsto zero e real igual à perda, na ordem dos materiais da OS; o material omitido não gera linha.
 */
object ClosureMaterials {
    fun of(order: ProductionOrder, losses: List<Consumption>): List<ReportMaterial> {
        val listed = losses.map { it.materialId }
        ensureNoConflict(listed.size == listed.toSet().size) { "Material repetido no encerramento" }
        if (listed.any { id -> order.materials.none { it.materialId == id } }) conflict("Material ausente na ficha da OS")
        val lost = losses.associate { it.materialId to it.quantity }
        return order.materials.mapNotNull { material ->
            lost[material.materialId]?.let { ReportMaterial(material.materialId, Quantity.ZERO, it) }
        }
    }
}
