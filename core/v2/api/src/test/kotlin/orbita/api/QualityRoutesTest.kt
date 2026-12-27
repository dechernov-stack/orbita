// Проверка качества шага через маршруты (ЗАДАНИЕ-ПРОВЕРКА-КАЧЕСТВА-ШАГА):
// вердикты начатых сцен, проход ролей живым вызовом, и держащая находка
// пройденной сцены становится следующим шагом раньше следующего условия.
package orbita.api


import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import orbita.api.api.Actor
import orbita.ai.internal.BudgetConfig
import orbita.ai.internal.Price
import orbita.ai.internal.Prices
import orbita.ai.internal.ProjectBudget
import orbita.api.internal.BridgeRoutes
import orbita.api.internal.BudgetRoutes
import orbita.api.internal.QualityRoutes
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

class QualityRoutesTest {




    private val mapper = ObjectMapper()
    private val store = KernelFactory.entityStore(TestDbV2.conn, mapper)
    private val links: LinkRegistry = KernelFactory.linkRegistry(TestDbV2.conn)
    private val шаблон = mapper.readTree(
        TestDbV2.repoRoot.resolve("docs/tz/v2/полки-порождённые/ШАБЛОН-ФАЗЫ-PRE-A-NASA.json").toFile(),
    )

    private val проект = "PJ-9409"
    private val п = mapOf("project" to проект)
    private val область = Area.Project(проект)
    private val провенанс = Provenance(Channel.MANUAL, "Чернов Д.")

    /** Сегодня — фиксировано: сроки и просрочку считает сервер, и тест не зависит от календаря. */
    private val сегодня = LocalDate.parse("2026-09-23")

    private val рп = Actor("chernov", "Чернов Д.", setOf("lead", "da_review"))
    private val инженер = Actor("petrova", "Петрова М.", setOf("specialist"))

    private val бюджет = ProjectBudget(
        store, Prices { mapOf("anthropic/модель" to Price(3.0, 15.0)) },
        BudgetConfig(defaultModel = "anthropic/модель", modelsByKind = mapOf("intake_atomize" to "google/модель")),
        mapper,
    )

    private var вызовов = 0
    private val качество = orbita.ai.api.AiFactory.quality(
        store, links,
        orbita.ai.api.AiFactory.service(
            store,
            orbita.ai.api.Transport { _, _, _, _ ->
                вызовов += 1
                orbita.ai.api.Answer("""{"findings":[{"lens":"regulation","kind":"completeness","severity":"advice","text":"нет держателя частот","question":"кто выдаёт присвоение?"}]}""", "anthropic/модель", 100, 50)
            },
            mapper, бюджет,
        ),
        mapper,
    )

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
                budget = бюджет,
                quality = качество,
            ),
            budgetRoutes = BudgetRoutes(бюджет, mapper, "openrouter"),
            qualityRoutes = QualityRoutes(качество, движок, mapper),
        )
    }

    @BeforeTest
    fun чисто() {
        TestDbV2.очистить()
        router.handle("POST", "/v2/projects", emptyMap(), """{"name":"Качество","code":"$проект","author":"Чернов Д."}""")
        router.handle(
            "POST", "/v2/intent", п,
            """{"for_whom":"судовладельцы","what":"телеметрия","where":"СМП","horizon":"2033","accepted":true}""",
        )
    }

    private fun сторонаСНуждой(имя: String, роль: String) {
        router.handle("POST", "/v2/stakeholders", п, """{"name":"$имя","role":"$роль"}""")
        val код = store.list(область, "stakeholder").first { it.doc.path("name").asText() == имя }.code
        router.handle("POST", "/v2/needs", п, """{"statement":"нужда стороны $имя","owner":"$код"}""")
    }

    @Test
    fun `сцена сторон пройдена без заказчика — следующий шаг велит доработать её`() {
        сторонаСНуждой("Росморречфлот", "regulator")
        сторонаСНуждой("Атомфлот", "operator")
        сторонаСНуждой("Судовладельцы", "consumer")
        val шаг = router.handle("GET", "/v2/next", п, null)!!.body
        assertEquals("quality", шаг.path("rule").asText(), шаг.toString())
        assertEquals("3", шаг.path("scene").asText())
        assertTrue(шаг.path("do").asText().contains("заказчик"))
        assertFalse(шаг.path("do").asText().contains("{"))

        сторонаСНуждой("Минтранс России", "customer")
        val дальше = router.handle("GET", "/v2/next", п, null)!!.body
        assertEquals("each_need_has_goal", дальше.path("check").asText(), "заказчик есть — шаг идёт к целям")
    }

    @Test
    fun `перечень вердиктов начатых сцен и проход ролей по кнопке`() {
        сторонаСНуждой("Росморречфлот", "regulator")
        val перечень = router.handle("GET", "/v2/quality", п, null)!!.body.path("scenes")
        val сцены = перечень.map { it.path("scene").asText() }
        assertTrue("2" in сцены && "3" in сцены, сцены.toString())
        assertFalse("4" in сцены, "закрытая сцена в перечень не входит")
        val третья = перечень.first { it.path("scene").asText() == "3" }
        assertEquals("rework", третья.path("verdict").asText())
        assertTrue(третья.path("words").asText().startsWith("доработать"))

        val роли = router.handle("POST", "/v2/quality/lens", п + mapOf("scene" to "3"), "{}", рп)!!
        assertEquals(200, роли.code)
        assertEquals(1, вызовов)
        val линза = роли.body.path("findings").first { it.path("source").asText() == "lens" }
        assertEquals("кто выдаёт присвоение?", линза.path("question").asText())
        assertTrue(store.list(область, "ai_call").single().doc.path("cost_usd").isNumber, "проход ролей оплачен и записан в журнал")
    }
}
