// Экспертиза сервисом foresight (КОНЦЕПЦИЯ §3.5, этап Эк). orbita спрашивает,
// foresight оценивает, orbita записывает: значение карточки ложится в поле
// записи, источник — «экспертиза». Пока карточку не решили люди, источник
// весит как допущение. foresight не подключён — запрос ждёт со словами.
package orbita.api

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import orbita.ai.api.Sourcing
import orbita.api.internal.Expertise
import orbita.api.internal.ExpertiseClient
import orbita.api.internal.ExpertiseRefused
import orbita.api.internal.ExpertiseRoutes
import orbita.api.internal.SourceRoutes
import orbita.api.internal.V2Router
import orbita.kernel.TestDbV2
import orbita.kernel.api.Area
import orbita.kernel.api.Channel
import orbita.kernel.api.KernelFactory
import orbita.kernel.api.Provenance
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ExpertiseTest {
    private val mapper = ObjectMapper()
    private val store = KernelFactory.entityStore(TestDbV2.conn, mapper)
    private val links = KernelFactory.linkRegistry(TestDbV2.conn)
    private val проект = "PJ-9811"
    private val область = Area.Project(проект)
    private val п = Provenance(Channel.MANUAL, "chernov")
    private val источники = SourceRoutes(store, links, канон = { _, _ -> null }, mapper = mapper)

    /** foresight на проводе: что ушло, что вернётся. */
    private inner class Foresight : ExpertiseClient {
        val отправлено = mutableListOf<JsonNode>()
        val исходы = mutableListOf<JsonNode>()
        var карточка: JsonNode? = null
        var отказ: ExpertiseRefused? = null
        override fun submit(request: JsonNode): JsonNode {
            отказ?.let { throw it }
            отправлено.add(request)
            return mapper.createObjectNode().put("id", "F-1").put("status", "screening")
        }
        override fun card(id: String): JsonNode? = карточка
        override fun escalate(id: String, floor: Int, reason: String): JsonNode = mapper.createObjectNode()
        override fun outcome(id: String, body: JsonNode): JsonNode { исходы.add(body); return mapper.createObjectNode() }
    }

    private fun служба(клиент: ExpertiseClient?) = Expertise(
        store, mapper, клиент,
        правка = { p, код, поля, _, _ ->
            val e = store.byCode(Area.Project(p), код)!!
            val д = e.doc.deepCopy<ObjectNode>(); поля.properties().forEach { (к, в) -> д.set<JsonNode>(к, в) }
            store.update(e.id, д, п)
            V2Router.Ответ(200, mapper.createObjectNode().put("code", код))
        },
        источник = { p, тело -> источники.handle("POST", "/v2/sources", mapOf("project" to p), тело.toString(), null) },
    )

    private fun вызов(м: ExpertiseRoutes, метод: String, путь: String, тело: String? = null): JsonNode =
        м.handle(метод, путь, mapOf("project" to проект), тело, orbita.api.api.Actor("chernov", "Чернов Д.", setOf("lead")))!!.body

    @BeforeTest
    fun чисто() {
        TestDbV2.очистить()
        store.create(
            "MC-T", "mission_class", Area.Library, null,
            mapper.readTree(
                """{"code":"MC-T","name":"полигон лунохода","prompt_context":"виртуальный полигон отработки шасси","recommended_shelves":[],"default_constraints":[],"mandatory_models":[],
                    "expertise":[{"role":"technology","title":"технологии","focus":"TRL","scales":["trl","risk"]},
                                 {"role":"cost","title":"стоимость","focus":"CER","scales":["cost","schedule"]},
                                 {"role":"critic","title":"критик","focus":"опора","scales":[]}]}""",
            ),
            п,
        )
        store.create(проект, "project", область, "1", mapper.createObjectNode().put("name", "Полигон").put("mission_class", "MC-T"), п)
        store.create("KDP-A", "gate", область, "1", mapper.createObjectNode().put("key", "KDP-A").put("kind", "phase").put("planned_date", "2027-06-01"), п)
        store.create("TECH-1", "technology", область, "10", mapper.createObjectNode().put("name", "модель реголита в реальном времени").put("trl_current", 3), п)
        store.create("CE-1", "cost_estimate", область, "12", mapper.readTree("""{"scope":"project","method":"rom"}"""), п)
    }

    private val trl = """{"object":"TECH-1","question_class":"trl","question":"Какой TRL у модели реголита в реальном времени для полигона?"}"""

    @Test
    fun `foresight не подключён — запрос ждёт со словами, значение остаётся допущением`() {
        val м = ExpertiseRoutes(служба(null), mapper)
        val з = вызов(м, "POST", "/v2/expertise", trl)
        assertEquals("draft", з.path("state").asText())
        assertTrue("foresight не подключён" in з.path("note").asText())
        assertFalse(вызов(м, "GET", "/v2/expertise").path("connected").asBoolean())
        assertEquals("KDP-A", з.path("horizon").path("gate").asText(), "без точки — ближайшая")
    }

    @Test
    fun `запрос уходит с ролями профиля и меткой, карточка переносится, люди делают её основанием`() {
        val f = Foresight()
        val м = ExpertiseRoutes(служба(f), mapper)
        val з = вызов(м, "POST", "/v2/expertise", trl)
        assertEquals("sent", з.path("state").asText(), з.toString())
        val ушло = f.отправлено.single()
        assertEquals(listOf("technology", "critic"), ушло.path("roles").map { it.path("role").asText() }, "роли профиля по шкале trl и критик")
        assertEquals("L1", ушло.path("level").asText(), "без материалов данные проекта — внутренние")
        assertTrue("полигон отработки шасси" in ушло.path("context_open").asText())
        assertEquals(3, ушло.path("current").path("trl").asInt(), "текущее значение записи уходит с запросом")
        val код = з.path("code").asText()

        assertFailsWith<IllegalStateException>("без карточки переносить нечего") { вызов(м, "POST", "/v2/expertise/$код/apply") }
        f.карточка = mapper.readTree("""{"version":1,"status":"screening","value":{"trl":4,"ad2":5,"years_to_trl6":{"min":2,"max":4}},
            "dissent":[{"role":"critic","position":"аналог из робототехники переносится плохо"}],"check_first":["стенд с реголитом"]}""")
        val к = вызов(м, "POST", "/v2/expertise/$код/refresh")
        assertEquals("screening", к.path("state").asText())
        assertTrue("TRL 4, трудность повышения AD2 5, до TRL 6 2–4 лет · оценка агентов" in к.path("card").path("summary").asText(), к.toString())
        вызов(м, "POST", "/v2/expertise/$код/apply")
        assertEquals(4, store.byCode(область, "TECH-1")!!.doc.path("trl_current").asInt(), "значение карточки — в поле записи")
        val ист = Sourcing.records(store, проект).getValue("TECH-1")
        assertEquals(Sourcing.EXPERTISE_PENDING, Sourcing.state(links, store.byCode(область, "TECH-1")!!, ист), "оценка агентов — ещё допущение")

        f.карточка = mapper.readTree("""{"version":2,"status":"decided","value":{"trl":5}}""")
        вызов(м, "POST", "/v2/expertise/$код/refresh")
        вызов(м, "POST", "/v2/expertise/$код/apply")
        val техн = store.byCode(область, "TECH-1")!!
        assertEquals(5, техн.doc.path("trl_current").asInt())
        val состояние = Sourcing.state(links, техн, Sourcing.records(store, проект).getValue("TECH-1"))
        assertEquals(Sourcing.EXPERTISE, состояние)
        assertTrue(Sourcing.grounded(состояние), "решено людьми — основание")

        val исход = вызов(м, "POST", "/v2/expertise/$код/outcome", """{"value":{"trl":5},"source":"протокол стендовых испытаний ПИ-12"}""")
        assertTrue(исход.path("outcome").path("sent").asBoolean())
        assertEquals("протокол стендовых испытаний ПИ-12", f.исходы.single().path("source").asText())
        assertFailsWith<IllegalStateException>("исход один") { вызов(м, "POST", "/v2/expertise/$код/outcome", """{"value":{"trl":6},"source":"ещё"}""") }
    }

    @Test
    fun `диапазон стоимости — в оценку, нет данных — не ноль`() {
        val f = Foresight()
        val м = ExpertiseRoutes(служба(f), mapper)
        val код = вызов(м, "POST", "/v2/expertise", """{"object":"CE-1","question_class":"cost","question":"Сколько стоит полигон до KDP-B?","unit":"млн ₽"}""").path("code").asText()
        f.карточка = mapper.readTree("""{"version":1,"status":"with_experts","value":{"no_data":true}}""")
        вызов(м, "POST", "/v2/expertise/$код/refresh")
        assertFailsWith<IllegalStateException>("«нет данных» не переносится нулём") { вызов(м, "POST", "/v2/expertise/$код/apply") }
        f.карточка = mapper.readTree("""{"version":2,"status":"with_experts","value":{"min":120,"likely":160,"max":240,"unit":"млн ₽"}}""")
        вызов(м, "POST", "/v2/expertise/$код/refresh")
        вызов(м, "POST", "/v2/expertise/$код/apply")
        val диапазон = store.byCode(область, "CE-1")!!.doc.path("range")
        assertEquals(120.0, диапазон.path("min").asDouble()); assertEquals(240.0, диапазон.path("max").asDouble())
        assertEquals("млн ₽", диапазон.path("unit").asText())
    }

    @Test
    fun `закрытые материалы не уходят, отказ foresight — словами, ошибки запроса — до сети`() {
        store.create("SD-1", "material", область, "2", mapper.createObjectNode().put("title", "отчёт ДСП").put("classification", "dsp"), п)
        val f = Foresight()
        val м = ExpertiseRoutes(служба(f), mapper)
        val закрытый = вызов(м, "POST", "/v2/expertise", trl)
        assertEquals("L2", закрытый.path("level").asText())
        assertEquals("draft", закрытый.path("state").asText())
        assertTrue("из контура не уходят" in закрытый.path("note").asText())
        assertTrue(f.отправлено.isEmpty())

        store.byCode(область, "SD-1")!!.let { store.update(it.id, (it.doc.deepCopy<ObjectNode>()).put("classification", "open"), п) }
        f.отказ = ExpertiseRefused(402, "потолок стоимости запроса")
        val отказ = вызов(м, "POST", "/v2/expertise", trl)
        assertEquals("declined", отказ.path("state").asText())
        assertTrue("потолок стоимости" in отказ.path("note").asText())

        assertFailsWith<IllegalArgumentException> { вызов(м, "POST", "/v2/expertise", """{"object":"TECH-1","question_class":"feasibility","question":"Дотянет ли модель до реального времени?"}""") }
        assertFailsWith<IllegalArgumentException> { вызов(м, "POST", "/v2/expertise", """{"object":"CE-1","question_class":"cost","question":"Сколько стоит полигон?"}""") }
        assertFailsWith<IllegalArgumentException> { вызов(м, "POST", "/v2/expertise", """{"object":"KDP-A","question_class":"risk","question":"Насколько рискованна точка?"}""") }
    }
}
