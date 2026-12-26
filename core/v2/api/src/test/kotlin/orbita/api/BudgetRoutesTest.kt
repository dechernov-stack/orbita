// Бюджет вызовов через маршруты (ЗАДАНИЕ-СЛЕДУЮЩИЙ-ШАГ-И-БЮДЖЕТ, часть Б):
// состояние словами сервера, оценка, подъём лимита только руководителем,
// строка бюджета на мостике.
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

class BudgetRoutesTest {



    private val mapper = ObjectMapper()
    private val store = KernelFactory.entityStore(TestDbV2.conn, mapper)
    private val links: LinkRegistry = KernelFactory.linkRegistry(TestDbV2.conn)
    private val шаблон = mapper.readTree(
        TestDbV2.repoRoot.resolve("docs/tz/v2/полки-порождённые/ШАБЛОН-ФАЗЫ-PRE-A-NASA.json").toFile(),
    )

    private val проект = "PJ-9408"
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
            ),
            budgetRoutes = BudgetRoutes(бюджет, mapper, "openrouter"),
        )
    }

    @BeforeTest
    fun чисто() {
        TestDbV2.очистить()
        router.handle("POST", "/v2/projects", emptyMap(), """{"name":"Бюджет","code":"$проект","author":"Чернов Д."}""")
    }

    @Test
    fun `бюджет проекта — 50 долларов до KDP-B по умолчанию, со словами и моделями`() {
        store.create(
            "AI-0001", "ai_call", область, null,
            mapper.createObjectNode().put("kind", "intake_atomize").put("model", "anthropic/модель")
                .put("cached", false).put("tokens_in", 100_000).put("tokens_out", 10_000),
            провенанс,
        )
        val б = router.handle("GET", "/v2/ai/budget", п, null)!!.body
        assertEquals(50.0, б.path("limit_usd").asDouble())
        assertEquals(0.45, б.path("spent_usd").asDouble(), "старая запись без cost_usd считается по токенам: 0,3 + 0,15")
        assertEquals("KDP-B", б.path("until").asText())
        assertFalse(б.path("warning").asBoolean())
        assertTrue(б.path("words").asText().contains("0.45 $ из 50.00 $"))
        assertEquals("google/модель", б.path("models_by_kind").path("intake_atomize").asText())
        assertEquals("openrouter", б.path("provider").asText())
        val мостик = router.handle("GET", "/v2/bridge", п, null)!!.body
        assertTrue(мостик.path("budget").path("words").asText().contains("из 50.00 $"), "строка бюджета на мостике")
    }

    @Test
    fun `оценка вызова — верхняя граница по модели вида`() {
        val о = router.handle("GET", "/v2/ai/budget/estimate", п + mapOf("kind" to "synthesis", "chars" to "25000", "max_tokens" to "2000"), null)!!.body
        assertEquals(10_000, о.path("tokens_in").asInt())
        assertEquals(0.06, о.path("usd").asDouble(), 1e-9)
        assertEquals("prices", о.path("price_source").asText())
        val чужая = router.handle("GET", "/v2/ai/budget/estimate", п + mapOf("kind" to "intake_atomize", "chars" to "100"), null)!!.body
        assertEquals("ceiling", чужая.path("price_source").asText(), "у модели вида цены нет — берётся самая дорогая известная")
    }

    @Test
    fun `лимит поднимает только руководитель, решение остаётся в истории`() {
        val отказ = router.handle("POST", "/v2/ai/budget/limit", п, """{"limit_usd":80,"reason":"нормативы"}""", инженер)!!
        assertEquals(403, отказ.code)
        val ок = router.handle("POST", "/v2/ai/budget/limit", п, """{"limit_usd":80,"reason":"нормативы дороже"}""", рп)!!
        assertEquals(200, ок.code)
        assertEquals(80.0, ок.body.path("limit_usd").asDouble())
        assertEquals("нормативы дороже", ок.body.path("history").first().path("reason").asText())
        assertEquals(80.0, router.handle("GET", "/v2/ai/budget", п, null)!!.body.path("limit_usd").asDouble())
    }
}
