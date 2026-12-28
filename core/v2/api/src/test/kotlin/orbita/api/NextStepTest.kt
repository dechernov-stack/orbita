// Следующий шаг (ЗАДАНИЕ-СЛЕДУЮЩИЙ-ШАГ-И-БЮДЖЕТ, часть А): мостик говорит
// руководителю ОДНО действие, и шаг меняется, как только действие сделано.
// Правила — без модели, на данных проекта; слова — из next-steps.json.
package orbita.api


import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import orbita.api.api.Actor
import orbita.api.internal.BridgeRoutes
import orbita.api.internal.GateRecords
import orbita.api.internal.ModelRoutes
import orbita.api.internal.PointRoutes
import orbita.api.internal.V2Router
import orbita.architecture.api.ArchitectureFactory
import orbita.kernel.TestDbV2
import orbita.kernel.api.Area
import orbita.kernel.api.Channel
import orbita.kernel.api.KernelFactory
import orbita.kernel.api.LinkRegistry
import orbita.kernel.api.Provenance
import orbita.library.api.LibraryFactory
import orbita.models.api.ModelsFactory
import orbita.process.api.ProcessFactory
import orbita.programmatics.api.ProgrammaticsFactory
import orbita.readiness.api.ReadinessFactory
import orbita.requirements.api.RequirementsFactory
import java.time.LocalDate
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NextStepTest {


    private val mapper = ObjectMapper()
    private val store = KernelFactory.entityStore(TestDbV2.conn, mapper)
    private val links: LinkRegistry = KernelFactory.linkRegistry(TestDbV2.conn)
    private val шаблон = mapper.readTree(
        TestDbV2.repoRoot.resolve("docs/tz/v2/полки-порождённые/ШАБЛОН-ФАЗЫ-PRE-A-NASA.json").toFile(),
    )

    private val проект = "PJ-9407"
    private val п = mapOf("project" to проект)
    private val область = Area.Project(проект)
    private val провенанс = Provenance(Channel.MANUAL, "Чернов Д.")

    /** Сегодня — фиксировано: сроки и просрочку считает сервер, и тест не зависит от календаря. */
    private val сегодня = LocalDate.parse("2026-09-23")

    /** Канал живых вызовов: тест переключает его, как стенд без ключа и с ключом. */
    private var ии = true

    private val рп = Actor("chernov", "Чернов Д.", setOf("lead", "da_review"))
    private val инженер = Actor("petrova", "Петрова М.", setOf("specialist"))

    private val router: V2Router by lazy {
        val записи = GateRecords(store, mapper)
        val требования = RequirementsFactory.requirements(store, links, mapper)
        val снимки = RequirementsFactory.baselines(
            store, links, mapper,
            hardGates = orbita.knowledge.schema.GeneratedOntology.hardGatesOnly,
        )
        val архитектура = ArchitectureFactory.architecture(store, links, mapper)
        val программатика = ProgrammaticsFactory.programmatics(store, mapper)
        val проверкиТ = RequirementsFactory.gateChecks(store, снимки)
        val проверкиА = ArchitectureFactory.gateChecks(store, архитектура)
        val проверкиП = ProgrammaticsFactory.gateChecks(store, программатика)
        val движок = ProcessFactory.engine(
            template = { шаблон },
            evaluator = ReadinessFactory.gateEvaluator(
                store, links,
                scenesDone = { emptySet() },
                gatesPassed = { записи.passed(it) },
                extra = { проект, условие ->
                    проверкиТ.of(проект, условие) ?: проверкиА.of(проект, условие) ?: проверкиП.of(проект, условие)
                },
            ),
            passedGates = { записи.passed(it) },
            gatePlan = { п ->
                store.list(Area.Project(п), "gate")
                    .associate { it.code to it.doc.path("planned_date").asText("") }
                    .filterValues { it.isNotBlank() }
            },
            findings = { записи.findings(it) },
            decisions = { записи.decisions(it) },
            phaseOf = { записи.phaseOf(it) },
            onDecision = { p, т, кем, исход, помета, фаза -> записи.record(p, т, кем, исход, помета, фаза) },
        )
        V2Router(
            store, links, движок,
            LibraryFactory.shelves(store) { шаблон },
            orbita.knowledge.api.KnowledgeFactory.intake(store, links, mapper),
            orbita.formulation.api.FormulationFactory.formulation(store, links),
            mapper,
            modelRoutes = ModelRoutes(
                store, ModelsFactory.models(store, mapper), ModelsFactory.variants(store),
                ModelsFactory.impact(store, links), программатика, mapper,
            ),
            pointRoutes = PointRoutes(движок, записи, mapper),
            bridgeRoutes = BridgeRoutes(
                store, движок, mapper,
                formulation = orbita.formulation.api.FormulationFactory.formulation(store, links),
                programmatics = программатика,
                models = ModelsFactory.models(store, mapper),
                today = { сегодня },
                intake = orbita.knowledge.api.KnowledgeFactory.intake(store, links, mapper),
                ai = { ии },
            ),
        )
    }

    @BeforeTest
    fun чисто() {
        ии = true
        TestDbV2.очистить()
        router.handle("POST", "/v2/projects", emptyMap(), """{"name":"Шаг","code":"$проект","author":"Чернов Д."}""")
        router.handle(
            "POST", "/v2/plan", п,
            """{"phase":"Pre-Phase A","gate_dates":[
                 {"gate":"internal_review","date":"2026-10-06"},
                 {"gate":"MCR","date":"2026-11-24"},
                 {"gate":"KDP-A","date":"2026-12-10"}],
               "author":"Чернов Д."}""",
        )
    }

    private fun шаг(): JsonNode = router.handle("GET", "/v2/next", п, null)!!.body

    private fun замысел() = router.handle(
        "POST", "/v2/intent", п,
        """{"for_whom":"перевозчики","what":"телеметрия","where":"СМП","horizon":"2033","accepted":true}""",
    )

    private fun сторона(имя: String): String {
        router.handle("POST", "/v2/stakeholders", п, """{"name":"$имя","role":"customer"}""")
        return store.list(область, "stakeholder").first { it.doc.path("name").asText() == имя }.code
    }

    private fun нужда(владелец: String) = router.handle(
        "POST", "/v2/needs", п, """{"statement":"нужда стороны $владелец","owner":"$владелец"}""",
    )

    @Test
    fun `пустой проект — первым шагом замысел, и без документа шаг просит положить записку`() {
        val ш = шаг()
        assertEquals("scene_condition", ш.path("rule").asText())
        assertEquals("intent_accepted", ш.path("check").asText())
        assertEquals("material", ш.path("action").path("way").asText(), "документов нет — сначала положить записку")
        assertEquals("knowledge", ш.path("action").path("where").path("section").asText())
        assertTrue(ш.path("also").any { it.path("way").asText() == "manual" }, "запасной путь — четыре поля вручную")
        assertEquals("руководитель проекта", ш.path("who").path("role_title").asText())
        assertTrue(ш.path("why_this").asText().isNotBlank(), "почему именно этот шаг — всегда словами")
        assertTrue(ш.path("why").asText().contains("Внутренний обзор"), "зачем — со сроком ближайшей точки")
        assertFalse(ш.path("do").asText().contains("{"), "в тексте шага не осталось меток подстановки")
    }

    @Test
    fun `шаг меняется вслед за действием — замысел, стороны, нужды, цели`() {
        замысел()
        assertEquals("stakeholders_min:3", шаг().path("check").asText())
        val коды = listOf("Минтранс России", "Росморречфлот", "Судовладельцы").map { сторона(it) }
        assertEquals("each_stakeholder_has_need", шаг().path("check").asText(), "три стороны — теперь их нужды")
        коды.forEach { нужда(it) }
        val ш = шаг()
        assertEquals("each_need_has_goal", ш.path("check").asText(), "нужды есть — дальше цели")
        assertEquals("4", ш.path("scene").asText())
        assertEquals("ведущий системный инженер", ш.path("who").path("role_title").asText())
    }

    @Test
    fun `исследование — запасной путь сцены сторон и ведёт в её мероприятие`() {
        замысел()
        val ш = шаг()
        val исследование = ш.path("also").firstOrNull { it.path("way").asText() == "research" }
            ?: ш.path("action").takeIf { it.path("way").asText() == "research" }
        assertNotNull(исследование, "у сцены сторон есть путь исследования")
        assertEquals("work", исследование.path("where").path("section").asText())
        assertEquals("3", исследование.path("where").path("scene").asText())
    }

    @Test
    fun `диспут ждёт ответа — шаг «ответьте», затем оценка Delphi, которую можно закрыть`() {
        замысел()
        store.create(
            "DS-0001", "dispute", область, "7",
            mapper.readTree(
                """{"subject":"Базовый вариант","type":"variant","stage":"awaiting_verdict","author":"Чернов Д.",
                    "options":[{"key":"A","text":"VAR-1 «Walker»"},{"key":"B","text":"VAR-2 «ССО»"}],
                    "synthesis":{"recommendation":"B","confidence":70,"summary":"ССО дешевле"}}""",
            ),
            провенанс,
        )
        val ш = шаг()
        assertEquals("decision", ш.path("rule").asText())
        assertTrue(ш.path("do").asText().contains("VAR-2 «ССО»"), ш.path("do").asText())
        assertEquals("bridge", ш.path("action").path("where").path("section").asText())
        assertEquals("DS-0001", ш.path("action").path("where").path("code").asText())

        val д = store.byCode(область, "DS-0001")!!
        store.update(д.id, (д.doc.deepCopy<com.fasterxml.jackson.databind.node.ObjectNode>()).put("stage", "accepted"), провенанс)
        store.create(
            "DL-0001", "delphi", область, null,
            mapper.readTree(
                """{"question":"TRL двигателя","scale":"trl","stage":"open","author":"Чернов Д.",
                    "rounds":[{"n":1,"estimates":[{"participant":"а","value":4},{"participant":"б","value":5},{"participant":"в","value":5}]}]}""",
            ),
            провенанс,
        )
        val ш2 = шаг()
        assertEquals("delphi", ш2.path("rule").asText())
        assertTrue(ш2.path("do").asText().startsWith("Закройте раунд"), ш2.path("do").asText())
    }

    @Test
    fun `открытое замечание обзора идёт впереди условий сцен`() {
        замысел()
        router.handle(
            "POST", "/v2/points/internal_review/findings", п,
            """{"text":"замысел не называет горизонт","returns_to_scene":"2"}""", рп,
        )
        val ш = шаг()
        assertEquals("finding", ш.path("rule").asText())
        assertTrue(ш.path("do").asText().contains("замысел не называет горизонт"))
        assertEquals("2", ш.path("action").path("where").path("scene").asText())
    }

    @Test
    fun `мостик несёт тот же шаг, что и отдельный маршрут`() {
        замысел()
        val мостик = router.handle("GET", "/v2/bridge", п, null)!!.body
        assertEquals(шаг().path("check").asText(), мостик.path("next").path("check").asText())
    }

    @Test
    fun `предложенное из документа — первый способ, с числом и местом приёма`() {
        замысел()
        repeat(2) { i ->
            val д = mapper.createObjectNode().put("package_kind", "reading")
            д.putArray("items").addObject().put("class", "stakeholder").put("decision", "pending")
                .putObject("payload").put("name", "сторона $i")
            store.create("PR-000${i + 1}", "proposal", область, null, д, провенанс, status = "pending")
        }
        val ш = шаг()
        assertEquals("stakeholders_min:3", ш.path("check").asText())
        assertEquals("proposals", ш.path("action").path("way").asText(), "есть предложенное — сначала принять его")
        assertTrue(ш.path("do").asText().contains("2"), "сколько предложено — числом сервера")
        assertEquals("knowledge", ш.path("action").path("where").path("section").asText())
    }

    @Test
    fun `без модели шаг не зовёт читать документ — ведёт к ручному вводу и говорит почему`() {
        store.create(
            "SD-0001", "material", область, "2",
            mapper.createObjectNode().put("title", "Записка миссии").put("text", "Мониторинг паводков в Сибири"), провенанс,
        )
        assertEquals("read", шаг().path("action").path("way").asText(), "с моделью — прочитать непрочитанный документ")

        ии = false
        val ш = шаг()
        assertEquals("intent_accepted", ш.path("check").asText())
        assertEquals("manual", ш.path("action").path("way").asText(), "без модели чтение кончится отказом — ввести вручную")
        val способы = (listOf(ш.path("action")) + ш.path("also").toList()).map { it.path("way").asText() }
        assertTrue(способы.none { it in setOf("read", "material", "helper") }, "способов с моделью нет: $способы")
        assertTrue(ш.path("why_this").asText().contains("вызовы ИИ на стенде не включены"), ш.path("why_this").asText())

        замысел()
        val стороны = шаг()
        assertEquals("stakeholders_min:3", стороны.path("check").asText())
        assertTrue(
            (listOf(стороны.path("action")) + стороны.path("also").toList()).any { it.path("way").asText() == "research" },
            "исследование внешним исполнителем модели стенда не требует — остаётся",
        )
    }

    @Test
    fun `после пилота шаг сцены 5 говорит словами, а не голым заголовком условия`() {
        замысел()
        listOf("Минтранс России", "Росморречфлот", "Судовладельцы").map { сторона(it) }.forEach { нужда(it) }
        store.list(область, "need").forEach { н ->
            router.handle("POST", "/v2/goals", п, """{"statement":"цель для ${н.code}","year":2030,"covers":["${н.code}"]}""")
        }
        val ш = шаг()
        assertEquals("constraints_min:1", ш.path("check").asText())
        assertTrue(ш.path("result").asText().contains("Сервисы"), "что откроется — словами: ${ш.path("result")}")
        assertTrue(ш.path("why").asText().startsWith("ограничение — рамка"), ш.path("why").asText())
        val ручной = (listOf(ш.path("action")) + ш.path("also").toList()).first { it.path("way").asText() == "manual" || it.has("do") }
        assertFalse(ручной.path("do").asText().contains("{"), "метки подставлены")
    }

    @Test
    fun `условие экземпляра узла находит слова по имени проверки`() {
        val условие = orbita.process.api.ConditionView(
            title = "системные требования элемента распределены",
            check = "node_requirements_min:CMP-0003:1", passed = false, why = "у узла CMP-0003 требований 0 из 1",
        )
        val сцена = orbita.process.api.SceneView(
            key = "A4·CMP-0003", title = "Аванпроект элемента «Полезная нагрузка»", order = 4, role = "specialist",
            question = "", state = orbita.process.api.SceneState.OPEN, blockers = emptyList(),
            exit = listOf(условие), instanceOf = "A4", node = "CMP-0003",
        )
        val фаза = orbita.process.api.PhaseView(проект, "NASA-7120", "Phase A", сцена.key, listOf(сцена), emptyList())
        val ш = orbita.api.internal.NextStep(store, mapper).of(проект, фаза, null, null, emptyList())
        assertEquals("node_requirements_min:CMP-0003:1", ш.path("check").asText())
        assertTrue(ш.path("do").asText().startsWith("Распределите на элемент системные требования"), ш.path("do").asText())
        assertTrue(ш.path("result").asText().isNotBlank(), "слова общие для всех узлов")
    }
}
