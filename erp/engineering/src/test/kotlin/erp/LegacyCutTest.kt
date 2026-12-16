package erp

import erp.engineering.adapters.SheetJson
import erp.engineering.domain.Conversion
import erp.engineering.domain.PartSheet
import erp.engineering.domain.PieceLine
import erp.engineering.domain.Sheet
import erp.engineering.domain.typed
import erp.shared.kernel.DomainError
import erp.shared.kernel.ParameterKind
import erp.shared.kernel.RouteStep
import erp.shared.kernel.StepParameter
import erp.shared.web.ValueJson
import erp.shared.web.keyedEnums
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import tools.jackson.module.kotlin.readValue
import java.math.BigDecimal

/** As fichas gravadas com o corte a laser do sistema dão os mesmos números depois que ele deixou de existir (ADR 0023). */
@Tag("unit")
class LegacyCutTest {
    private val json = JsonMapper.builder().addModule(KotlinModule.Builder().build()).addModule(ValueJson().kernelValues())
        .addModule(SheetJson().sheets()).keyedEnums().build()

    private val board = "5b1f6c1e-0000-4000-8000-000000000002"
    private val unit = "5b1f6c1e-0000-4000-8000-000000000003"

    /** O corpo como a tela antiga o gravava: a placa marcada ou a quantidade por peça, e o bloco do laser. */
    private fun part(input: String, thickness: String, perPlate: String, minutes: String, parameters: String = "") =
        json.readValue<PartSheet>(
            """{"inputs":[{"materialId":"$board","unitId":"$unit",$input}],"steps":[{"name":"Corte a Laser","sectorId":"corte-a-laser",""" +
                """"parameters":[$parameters],"cutting":true}],"stageMinutes":{},"thicknessMm":$thickness,"piecesPerPlate":$perPlate,""" +
                """"minutesPerCut":$minutes}""",
        )

    private val plate = """"perPiece":null,"step":null,"plate":true"""

    private fun line(quantity: Int, perPlate: Int, minutes: Int) = json.readValue<PieceLine>(
        """{"partId":"$board","quantity":$quantity,"steps":["Corte Laser","Limpeza","Emb. Parcial"],"thicknessMm":2.5,""" +
            """"piecesPerPlate":$perPlate,"piecesPerCut":${perPlate * 2},"minutesPerCut":$minutes}""",
    )

    private fun shown(minutes: Map<String, BigDecimal>) = minutes.mapValues { it.value.stripTrailingZeros().toPlainString() }

    /** Minutos por peça, consumo de 1.000 peças e o insumo como a OS o copia: o que forma o custo, a reserva e a baixa. */
    private fun numbers(sheet: PartSheet): List<Any?> {
        val use = sheet.published().single()
        val consumed = sheet.consumed(sheet.inputs.single(), BigDecimal("1000")).stripTrailingZeros().toPlainString()
        return listOf(
            shown(sheet.minutesPerPiece()).values.single(),
            consumed,
            use.step,
            use.perPiece?.toString(),
            use.piecesPerPlate,
            use.platesPerCut,
        )
    }

    /** As quatro fichas de produção de 15/12/2026, com os números que a versão anterior do sistema dava. */
    @Test fun theSheetsInProductionKeepTheirNumbers() {
        val strips = part(plate, "6", "237", "120")
        val front =
            part(
                """"perPiece":1,"step":null,"plate":false""",
                "2.5",
                "3",
                "11",
                """{"kind":"info","name":"Informações","text":"Atenção"}""",
            )
        val cover = part(plate, "2.5", "850", "45")
        val before = listOf(
            listOf("0.2531645569620253164556962025316456", "4.219409282700421940928270042194093", STEP, null, 237, 2),
            listOf("1.833333333333333333333333333333333", "1000", STEP, "1", null, null),
            listOf("0.02647058823529411764705882352941176", "1.176470588235294117647058823529412", STEP, null, 850, 2),
        )
        assertEquals(before, listOf(strips, front, cover).map(::numbers))
    }

