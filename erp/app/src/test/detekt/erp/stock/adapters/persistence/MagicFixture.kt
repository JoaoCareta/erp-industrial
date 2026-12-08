package erp.stock.adapters.persistence

/** Exemplo ruim do `detektLayersSelfTest`: um lote escrito à mão no repositório; o índice de coluna 3 passa. */
class MagicFixture {
    fun batches(ids: List<Int>, column: (Int) -> Int) = ids.chunked(250).map { column(3) }
}
