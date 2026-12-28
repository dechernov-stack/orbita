// Вариант концепции по осям профиля миссии (КОНЦЕПЦИЯ-ВЕДУЩИЙ-И-ПРОФИЛИ-МИССИЙ
// §3.2, этап Э2): род миссии, где строя нет, — полигон лунохода — заводит
// варианты своими осями той же формой, что и группировка. Оси, перечни и
// единицы сверяет маршрут; подгруппа строя выводится только у орбитальных осей.
package orbita.api

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import orbita.api.internal.ModelRoutes
import orbita.kernel.TestDbV2
import orbita.kernel.api.Area
import orbita.kernel.api.Channel
import orbita.kernel.api.KernelFactory
import orbita.kernel.api.Provenance
import orbita.models.api.ModelsFactory
import orbita.programmatics.api.ProgrammaticsFactory
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConceptVariantTest {
    private val mapper = ObjectMapper()
    private val store = KernelFactory.entityStore(TestDbV2.conn, mapper)
    private val links = KernelFactory.linkRegistry(TestDbV2.conn)
    private val п = Provenance(Channel.MANUAL, "Чернов Д.")
    private val маршруты = ModelRoutes(
        store, ModelsFactory.models(store, mapper), ModelsFactory.variants(store),
        ModelsFactory.impact(store, links), ProgrammaticsFactory.programmatics(store, mapper), mapper,
    )

    private fun проект(код: String, класс: String?) {
        val паспорт = mapper.createObjectNode().put("name", "проект $код").put("standard", "NASA-7120")
        класс?.let { паспорт.put("mission_class", it) }
        store.create(код, "project", Area.Project(код), "1", паспорт, п)
    }

    private fun вызов(method: String, path: String, project: String, body: String? = null): JsonNode =
        маршруты.handle(method, path, mapOf("project" to project), body)!!.body

    @BeforeTest
    fun чисто() {
        TestDbV2.очистить()
        store.create(
            "MC-ROVER", "mission_class", Area.Library, null,
            mapper.readTree(
                """{"code":"MC-ROVER","name":"виртуальный полигон лунохода","recommended_shelves":[],"default_constraints":[],"mandatory_models":[],
                    "trade_space":[
                      {"axis":"terrain","name":"модель грунта","unit":"1","values":["regolith_loose","regolith_compact","rock_field"]},
                      {"axis":"fidelity","name":"достоверность модели","unit":"1","values":["kinematic","dynamic","hil"]},
                      {"axis":"area","name":"площадь полигона","unit":"m2"}]}""",
            ),
            п,
        )
        проект("PJ-ROVER", "MC-ROVER")
        проект("PJ-OLD", null)
    }

    @Test
    fun `оси — из профиля проекта, без класса — орбитальные`() {
        val луноход = вызов("GET", "/v2/variants/axes", "PJ-ROVER")
        assertTrue(луноход.path("from_profile").asBoolean())
        assertEquals(listOf("terrain", "fidelity", "area"), луноход.path("axes").map { it.path("axis").asText() })
        val старый = вызов("GET", "/v2/variants/axes", "PJ-OLD")
        assertFalse(старый.path("from_profile").asBoolean())
        assertEquals("pattern", старый.path("axes").first().path("axis").asText())
    }

    @Test
    fun `полигон лунохода заводит вариант своими осями — без строя и без подгрупп`() {
        val код = маршруты.handle(
            "POST", "/v2/variants", mapOf("project" to "PJ-ROVER"),
            """{"name":"V1 · динамика на рыхлом реголите","working":true,"author":"Чернов Д.",
                "parameters":[{"axis":"terrain","value":"regolith_loose"},{"axis":"fidelity","value":"dynamic"},{"axis":"area","value":400}]}""",
        )!!.body.path("code").asText()
        val вариант = store.byCode(Area.Project("PJ-ROVER"), код)!!
        assertEquals("m2", вариант.doc.path("parameters").first { it.path("axis").asText() == "area" }.path("unit").asText(), "единица оси дописана")
        assertTrue(вариант.doc.path("subgroups").isMissingNode, "строя у полигона нет — подгруппа не выдумана")
    }

    @Test
    fun `чужая ось, значение вне перечня, нечисло и чужая единица — отказ словами`() {
        fun отказ(параметры: String, слово: String) {
            val о = assertFailsWith<IllegalArgumentException> {
                маршруты.handle("POST", "/v2/variants", mapOf("project" to "PJ-ROVER"), """{"name":"плохой","working":false,"parameters":$параметры}""")
            }
            assertTrue(о.message.orEmpty().contains(слово), "в отказе нет «$слово»: ${о.message}")
        }
        отказ("""[{"axis":"altitude","value":550}]""", "ось «altitude» не из профиля миссии")
        отказ("""[{"axis":"terrain","value":"sand"}]""", "не из перечня")
        отказ("""[{"axis":"area","value":"большая"}]""", "нужно число")
        отказ("""[{"axis":"area","value":400,"unit":"km2"}]""", "единица «km2»")
        отказ("""[{"axis":"terrain","value":"rock_field"},{"axis":"terrain","value":"regolith_loose"}]""", "названа дважды")
    }

    @Test
    fun `проект без класса — орбитальные оси выводят подгруппу строя, как до Э2`() {
        val код = маршруты.handle(
            "POST", "/v2/variants", mapOf("project" to "PJ-OLD"),
            """{"name":"V1 · Walker","working":true,"parameters":[{"axis":"pattern","value":"walker_delta"},{"axis":"altitude","value":550},
                {"axis":"inclination","value":82},{"axis":"planes","value":4},{"axis":"per_plane","value":6}]}""",
        )!!.body.path("code").asText()
        val подгруппа = store.byCode(Area.Project("PJ-OLD"), код)!!.doc.path("subgroups").first()
        assertEquals("walker_delta", подгруппа.path("pattern").asText())
        assertEquals(6, подгруппа.path("per_plane").asInt())
    }

    @Test
    fun `профиль проекта маршрутом — экрану и ведущему`() {
        val луноход = вызов("GET", "/v2/profile", "PJ-ROVER")
        assertEquals("MC-ROVER", луноход.path("mission_class").asText())
        assertEquals(3, луноход.path("trade_space").size())
        assertEquals(0, луноход.path("analyses").size(), "засорения орбиты у полигона нет")
        val старый = вызов("GET", "/v2/profile", "PJ-OLD")
        assertTrue(старый.path("mission_class").isNull)
        assertTrue(старый.path("note").asText().contains("не выбран класс"))
    }
}
