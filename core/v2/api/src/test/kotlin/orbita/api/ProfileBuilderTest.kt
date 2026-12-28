// Ведущий собирает профиль новой миссии (КОНЦЕПЦИЯ §3.4, этап Э4).
//
// Приёмка концепции: миссия, которой в библиотеке нет, — виртуальный полигон
// лунохода — получает профиль из разговора с ведущим, и проект сразу живёт
// по нему без строчки кода под эту миссию: свои оси вариантов, нет условия
// засорения орбиты, свои роли экспертизы. Машина отбивает части, которые
// не проходят: единица не из справочника, точка не из шаблонов, аналог без
// источника, шкала не из классов вопроса.
package orbita.api

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import orbita.ai.api.AiFactory
import orbita.ai.api.Answer
import orbita.ai.api.Transport
import orbita.api.api.Actor
import orbita.api.internal.ConceptAxes
import orbita.api.internal.Guide
import orbita.api.internal.GuideRoutes
import orbita.api.internal.ProfileBuilder
import orbita.kernel.TestDbV2
import orbita.kernel.api.Area
import orbita.kernel.api.Channel
import orbita.kernel.api.KernelFactory
import orbita.kernel.api.Provenance
import orbita.kernel.api.projectMissionClass
import orbita.kernel.api.projectShelves
import orbita.process.api.GateEvaluator
import orbita.process.api.ProcessFactory
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ProfileBuilderTest {
    private val mapper = ObjectMapper()
    private val store = KernelFactory.entityStore(TestDbV2.conn, mapper)
    private val проект = "PJ-ROVER"
    private val область = Area.Project(проект)
    private val п = Provenance(Channel.MANUAL, "chernov")
    private val рп = Actor("chernov", "Чернов Д.", setOf("lead"))
    private val полки = TestDbV2.repoRoot.resolve("docs/tz/v2/полки-порождённые")

    private var ответ = ""
    private val служба = AiFactory.service(store, Transport { _, модель, _, _ -> Answer(ответ, модель ?: "m", 800, 600) }, mapper)

    private fun маршруты(сМоделью: Boolean = true) = GuideRoutes(
        Guide(store, служба, mapper, next = { null }, scene = { _, _ -> null }, форма = { _, _, _, _ -> null }),
        mapper,
        ProfileBuilder(store, if (сМоделью) служба else null, mapper),
    )

    private fun ок(м: GuideRoutes, метод: String, путь: String, тело: String? = null): JsonNode {
        val о = м.handle(метод, путь, mapOf("project" to проект), тело, рп)!!
        assertTrue(о.code in 200..201, о.body.toString())
        return о.body
    }

    @BeforeTest
    fun чисто() {
        TestDbV2.очистить()
        // Библиотека: шаблоны фаз, орбитальный класс и единицы — как на стенде после load_shelves.
        listOf("ШАБЛОН-ФАЗЫ-PRE-A-NASA.json", "ШАБЛОН-ФАЗЫ-PHASE-A-NASA.json").forEach { ф ->
            val ш = mapper.readTree(полки.resolve(ф).toFile())
            store.create(ш.path("code").asText(), "phase_template", Area.Library, null, ш, п)
        }
        val орбита = mapper.readTree(полки.resolve("ПОЛКА-КЛАСС-МИССИИ-НОО-IOT.json").toFile())
        store.create("MC-9001", "mission_class", Area.Library, null, орбита, п)
        listOf("m2", "h", "km", "1").forEach { store.create(it, "unit", Area.Library, null, mapper.createObjectNode().put("dimension", "x").put("symbol", it), п) }
        store.create(проект, "project", область, "1", mapper.createObjectNode().put("name", "Виртуальный полигон лунохода"), п)
        store.create("intent-1", "intent", область, "2", mapper.readTree(
            """{"for_whom":"разработчики шасси луноходов","what":"виртуальный полигон для отработки движения по реголиту",
                "where":"южный полюс Луны, модель местности","horizon":"2029"}""",
        ), п)
        store.create("ND-0001", "need", область, "3", mapper.createObjectNode().put("statement", "отработать проходимость шасси до лётных испытаний"), п)
    }

    private val профильМодели = """{"name":"виртуальный полигон лунохода","match":"",
      "context":"Виртуальный полигон: модели грунта, местности и шасси для отработки движения лунохода до лётных испытаний.",
      "trade_space":[
        {"axis":"terrain","name":"модель грунта","unit":"1","values":["regolith_loose","regolith_compact","rock_field"]},
        {"axis":"fidelity","name":"достоверность модели","unit":"1","values":["kinematic","dynamic","hil"]},
        {"axis":"area","name":"площадь полигона","unit":"m2"},
        {"axis":"luck","name":"везение","unit":"попугаи"}],
      "analyses":[
        {"key":"terramechanics_validation","name":"валидация модели грунта по натурным данным","gate":"MCR"},
        {"key":"wrong","name":"анализ не к точке","gate":"XYZ"}],
      "budgets":[{"kind":"compute","gate":"SDR"}],
      "expertise":[
        {"role":"terramechanics","title":"механика грунта","focus":"взаимодействие колеса с реголитом","scales":["trl","feasibility"]},
        {"role":"astrologer","title":"астролог","focus":"звёзды","scales":["horoscope"]}],
      "references":[
        {"name":"Lunokhod-2","year":1973,"facts":"пройдено 39 км","source":"NASA NSSDCA 1973-001A"},
        {"name":"выдуманный ровер","facts":"идеально","source":""}],
      "composition":[
        {"code":"POLY","name":"виртуальный полигон","level":0,"kind":"system"},
        {"code":"TERRAIN","parent":"POLY","name":"модель местности и грунта","level":1,"kind":"segment"},
        {"code":"CHASSIS","parent":"POLY","name":"модель шасси","level":1,"kind":"segment"},
        {"code":"HIL","parent":"POLY","name":"стенд «железо в контуре»","level":1,"kind":"segment"}],
      "work":[
        {"code":"01","name":"управление проектом","cross_cutting":true},
        {"code":"02","name":"модель грунта","pbs_refs":["TERRAIN"]},
        {"code":"03","name":"модель шасси","pbs_refs":["CHASSIS"]},
        {"code":"04","name":"стенд HIL","pbs_refs":["HIL"]}],
      "assumptions":"площадь полигона — по аналогу стендов планетоходов"}"""

    @Test
    fun `полигон лунохода — профиль из разговора, и проект живёт по нему без кода под миссию`() {
        val м = маршруты()
        val код = ок(м, "POST", "/v2/guide/sessions", "{}").path("code").asText()
        ответ = профильМодели
        val ч = ок(м, "POST", "/v2/guide/sessions/$код/profile")
        val части = ч.path("profile_draft").path("parts")
        assertEquals(listOf("context", "trade_space", "analyses", "budgets", "expertise", "references", "composition", "work"), части.map { it.path("part").asText() })
        val отбито = ч.path("refused").joinToString(" | ") { it.asText() }
        assertTrue("ось «luck»: единица «попугаи» не из справочника" in отбито, отбито)
        assertTrue("анализ «анализ не к точке»: точка «XYZ» не из шаблонов фаз" in отбито, отбито)
        assertTrue("роль «астролог»: шкалы не из классов вопроса: horoscope" in отбито, отбито)
        assertTrue("аналог «выдуманный ровер»: без источника" in отбито, отбито)
        assertEquals(3, части.first { it.path("part").asText() == "trade_space" }.path("value").size(), "три оси прошли")

        val принято = ок(м, "POST", "/v2/guide/sessions/$код/profile/accept", """{"keys":${части.map { "\"${it.path("key").asText()}\"" }}}""")
        assertEquals("PF-PJ-ROVER", принято.path("profile").asText())
        val класс = store.projectMissionClass(проект)!!
        assertEquals(область, класс.area, "профиль проекта — в проекте, библиотека не тронута")
        assertEquals("PF-PJ-ROVER", store.byCode(область, проект)!!.doc.path("mission_class").asText(), "паспорт называет профиль")

        // Проект живёт по профилю — тем же кодом, что у любой миссии.
        val оси = ConceptAxes(store, mapper).of(проект)
        assertTrue(оси.изПрофиля)
        assertEquals(listOf("terrain", "fidelity", "area"), оси.оси.map { it.ключ })
        val движок = ProcessFactory.engine(
            template = { mapper.readTree(полки.resolve("ШАБЛОН-ФАЗЫ-PRE-A-NASA.json").toFile()) },
            evaluator = object : GateEvaluator { override fun why(project: String, check: String): String? = null },
            passedGates = { mutableSetOf() }, gatePlan = { emptyMap() },
            profileAnalyses = { p -> store.projectMissionClass(p)?.doc?.path("analyses")?.map { it.path("key").asText() }?.toSet() },
        )
        val сцена11 = движок.view(проект).scenes.first { it.key == "11" }.exit.map { it.check }
        assertTrue("oda_started" !in сцена11, "засорения орбиты у полигона нет: $сцена11")
        assertEquals(listOf("terramechanics"), класс.doc.path("expertise").map { it.path("role").asText() }, "роли экспертизы — свои")
        assertEquals("NASA NSSDCA 1973-001A", класс.doc.path("references").first().path("source").asText())

        // Сцены 7 и 12 — на каркасе миссии, а не на чужом каркасе библиотеки.
        assertEquals(listOf("PBS-PF-PJ-ROVER"), store.projectShelves(проект, "pbs_template").map { it.code })
        store.projectShelves(проект, "pbs_template").single().doc.path("nodes").filter { it.path("level").asInt() > 0 }.forEach { у ->
            store.create(у.path("code").asText(), "component", область, "7", mapper.createObjectNode().put("name", у.path("name").asText()).put("kind", у.path("kind").asText()), п)
        }
        val программатика = orbita.programmatics.api.ProgrammaticsFactory.programmatics(store, mapper)
        val взято = программатика.takeWbs(проект, "chernov")
        assertEquals(listOf("01", "02", "03", "04"), взято.map { it.code }.sorted(), "WBS — своего каркаса")
        val парность = orbita.programmatics.api.ProgrammaticsFactory.gateChecks(store, программатика).of(проект, "wbs_paired")!!
        assertTrue(парность.passed, "условие сцены 12 закрыто на каркасе миссии: ${парность.why}")
        assertEquals(listOf("PBS-PF-PJ-ROVER", "WBS-PF-PJ-ROVER"), класс.doc.path("recommended_shelves").map { it.asText() }, "профиль называет свои каркасы")

        val выгрузка = ок(м, "GET", "/v2/guide/profile/export")
        assertEquals("mission_class", выгрузка.path("shelf").path("kind").asText())
        assertTrue(выгрузка.path("shelf").path("origin").isMissingNode, "в поставку — без пометы проекта")
        assertTrue("только поставкой" in выгрузка.path("note").asText())
    }

    @Test
    fun `класс библиотеки заменяется профилем проекта только явно, без модели профиль не собрать`() {
        store.byCode(область, проект)!!.let { store.update(it.id, (it.doc.deepCopy() as com.fasterxml.jackson.databind.node.ObjectNode).put("mission_class", "MC-9001"), п) }
        val м = маршруты()
        val код = ок(м, "POST", "/v2/guide/sessions", "{}").path("code").asText()
        ответ = профильМодели
        val ключ = ок(м, "POST", "/v2/guide/sessions/$код/profile").path("profile_draft").path("parts").first().path("key").asText()
        val отказ = assertFailsWith<IllegalStateException> { ок(м, "POST", "/v2/guide/sessions/$код/profile/accept", """{"keys":["$ключ"]}""") }
        assertTrue("смена рода миссии" in отказ.message.orEmpty())
        ок(м, "POST", "/v2/guide/sessions/$код/profile/accept", """{"keys":["$ключ"],"replace":true}""")
        assertEquals("PF-PJ-ROVER", store.projectMissionClass(проект)!!.code)

        val без = маршруты(сМоделью = false)
        assertFailsWith<IllegalStateException>("профиль новой миссии без модели не собрать") { ок(без, "POST", "/v2/guide/sessions/$код/profile") }
    }
}
