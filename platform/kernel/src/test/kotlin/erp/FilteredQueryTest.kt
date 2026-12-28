package erp

import erp.shared.kernel.FilteredQuery
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** Volta ao 10/10, 1.6: a consulta paginada por chave só leva os filtros que têm valor, na ordem do texto. */
@Tag("unit")
class FilteredQueryTest {
    @Test fun onlyTheFiltersWithAValueEnterTheTextAndTheArguments() {
        val (sql, args) = FilteredQuery("select * from t where plant_id=?", "f")
            .and("a=?", null)
            .and("b=?", 2)
            .before("x,y", null)
            .andAll("(c or d=?)", listOf("c", "d"))
            .page("x desc,y desc", 101)
        assertEquals("select * from t where plant_id=? and b=? and (c or d=?) order by x desc,y desc limit ?", sql)
        assertEquals(listOf<Any>("f", 2, "c", "d", 101), args.toList())
        val (bare, none) = FilteredQuery("select 1").page("id", 1)
        assertEquals("select 1 order by id limit ?" to listOf<Any>(1), bare to none.toList())
    }

    @Test fun thePositionAfterThePreviousPageAlsoLimitsTheFirstColumn() {
        val (sql, args) = FilteredQuery(
            "select * from t where plant_id=?",
            "f",
        ).before("x,y,id", listOf(1, 2, 3)).page("x desc,y desc,id desc", 101)
        assertEquals("select * from t where plant_id=? and x<=? and (x,y,id)<(?,?,?) order by x desc,y desc,id desc limit ?", sql)
        assertEquals(listOf<Any>("f", 1, 1, 2, 3, 101), args.toList())
    }
}