    /** As onze peças da Vila Natalina 1 no formato antigo: quantidade por kit, peças por placa e minutos por corte. */
    @Test fun theVillageInTheOldFormatKeepsItsMinutes() {
        val pieces = listOf(
            listOf(2, 49, 57), listOf(2, 68, 57), listOf(1, 16, 93), listOf(1, 30, 95), listOf(1, 15, 57), listOf(1, 56, 94),
            listOf(1, 33, 60), listOf(1, 49, 93), listOf(1, 52, 74), listOf(1, 70, 80), listOf(2, 61, 54),
        )
        val minutes = pieces.map { (quantity, perPlate, perCut) -> line(quantity, perPlate, perCut).minutesPerKit() }
        assertEquals(List(11) { listOf("0", "0") }, minutes.map { shown(it).values.drop(1) })
        val cutting = listOf(
            "1.163265306122448979591836734693878", "0.8382352941176470588235294117647059", "2.90625", "1.583333333333333333333333333333333",
            "1.9", "0.8392857142857142857142857142857143", "0.9090909090909090909090909090909091", "0.9489795918367346938775510204081633",
            "0.7115384615384615384615384615384615", "0.5714285714285714285714285714285714", "0.8852459016393442622950819672131148",
        )
        assertEquals(cutting, minutes.map { shown(it).getValue("Corte Laser") })
    }

    private fun time(minutes: String, every: Int, name: String = "Tempo de corte") =
        StepParameter(ParameterKind.TIME, name, minutes = minutes.toBigDecimal(), every = every)

    private fun number(name: String, value: String) = StepParameter(ParameterKind.NUMBER, name, value = value.toBigDecimal())

    private fun PartSheet.parameters() = steps.single().parameters

    /** Minutos por corte e peças por placa viram o Tempo "a cada" 2 placas de peças; a espessura, um Número. */
    @Test fun theCutBecomesATimePerCycleAndTheThicknessANumber() {
        val strips = part(plate, "6", "237", "120")
        assertEquals(listOf(time("120", 474), number("Espessura (mm)", "6")), strips.parameters())
        strips.typed().validate()
    }

    /** A placa marcada vira o insumo que rende as peças por placa, de 2 em 2, consumido na etapa de corte. */
    @Test fun theCuttingPlateBecomesAnInputWithAYield() {
        val input = part(plate, "6", "237", "120").inputs.single()
        assertEquals(listOf(null, 237, 2, STEP), listOf(input.perPiece, input.piecesPerUnit, input.unitsPerCycle, input.step))
        val chosen = part(""""perPiece":null,"step":"$STEP","plate":true""", "null", "33", "57").inputs.single()
        assertEquals(listOf(33, STEP), listOf(chosen.piecesPerUnit, chosen.step))
        val plain = part(""""perPiece":1,"step":null,"plate":false""", "2.5", "3", "11").inputs.single()
        assertEquals(listOf(BigDecimal.ONE, null, null, null), listOf(plain.perPiece, plain.piecesPerUnit, plain.unitsPerCycle, plain.step))
    }

    /** Só um dos dois (minutos ou peças por placa) não fazia conta: fica guardado como Número, com o mesmo nome. */
    @Test fun halfACutIsKeptAsNumbersWithoutATime() {
        val pieces = """"perPiece":1,"step":null,"plate":false"""
        assertEquals(listOf(number("Minutos por corte", "57")), part(pieces, "null", "null", "57").parameters())
        assertEquals(listOf(number("Peças por placa", "33")), part(pieces, "null", "33", "null").parameters())
        assertEquals(emptyList<StepParameter>(), part(pieces, "null", "null", "null").parameters())
        val perCut = json.readValue<PieceLine>("""{"partId":"$board","quantity":1,"steps":["Corte"],"piecesPerCut":66}""")
        assertEquals(listOf(number("Peças por corte", "66")), perCut.steps.single().parameters)
    }

    /** Com o bloco completo, o minuto antigo da etapa de corte já ficava de fora; sem ele, continua valendo. */
    @Test fun theOldMinutesOfTheCuttingStepLeaveWithTheWholeBlock() {
        fun sheet(cut: String) = json.readValue<PartSheet>(
            """{"inputs":[],"steps":["Corte","Pintura"],"stageMinutes":{"Corte":9,"Pintura":2}$cut}""",
        )
        assertEquals(setOf("Pintura"), sheet(""","piecesPerPlate":33,"minutesPerCut":57""").stageMinutes.keys)
        assertEquals(setOf("Corte", "Pintura"), sheet(""","piecesPerPlate":33""").stageMinutes.keys)
    }

    /** O parâmetro que o cliente já tinha com o mesmo nome fica; o traduzido ganha " (laser)". */
    @Test fun aParameterOfTheClientWithTheSameNameStays() {
        val own = """{"kind":"number","name":"tempo de Corte","value":4},{"kind":"number","name":"Espessura (mm)","value":5}"""
        val sheet = part(plate, "6", "237", "120", own)
        val expected = listOf(
            number("tempo de Corte", "4"),
            number("Espessura (mm)", "5"),
            time("120", 474, "Tempo de corte (laser)"),
            number("Espessura (mm) (laser)", "6"),
        )
        assertEquals(expected, sheet.parameters())
    }

