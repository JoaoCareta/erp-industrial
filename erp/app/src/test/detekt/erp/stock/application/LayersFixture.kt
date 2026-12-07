package erp.stock.application

/** Exemplo ruim do `detektLayersSelfTest`: um serviço que decide em vez de chamar a regra do domínio. */
class LayersFixture {
    fun decides(a: Int, b: Int, c: Boolean): String {
        if (a > b && b > 0 && c) return "a"
        if (a < 0) return "b"
        return if (c) "c" else "d"
    }
}
