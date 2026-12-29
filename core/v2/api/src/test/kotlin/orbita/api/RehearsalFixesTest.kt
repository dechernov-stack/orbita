// Находки Н3–Н5 репетиции ведения 28.12 (отчёт РЕПЕТИЦИЯ-ВЕДЕНИЯ-2026-12-28).
//
// Н3: типовые ограничения класса черновиком сцену 5 не закрывают — РП их
// принимает, и принятое остаётся типовым. Н4: нужда с носителями в поле
// схемы `stakeholders` связывается с ними, как с `owners`. Н5: формулировка
// в словах отказа обрезается по слову и с многоточием.
package orbita.api

import com.fasterxml.jackson.databind.ObjectMapper
import orbita.api.api.Actor
import orbita.api.internal.V2Router
import orbita.kernel.TestDbV2
import orbita.kernel.api.Area
import orbita.kernel.api.Channel
import orbita.kernel.api.KernelFactory
import orbita.kernel.api.Provenance
import orbita.kernel.api.сокращённо
import orbita.library.api.LibraryFactory
import orbita.process.api.ProcessFactory
import orbita.readiness.api.ReadinessFactory
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RehearsalFixesTest {
    private val mapper = ObjectMapper()
    private val store = KernelFactory.entityStore(TestDbV2.conn, mapper)
    private val links = KernelFactory.linkRegistry(TestDbV2.conn)
    private val шаблон = mapper.readTree(TestDbV2.repoRoot.resolve("docs/tz/v2/полки-порождённые/ШАБЛОН-ФАЗЫ-PRE-A-NASA.json").toFile())
    private val проект = "PJ-9812"
    private val область = Area.Project(проект)
    private val п = mapOf("project" to проект)
    private val рп = Actor("chernov", "Чернов Д.", setOf("lead"))
    private val оценщик = ReadinessFactory.gateEvaluator(store, links, scenesDone = { emptySet() }, gatesPassed = { emptySet() })

    private fun router(): V2Router {
        val движок = ProcessFactory.engine(
            template = { шаблон }, evaluator = оценщик,
            passedGates = { mutableSetOf() }, gatePlan = { emptyMap() },
        )
        return V2Router(
            store, links, движок, LibraryFactory.shelves(store) { шаблон },
            orbita.knowledge.api.KnowledgeFactory.intake(store, links, mapper),
            orbita.formulation.api.FormulationFactory.formulation(store, links), mapper,
        )
    }

    @BeforeTest
    fun чисто() {
        TestDbV2.очистить()
        // Класс миссии с типовыми рамками на полке — как MC-EO на стенде.
        val полка = Provenance(Channel.SHELF, "поставка")
        store.create("EO-C-01", "constraint", Area.Library, null, mapper.createObjectNode().put("statement", "масса КА не более 150 кг").put("type", "technical"), полка)
        store.create("EO-C-02", "constraint", Area.Library, null, mapper.createObjectNode().put("statement", "орбита солнечно-синхронная").put("type", "technical"), полка)
        store.create("MC-EO", "mission_class", Area.Library, null, mapper.readTree("""{"name":"ДЗЗ","default_constraints":["EO-C-01","EO-C-02"]}"""), полка)
        router().handle("POST", "/v2/projects", emptyMap(), """{"name":"Репетиция","code":"$проект","mission_class":"MC-EO","author":"Чернов Д."}""")
    }

    @Test
    fun `Н3 — типовые рамки класса сцену 5 сами не закрывают, принятые закрывают и остаются типовыми`() {
        assertEquals(2, store.list(область, "constraint").size, "рамки класса предзаполнены")
        val причина = assertNotNull(оценщик.why(проект, "constraints_min:1"))
        assertTrue("типовые класса не просмотрены (2)" in причина, причина)

        val r = router()
        val безАвтора = assertFailsWith<IllegalArgumentException> {
            r.handle("POST", "/v2/constraints/accept", п, """{"codes":["EO-C-01"]}""", рп)
        }
        assertTrue("кто принимает" in безАвтора.message.orEmpty())
        val ответ = r.handle("POST", "/v2/constraints/accept", п, """{"codes":["EO-C-01"],"author":"Чернов Д."}""", рп)!!
        assertEquals(200, ответ.code, ответ.body.toString())
        assertEquals(1, ответ.body.path("accepted").asInt())
        val принятое = store.byCode(область, "EO-C-01")!!
        assertEquals("accepted", принятое.status)
        assertEquals(Channel.SHELF, принятое.provenance.channel, "принятое остаётся типовым")
        assertEquals("масса КА не более 150 кг", принятое.doc.path("statement").asText(), "содержание не тронуто")
        assertNull(оценщик.why(проект, "constraints_min:1"), "принятое типовое закрывает сцену 5")

        val повтор = r.handle("POST", "/v2/constraints/accept", п, """{"codes":["EO-C-01"],"author":"Чернов Д."}""", рп)!!
        assertEquals(0, повтор.body.path("accepted").asInt())
        assertEquals(1, повтор.body.path("already").asInt())

        // Правленое типовое — тоже просмотрено: правка на месте ставит провенанс человека.
        r.handle("PATCH", "/v2/entities/EO-C-02", п, """{"fields":{"statement":"орбита ССО 500–600 км"},"author":"Чернов Д."}""", рп)
        assertNull(оценщик.why(проект, "constraints_min:2"))
    }

    @Test
    fun `Н4 — носители нужды полем stakeholders связываются, как owners`() {
        val r = router()
        r.handle("POST", "/v2/stakeholders", п, """{"name":"МЧС России","role":"customer","interest":"паводки","author":"Чернов Д."}""", рп)
        r.handle("POST", "/v2/stakeholders", п, """{"name":"Росгидромет","role":"consumer","interest":"данные","author":"Чернов Д."}""", рп)
        val ответ = r.handle("POST", "/v2/needs", п, """{"statement":"снимок зоны паводка за 2 часа","stakeholders":["SK-0001","SK-0002"],"author":"Чернов Д."}""", рп)!!
        assertEquals(201, ответ.code, ответ.body.toString())
        val нужда = store.list(область, "need").single()
        val носители = links.to(нужда.id, "owns").map { store.byId(it.from)!!.code }.sorted()
        assertEquals(listOf("SK-0001", "SK-0002"), носители, "связь owns заведена по полю stakeholders")
        assertEquals(2, нужда.doc.path("stakeholders").size())

        val чужой = assertFailsWith<IllegalArgumentException> {
            r.handle("POST", "/v2/needs", п, """{"statement":"x","stakeholders":["SK-0099"],"author":"Чернов Д."}""", рп)
        }
        assertTrue("SK-0099" in чужой.message.orEmpty(), "неизвестный носитель — отказ словами, а не молчание")
    }

    @Test
    fun `Н5 — формулировка обрезается по слову и с многоточием`() {
        val цель = "Доставлять снимок зоны паводка потребителю не позднее 2 часов после запроса"
        val коротко = цель.сокращённо()
        assertEquals("Доставлять снимок зоны паводка потребителю не позднее 2…", коротко)
        assertTrue(коротко.length <= 61)
        assertEquals("короткая", "короткая".сокращённо())
        assertEquals("а".repeat(60) + "…", "а".repeat(80).сокращённо(), "слово длиннее предела — по пределу")
    }
}