    /** A linha antiga guarda o tempo por kit: 57 min por corte de 98, a 2 por kit, são 57 min a cada 49 kits. */
    @Test fun theLineCountsTheCycleInKits() {
        assertEquals(listOf(time("57", 49), number("Espessura (mm)", "2.5")), line(2, 49, 57).steps.first().parameters)
        // 98 não divide por 3: os minutos do ciclo se multiplicam, e o tempo por kit fica exato.
        assertEquals(time("171", 98), line(3, 49, 57).steps.first().parameters.first())
        val converted = Conversion.partSheet(line(2, 49, 57))
        assertEquals(time("57", 98), converted.steps.first().parameters.first())
        // Só a capacidade por corte, sem dobrar.
        val old = json.readValue<PieceLine>(
            """{"partId":"$board","quantity":2,"steps":["Pintura","Corte"],"piecesPerCut":10,"minutesPerCut":3}""",
        )
        assertEquals(listOf(emptyList(), listOf(time("3", 5))), old.steps.map { it.parameters })
    }

    /** A etapa de corte é a marcada pelo setor, mesmo sem "corte" no nome; sem marca, a que cita corte ou laser, ou a primeira. */
    @Test fun theTimeGoesToTheStepTheOldRuleChose() {
        fun step(vararg steps: String) = json.readValue<PieceLine>(
            """{"partId":"$board","quantity":1,"steps":[${steps.joinToString()}],"piecesPerPlate":10,"minutesPerCut":4}""",
        ).steps.single { it.parameters.isNotEmpty() }.name
        assertEquals("Chapa", step("\"Recorte\"", """{"name":"Chapa","cutting":true}""", """{"name":"Fresa","cutting":true}"""))
        assertEquals("Laser CNC", step("\"Lixa\"", "\"Laser CNC\"", "\"Corte\""))
        assertEquals("Recorte", step("\"Lixa\"", "\"Recorte\""))
        assertEquals("Pintura", step("\"Pintura\"", "\"Lixa\""))
    }

    /** O que a aba antiga manda errado é recusado pelas regras de hoje, nunca aceito sem a placa nem derrubado. */
    @Test fun aBrokenOldSheetIsRefusedByTheCurrentRules() {
        fun problem(sheet: PartSheet) = assertThrows<DomainError.Invalid> { sheet.validate() }.message
        val either = "Insumo 1: informe a quantidade por peça ou o rendimento"
        assertEquals(either, problem(part(plate, "null", "null", "null")))
        assertEquals(either, problem(part(""""perPiece":1,"step":null,"plate":true""", "null", "33", "null")))
        assertEquals("Peça: em a cada, use de 1 a 100000 na etapa $STEP", problem(part(plate, "null", "0", "57")))
        assertEquals("Peça: em a cada, use de 1 a 100000 na etapa $STEP", problem(part(plate, "null", "2147483647", "57")))
        val none = json.readValue<PartSheet>("""{"inputs":[],"steps":[],"piecesPerPlate":33,"minutesPerCut":57}""")
        assertEquals("Inclua de 1 a 50 etapas", problem(none))
        val zero = Sheet(listOf(line(0, 49, 57)), emptyList())
        assertEquals(
            "Peça 1: confira a quantidade e use de 1 a 50 etapas",
            assertThrows<DomainError.Invalid> { zero.validate() }.message,
        )
    }

    /** A ficha sem nada do laser é lida como está, também com a etapa que o setor marcava. */
    @Test fun aSheetWithoutTheOldCutIsReadAsItIs() {
        val sheet =
            part(
                """"piecesPerUnit":237,"unitsPerCycle":2""",
                "null",
                "null",
                "null",
                """{"kind":"time","name":"Tempo","minutes":120,"every":474}""",
            )
        assertEquals(listOf(RouteStep(STEP, "corte-a-laser", listOf(time("120", 474, "Tempo")))), sheet.steps)
        assertEquals(listOf(237, 2, null), sheet.inputs.single().let { listOf(it.piecesPerUnit, it.unitsPerCycle, it.step) })
        assertEquals(sheet, json.readValue<PartSheet>(json.writeValueAsString(sheet)))
    }

    private companion object {
        const val STEP = "Corte a Laser"
    }
}
