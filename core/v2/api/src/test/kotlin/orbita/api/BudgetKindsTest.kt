// Бюджеты рода миссии (этап Э2б): у полигона лунохода сводится не масса КА,
// а своё — время прогона сценария. Свой вид называет профиль миссии с ключами
// параметров узлов; запись бюджета сверяет вид с видами проекта; свёртка идёт
// по ключам профиля.
package orbita.api

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import orbita.api.internal.ArchRoutes
import orbita.api.internal.ModelRoutes
import orbita.architecture.api.ArchitectureFactory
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
import kotlin.test.assertTrue

class BudgetKindsTest {
    private val mapper = ObjectMapper()
    private val store = KernelFactory.entityStore(TestDbV2.conn, mapper)
    private val links = KernelFactory.linkRegistry(TestDbV2.conn)
    private val проект = "PJ-RB"
    private val область = Area.Project(проект)
    private val п = Provenance(Channel.MANUAL, "chernov")
    private val модели = ModelRoutes(
        store, ModelsFactory.models(store, mapper), ModelsFactory.variants(store),
        ModelsFactory.impact(store, links), ProgrammaticsFactory.programmatics(store, mapper), mapper,
    )
    private val архитектура = ArchRoutes(store, ArchitectureFactory.architecture(store, links, mapper), mapper)

    private fun вызов(м: (String, String, Map<String, String>, String?) -> orbita.api.internal.V2Router.Ответ?, метод: String, путь: String, тело: String? = null, запрос: Map<String, String> = emptyMap()): JsonNode =
        м(метод, путь, mapOf("project" to проект) + запрос, тело)!!.body

    @BeforeTest
    fun чисто() {
        TestDbV2.очистить()
        store.create(
            "PF-PJ-RB", "mission_class", область, null,
            mapper.readTree(
                """{"code":"PF-PJ-RB","name":"полигон лунохода","recommended_shelves":[],"default_constraints":[],"mandatory_models":[],"origin":"PJ-RB",
                    "budgets":[{"kind":"run_time","gate":"SDR","name":"время прогона сценария","keys":["run_time_s"],"unit":"s"},
                               {"kind":"compute","gate":"SDR"}]}""",
            ),
            п,
        )
        store.create(проект, "project", область, "1", mapper.createObjectNode().put("name", "Полигон").put("mission_class", "PF-PJ-RB"), п)
        store.create("POLY", "component", область, "7", mapper.createObjectNode().put("name", "полигон").put("kind", "system"), п)
        store.create("TERRAIN", "component", область, "7", mapper.createObjectNode().put("name", "модель грунта").put("kind", "segment").put("parent", "POLY"), п)
        store.create("CHASSIS", "component", область, "7", mapper.createObjectNode().put("name", "модель шасси").put("kind", "segment").put("parent", "POLY"), п)
        listOf("TERRAIN" to 40.0, "CHASSIS" to 25.0).forEach { (узел, с) ->
            val id = store.byCode(область, узел)!!.id
            store.create("P-$узел", "parameter", область, "A4", mapper.readTree(
                """{"target":"$id","key":"run_time_s","measure":{"value":$с,"unit":"s"},"origin":"manual","required_to":"SDR","maturity_class":"estimated","uncertainty":"±20 %"}""",
            ), п)
        }
    }

    @Test
    fun `виды бюджета проекта — стандартные и свой из профиля`() {
        val виды = вызов(модели::handle, "GET", "/v2/budget/kinds").path("items")
        val свой = виды.first { it.path("kind").asText() == "run_time" }
        assertTrue(свой.path("from_profile").asBoolean())
        assertEquals("время прогона сценария", свой.path("name").asText())
        assertTrue(виды.any { it.path("kind").asText() == "mass" && !it.path("from_profile").asBoolean() }, "стандартные виды на месте")
    }

    @Test
    fun `запись бюджета сверяет вид, свёртка идёт по ключам профиля`() {
        val запись = вызов(архитектура::handle, "POST", "/v2/budgets", """{"kind":"run_time","root":"POLY","reserve_policy":"два резерва: 20 % класса и 10 % системы","author":"chernov"}""")
        assertTrue(запись.path("code").asText().isNotBlank(), запись.toString())
        val отказ = assertFailsWith<IllegalArgumentException> {
            вызов(архитектура::handle, "POST", "/v2/budgets", """{"kind":"luck","root":"POLY","reserve_policy":"x","author":"chernov"}""")
        }
        assertTrue("не из видов проекта" in отказ.message.orEmpty(), отказ.message)
        val свёртка = вызов(модели::handle, "GET", "/v2/budget", запрос = mapOf("kind" to "run_time", "gate" to "SDR"))
        assertEquals(65.0, свёртка.path("sum").asDouble(), "свёрнуты параметры run_time_s двух узлов: $свёртка")
    }
}
