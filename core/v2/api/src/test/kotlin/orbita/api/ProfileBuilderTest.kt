// Ведущий собирает профиль новой миссии (КОНЦЕПЦИЯ §3.4, этапы Э4, Э4б, Э4в).
//
// Приёмка концепции: миссия, которой в библиотеке нет, — виртуальный полигон
// лунохода — получает профиль из разговора с ведущим, и проект сразу живёт
// по нему без строчки кода под эту миссию: свои оси вариантов, нет условия
// засорения орбиты, свои роли экспертизы. Машина отбивает части, которые
// не проходят: единица не из справочника, точка не из шаблонов, аналог без
// источника, шкала не из классов вопроса.
//
// Каркасы стыков и архитектуры — свои, держатся за каркас состава; чужие
// (орбитальные) каркасы библиотеки проекту с профилем не подсказываются.
// Набор моделей — свой (Э4в): обязательные модели профиль называет условию A6,
// «расчёт есть» от ведущего не принимается, модель потока ждёт каркас стыков.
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
        // Орбитальные стыки и архитектура библиотеки — без меток класса, видны всем «старым» проектам.
        val тз = TestDbV2.repoRoot.resolve("docs/tz/v2")
        store.create("IFT-9002", "interface_template", Area.Library, null, mapper.readTree(тз.resolve("ПОЛКА-ИНТЕРФЕЙСЫ.json").toFile()), п)
        store.create("ARC-9002", "architecture_template", Area.Library, null, mapper.readTree(тз.resolve("ПОЛКА-АРХИТЕКТУРА-ARCADIA.json").toFile()), п)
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
      "interfaces":[
        {"code":"IF-TC","name":"контакт колеса с грунтом","type":"mech","a":"CHASSIS","b":"TERRAIN"},
        {"code":"IF-HIL","name":"сигналы стенда","type":"data","a":"HIL","b":"CHASSIS"},
        {"code":"IF-OP","name":"пульт испытателя","type":"hmi","a":"HIL","b":"OPERATOR","external":true}],
      "architecture":{
        "actors":[{"code":"A-ENG","name":"разработчик шасси","stakeholder_role":"потребитель"}],
        "capabilities":[{"code":"C-01","name":"отработать проходимость","traced_to":["A-ENG"]}],
        "functions":[
          {"code":"F-SOIL","name":"рассчитать реакцию грунта","allocated_to":"TERRAIN"},
          {"code":"F-MOVE","name":"рассчитать движение шасси","allocated_to":"CHASSIS"},
          {"code":"F-RIG","name":"замкнуть контур с железом","allocated_to":["HIL","CHASSIS"]}],
        "exchanges":[{"code":"X-1","name":"силы в пятне контакта","src":"F-SOIL","dst":"F-MOVE","interface":"IF-TC"}],
        "chains":[{"code":"CH-1","name":"заезд по реголиту","steps":["F-MOVE","F-SOIL","F-MOVE","F-RIG"],"capability":"C-01"}]},
      "models":[
        {"code":"M-SOIL","name":"терамеханика колеса","question":"проходит ли шасси по рыхлому реголиту с запасом тяги","inputs":["нагрузка на колесо","параметры грунта"],
         "outputs":["тяга","буксование","колея"],"gate":"MCR","tool_status":"build","mandatory":true},
        {"code":"M-LOOP","name":"задержка контура HIL","question":"успевает ли стенд замкнуть контур в реальном времени","inputs":["шаг расчёта"],"outputs":["задержка"],
         "gate":"SRR","tool_status":"proxy","interface_bound":true},
        {"code":"M-MAGIC","name":"готовый расчёт","question":"всё ли хорошо","inputs":["всё"],"outputs":["да"],"gate":"MCR","tool_status":"calc"},
        {"code":"M-VOID","name":"модель без ответа","question":"что-то","inputs":["что-то"],"outputs":[],"gate":"MCR"}],
      "assumptions":"площадь полигона — по аналогу стендов планетоходов"}"""

    @Test
    fun `полигон лунохода — профиль из разговора, и проект живёт по нему без кода под миссию`() {
        val м = маршруты()
        val код = ок(м, "POST", "/v2/guide/sessions", "{}").path("code").asText()
        ответ = профильМодели
        val ч = ок(м, "POST", "/v2/guide/sessions/$код/profile")
        val части = ч.path("profile_draft").path("parts")
        assertEquals(
            listOf("context", "trade_space", "analyses", "budgets", "expertise", "references", "composition", "work", "interfaces", "architecture", "models"),
            части.map { it.path("part").asText() },
        )
        assertEquals("участников 1, способностей 1, функций 3, обменов 1, цепочек 1", части.first { it.path("part").asText() == "architecture" }.path("words").asText())
        val отбито = ч.path("refused").joinToString(" | ") { it.asText() }
        assertTrue("ось «luck»: единица «попугаи» не из справочника" in отбито, отбито)
        assertTrue("анализ «анализ не к точке»: точка «XYZ» не из шаблонов фаз" in отбито, отбито)
        assertTrue("роль «астролог»: шкалы не из классов вопроса: horoscope" in отбито, отбито)
        assertTrue("аналог «выдуманный ровер»: без источника" in отбито, отбито)
        assertTrue("модель «готовый расчёт»: модель M-MAGIC: «расчёт есть» говорит стенд, а не ведущий" in отбито, отбито)
        assertTrue("модель «модель без ответа»: модель M-VOID без выходов: ответа не будет" in отбито, отбито)
        assertEquals(
            "2 моделей: терамеханика колеса к MCR, задержка контура HIL к SRR; обязательных 1",
            части.first { it.path("part").asText() == "models" }.path("words").asText(),
        )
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
        assertEquals(
            listOf("PBS-PF-PJ-ROVER", "WBS-PF-PJ-ROVER", "IFT-PF-PJ-ROVER", "ARC-PF-PJ-ROVER", "MDL-PF-PJ-ROVER"),
            класс.doc.path("recommended_shelves").map { it.asText() }, "профиль называет свои каркасы",
        )
        // Стыки и архитектура — свои: орбитальные IFT-9002 и ARC-9002 полигону не подсказываются.
        assertEquals(listOf("IFT-PF-PJ-ROVER"), store.projectShelves(проект, "interface_template").map { it.code })
        val арх = store.projectShelves(проект, "architecture_template").single()
        assertEquals("ARC-PF-PJ-ROVER", арх.code)
        assertEquals(listOf("HIL", "CHASSIS"), арх.doc.path("functions").first { it.path("code").asText() == "F-RIG" }.path("allocated_to").map { it.asText() })
        assertEquals("TERRAIN", арх.doc.path("functions").first().path("allocated_to").asText(), "один носитель — кодом, как у поставки")

        // Набор моделей — свой: проект берёт его тем же кодом, что орбитальный набор.
        assertEquals(listOf("MDL-PF-PJ-ROVER"), store.projectShelves(проект, "model_template").map { it.code })
        assertEquals(
            listOf("M-SOIL" to "MCR"),
            класс.doc.path("mandatory_models").map { it.path("model_code").asText() to it.path("gate").asText() },
            "обязательные модели — условию A6",
        )
        val модели = orbita.models.api.ModelsFactory.models(store, mapper).take(проект, "chernov")
        assertEquals(listOf("M-LOOP", "M-SOIL"), модели.map { it.code })
        assertEquals("MCR", модели.first { it.code == "M-SOIL" }.requiredTo)
        assertTrue(модели.first { it.code == "M-LOOP" }.gaps.any { "не привязана к стыку" in it }, "модель потока ждёт стык")

        val выгрузка = ок(м, "GET", "/v2/guide/profile/export")
        assertEquals("mission_class", выгрузка.path("shelf").path("kind").asText())
        assertTrue(выгрузка.path("shelf").path("origin").isMissingNode, "в поставку — без пометы проекта")
        assertEquals(
            listOf("architecture_template", "interface_template", "model_template", "pbs_template", "wbs_template"),
            выгрузка.path("frames").map { it.path("kind").asText() }, "каркасы едут вместе с классом",
        )
        assertEquals(3, выгрузка.path("frames").first { it.path("kind").asText() == "interface_template" }.path("interfaces").size())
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
        // Профиль принят без каркасов: каркас библиотеки чужой миссии ему не подсказывается.
        assertEquals(emptyList(), store.projectShelves(проект, "interface_template").map { it.code })
        assertEquals(emptyList(), store.projectShelves(проект, "architecture_template").map { it.code })
        val безНабора = assertFailsWith<IllegalStateException> { orbita.models.api.ModelsFactory.models(store, mapper).take(проект, "chernov") }
        assertTrue("у профиля проекта нет набора моделей" in безНабора.message.orEmpty(), безНабора.message)

        val без = маршруты(сМоделью = false)
        assertFailsWith<IllegalStateException>("профиль новой миссии без модели не собрать") { ок(без, "POST", "/v2/guide/sessions/$код/profile") }
    }

    @Test
    fun `стыки и архитектура мимо каркаса состава отбиваются, без принятого состава не принимаются`() {
        val м = маршруты()
        val код = ок(м, "POST", "/v2/guide/sessions", "{}").path("code").asText()
        ответ = """{"name":"полигон","context":"полигон лунохода","trade_space":[],
          "composition":[{"code":"POLY","name":"полигон","level":0,"kind":"system"},{"code":"TERRAIN","parent":"POLY","name":"грунт","level":1,"kind":"segment"}],
          "interfaces":[{"code":"IF-X","name":"к роверу","type":"mech","a":"TERRAIN","b":"ROVER"}],
          "architecture":{"functions":[{"code":"F-1","name":"грунт","allocated_to":"TERRAIN"},{"code":"F-2","name":"привод","allocated_to":"MOTOR"}]},
          "models":[{"code":"M-1","name":"поток","question":"q","inputs":["a"],"outputs":["b"],"gate":"MCR","interface_bound":true}]}"""
        val ч = ок(м, "POST", "/v2/guide/sessions/$код/profile")
        val отбито = ч.path("refused").joinToString(" | ") { it.asText() }
        assertTrue("каркас стыков: стык IF-X: сторона ROVER не из каркаса состава (внешний стык помечается external)" in отбито, отбито)
        assertTrue("каркас архитектуры: функция F-2 распределена на узлы вне каркаса состава: MOTOR" in отбито, отбито)
        assertTrue("модель «поток»: модель M-1 — модель потока, а каркаса стыков нет" in отбито, отбито)

        // Ответ модели журнал кэширует по промпту: новая нужда проекта — новый промпт.
        store.create("ND-0002", "need", Area.Project(проект), "3", mapper.createObjectNode().put("statement", "проверить нагрузку на грунт"), п)
        ответ = """{"name":"полигон","context":"полигон лунохода","trade_space":[],
          "composition":[{"code":"POLY","name":"полигон","level":0,"kind":"system"},{"code":"TERRAIN","parent":"POLY","name":"грунт","level":1,"kind":"segment"}],
          "interfaces":[{"code":"IF-X","name":"к роверу","type":"mech","a":"TERRAIN","b":"ROVER","external":true}],
          "architecture":{"functions":[{"code":"F-1","name":"грунт","allocated_to":"TERRAIN"},{"code":"F-2","name":"отклик","allocated_to":"POLY"}],
            "exchanges":[{"code":"X-1","name":"нагрузка","src":"F-1","dst":"F-2","interface":"IF-NONE"}]},
          "models":[{"code":"M-1","name":"поток","question":"q","inputs":["a"],"outputs":["b"],"gate":"XYZ"},
            {"code":"M-2","name":"нагрузка по стыку","question":"q","inputs":["a"],"outputs":["b"],"gate":"MCR","interface_bound":true,"mandatory":true}]}"""
        val ч2 = ок(м, "POST", "/v2/guide/sessions/$код/profile")
        val отбито2 = ч2.path("refused").joinToString(" | ") { it.asText() }
        assertTrue("каркас архитектуры: обмен X-1: стык «IF-NONE» не из каркаса стыков" in отбито2, отбито2)
        assertTrue("модель «поток»: модель M-1: точка «XYZ» не из шаблонов фаз" in отбито2, отбито2)
        val части = ч2.path("profile_draft").path("parts").associate { it.path("part").asText() to it.path("key").asText() }
        val отказ = assertFailsWith<IllegalStateException> {
            ок(м, "POST", "/v2/guide/sessions/$код/profile/accept", """{"keys":["${части.getValue("interfaces")}"]}""")
        }
        assertTrue("стыки держатся за узлы каркаса состава" in отказ.message.orEmpty(), отказ.message)
        ок(м, "POST", "/v2/guide/sessions/$код/profile/accept", """{"keys":["${части.getValue("composition")}","${части.getValue("interfaces")}"]}""")
        assertEquals(listOf("IFT-PF-PJ-ROVER"), store.projectShelves(проект, "interface_template").map { it.code })
        // Модель потока — после каркаса стыков: он принят, набор проходит.
        ок(м, "POST", "/v2/guide/sessions/$код/profile/accept", """{"keys":["${части.getValue("models")}"]}""")
        assertEquals(listOf("M-2"), store.projectShelves(проект, "model_template").single().doc.path("models").map { it.path("code").asText() })
    }

    @Test
    fun `модель потока без принятого каркаса стыков не принимается`() {
        val м = маршруты()
        val код = ок(м, "POST", "/v2/guide/sessions", "{}").path("code").asText()
        ответ = """{"name":"полигон","context":"полигон лунохода — набор моделей","trade_space":[],
          "composition":[{"code":"POLY","name":"полигон","level":0,"kind":"system"},{"code":"TERRAIN","parent":"POLY","name":"грунт","level":1,"kind":"segment"},
            {"code":"CHASSIS","parent":"POLY","name":"шасси","level":1,"kind":"segment"}],
          "interfaces":[{"code":"IF-TC","name":"контакт","type":"mech","a":"CHASSIS","b":"TERRAIN"}],
          "models":[{"code":"M-1","name":"сила в пятне","question":"q","inputs":["a"],"outputs":["b"],"gate":"MCR","interface_bound":true}]}"""
        val части = ок(м, "POST", "/v2/guide/sessions/$код/profile").path("profile_draft").path("parts").associate { it.path("part").asText() to it.path("key").asText() }
        val отказ = assertFailsWith<IllegalStateException> {
            ок(м, "POST", "/v2/guide/sessions/$код/profile/accept", """{"keys":["${части.getValue("models")}"]}""")
        }
        assertTrue("модель потока привязывается к стыку каркаса" in отказ.message.orEmpty(), отказ.message)
        ок(м, "POST", "/v2/guide/sessions/$код/profile/accept", """{"keys":["${части.getValue("composition")}","${части.getValue("interfaces")}","${части.getValue("models")}"]}""")
        assertEquals(listOf("MDL-PF-PJ-ROVER"), store.projectShelves(проект, "model_template").map { it.code })
    }
}
