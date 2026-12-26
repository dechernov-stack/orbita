// Проверка качества шага (ЗАДАНИЕ-ПРОВЕРКА-КАЧЕСТВА-ШАГА): правила сцены —
// без модели; роли-линзы — один вызов через службу (кэш по содержимому),
// мнение роли — совет, держит только противоречие; изменилось содержимое —
// проход ролей устарел.
package orbita.ai

import com.fasterxml.jackson.databind.ObjectMapper
import orbita.ai.api.AiFactory
import orbita.ai.api.Answer
import orbita.ai.api.Transport
import orbita.ai.internal.SceneQuality
import orbita.kernel.api.Area
import orbita.kernel.api.Channel
import orbita.kernel.api.Provenance
import java.time.LocalDate
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class QualityTest {
    private val mapper = ObjectMapper()
    private val store = ПамятьПоля()
    private val проект = "PJ-8060"
    private val область = Area.Project(проект)
    private val п = Provenance(Channel.MANUAL, "Чернов Д.")
    private val сегодня = LocalDate.parse("2026-12-26")

    private var вызовов = 0
    private var ответ = """{"findings":[]}"""
    private val транспорт = Transport { _, _, _, _ -> вызовов += 1; Answer(ответ, "модель", 100, 50) }
    private fun проверка() = SceneQuality(store, null, AiFactory.service(store, транспорт, mapper), mapper, { сегодня })

    @BeforeTest
    fun проект() {
        store.create(проект, "project", область, "1", mapper.createObjectNode().put("name", "Качество"), п)
    }

    private fun замысел(горизонт: String) = store.create(
        "IN-0001", "intent", область, "2",
        mapper.createObjectNode().put("for_whom", "судовладельцы СМП").put("what", "телеметрия судов")
            .put("where", "Северный морской путь").put("horizon", горизонт).put("accepted_by", "Чернов Д."),
        п, status = "accepted",
    )

    private fun сторона(код: String, имя: String, роль: String) = store.create(
        код, "stakeholder", область, "3", mapper.createObjectNode().put("name", имя).put("role", роль), п,
    )

    private fun цель(код: String, год: Int, единица: String?) = store.create(
        код, "goal", область, "4",
        mapper.createObjectNode().put("statement", "покрытие трассы").put("year", год)
            .also { д -> д.putObject("measure").put("op", ">=").put("value", 95).also { м -> единица?.let { м.put("unit", it) } } },
        п,
    )

    @Test
    fun `замысел без года в горизонте держит, без документа — совет`() {
        замысел("в обозримом будущем")
        val находки = проверка().rules(проект, "2")
        assertTrue(находки.any { it.severity == "blocking" && "годом" in it.text })
        assertTrue(находки.any { it.kind == "basis" && it.severity == "advice" })
        assertEquals("rework", проверка().view(проект, "2").verdict)
    }

    @Test
    fun `сторон без заказчика держит, нет регулятора и оператора — совет`() {
        сторона("SH-0001", "Росморречфлот", "regulator")
        сторона("SH-0002", "Атомфлот", "operator")
        val находки = проверка().rules(проект, "3")
        assertTrue(находки.any { it.severity == "blocking" && "заказчик" in it.text })
        val совет = находки.single { it.kind == "completeness" && it.severity == "advice" && "обычно" in it.text }
        assertTrue("потребитель" in совет.text && "регулятор" !in совет.text)
        сторона("SH-0003", "Минтранс России", "customer")
        assertFalse(проверка().rules(проект, "3").any { it.severity == "blocking" })
    }

    @Test
    fun `цель без единицы и с прошедшим сроком держит, позже горизонта — совет`() {
        замысел("к 2033 году")
        цель("GO-0001", 2030, null)
        цель("GO-0002", 2025, "%")
        цель("GO-0003", 2035, "%")
        val находки = проверка().rules(проект, "4")
        assertTrue(находки.any { it.target == "GO-0001" && it.severity == "blocking" && "единицы" in it.text })
        assertTrue(находки.any { it.target == "GO-0002" && it.kind == "contradiction" && it.severity == "blocking" })
        assertTrue(находки.any { it.target == "GO-0003" && it.kind == "contradiction" && it.severity == "advice" })
    }

    @Test
    fun `роли — один вызов, мнение — совет, противоречие держит, повтор из кэша, правка — устарело`() {
        сторона("SH-0001", "Минтранс России", "customer")
        ответ = """{"findings":[
          {"lens":"regulation","kind":"completeness","severity":"blocking","text":"нет держателя частот","question":"кто выдаёт частотное присвоение для ИСЗ на СМП?"},
          {"lens":"critic","kind":"contradiction","severity":"blocking","text":"заказчик — ведомство, но платит оператор","target":"SH-0001"},
          {"lens":"выдумка","kind":"странное","severity":"advice","text":"мнение без роли"}]}"""
        val вид = проверка().runLenses(проект, "3", "Чернов Д.")
        assertEquals(1, вызовов)
        val линзы = вид.findings.filter { it.source == "lens" }
        assertEquals("advice", линзы.single { it.lens == "regulation" }.severity, "мнение роли — совет, даже если она сказала «держит»")
        assertEquals("кто выдаёт частотное присвоение для ИСЗ на СМП?", линзы.single { it.lens == "regulation" }.question)
        assertEquals("blocking", линзы.single { it.lens == "critic" }.severity, "противоречие держит")
        assertEquals("other_view", линзы.single { "мнение без роли" in it.text }.kind)
        assertEquals(null, линзы.single { "мнение без роли" in it.text }.lens, "неизвестная роль не подставляется")
        assertEquals("rework", вид.verdict)
        assertEquals(1, store.list(область, "quality_check").size)

        проверка().runLenses(проект, "3", "Чернов Д.")
        assertEquals(1, вызовов, "то же содержимое — ответ из журнала, оплаты нет")

        сторона("SH-0002", "Атомфлот", "operator")
        val после = проверка().view(проект, "3")
        assertTrue(после.lensStale, "содержимое изменилось — проход ролей устарел")
        assertTrue(после.findings.none { it.source == "lens" }, "устаревшие находки ролей не держат вердикт")
    }

    @Test
    fun `в пустой сцене проверять нечего`() {
        assertEquals("none", проверка().view(проект, "3").verdict)
        assertTrue(проверка().rules(проект, "4").isEmpty())
    }
}
