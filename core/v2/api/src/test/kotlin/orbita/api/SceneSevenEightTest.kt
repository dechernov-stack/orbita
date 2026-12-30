// Сквозной проход сцен 7–8 через маршруты v2 — ворота волны 3.
//
// Проверяется то, ради чего волна делалась:
//   · состав и развёртывание закрывают сцену 7, а незакрытое называется словами;
//   · требование живёт на носителе СВОЕЙ природы — иначе сцена 8 не закроется;
//   · базирование берёт снимок и делает элемент условным по разрыву TRL;
//   · после сцен 7–8 точка MCR открывается и фиксируется.
package orbita.api

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import orbita.api.internal.ReqArchRoutes
import orbita.api.internal.V2Router
import orbita.architecture.api.ArchitectureFactory
import orbita.kernel.TestDbV2
import orbita.kernel.api.Area
import orbita.kernel.api.KernelFactory
import orbita.kernel.api.LinkRegistry
import orbita.library.api.LibraryFactory
import orbita.process.api.ProcessFactory
import orbita.readiness.api.ReadinessFactory
import orbita.requirements.api.RequirementsFactory
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SceneSevenEightTest {

    private val mapper = ObjectMapper()
    private val store = KernelFactory.entityStore(TestDbV2.conn, mapper)
    private val links: LinkRegistry = KernelFactory.linkRegistry(TestDbV2.conn)
    private val пройденные = mutableMapOf<String, MutableSet<String>>()

    private val шаблон = mapper.readTree(
        TestDbV2.repoRoot.resolve("docs/tz/v2/полки-порождённые/ШАБЛОН-ФАЗЫ-PRE-A-NASA.json").toFile(),
    )

    /** Полка процессов ЖЦ: входные потоки сцен приходят оттуда. */
    private val процессы = mapper.readTree(
        TestDbV2.repoRoot.resolve("docs/tz/v2/ПОЛКА-ПРОЦЕССЫ-РОМАНОВ.json").toFile(),
    )

    private val router: V2Router by lazy {
        val требования = RequirementsFactory.requirements(store, links, mapper)
        val снимки = RequirementsFactory.baselines(
        store, links, mapper,
        hardGates = orbita.knowledge.schema.GeneratedOntology.hardGatesOnly,
    )
        val архитектура = ArchitectureFactory.architecture(store, links, mapper)
        val проверкиТ = RequirementsFactory.gateChecks(store, снимки)
        val проверкиП = orbita.programmatics.api.ProgrammaticsFactory.gateChecks(
            store, orbita.programmatics.api.ProgrammaticsFactory.programmatics(store, mapper),
        )
        val проверкиА = ArchitectureFactory.gateChecks(store, архитектура)
        val движок = ProcessFactory.engine(
            template = { шаблон },
            evaluator = ReadinessFactory.gateEvaluator(
                store, links,
                scenesDone = { emptySet() },
                gatesPassed = { p -> пройденные.getOrPut(p) { mutableSetOf() } },
                // Проверки программатики тоже: точка MCR считает сроки
                // рисков, и без них оценщик честно скажет «условие не
                // реализовано» — тест увидит помеху, которой нет.
                extra = { проект, условие ->
                    проверкиТ.of(проект, условие)
                        ?: проверкиА.of(проект, условие)
                        ?: проверкиП.of(проект, условие)
                },
            ),
            passedGates = { p -> пройденные.getOrPut(p) { mutableSetOf() } },
            outputCounter = { проект, вид ->
                store.list(Area.Project(проект), вид)
                    .count { вид != "intent" || it.status == "accepted" }
            },
            gatePlan = { проект ->
                store.list(Area.Project(проект), "gate")
                    .associate { it.code to it.doc.path("planned_date").asText("") }
                    .filterValues { it.isNotBlank() }
            },
            processReference = { процессы },
            sceneWindows = { проект ->
                store.list(Area.Project(проект), "plan").lastOrNull()
                    ?.doc?.path("scene_windows")
                    ?.associate {
                        it.path("scene").asText() to (it.path("start").asText("") to it.path("end").asText(""))
                    }
                    ?.filterValues { it.first.isNotBlank() }
                    .orEmpty()
            },
        )
        V2Router(
            store, links, движок,
            LibraryFactory.shelves(store) { шаблон },
            orbita.knowledge.api.KnowledgeFactory.intake(store, links, mapper),
            orbita.formulation.api.FormulationFactory.formulation(store, links),
            mapper,
            ReqArchRoutes(store, требования, снимки, архитектура, mapper),
        )
    }

    private val проект = "PJ-9301"
    private val параметры = mapOf("project" to проект)

    @BeforeTest
    fun чисто() {
        TestDbV2.очистить()
        пройденные.clear()
        // Полка шаблонов компонентов: лестница зрелости — данные поставки.
        store.create(
            "TCS-9002", "component_template_shelf", Area.Library, null,
            mapper.readTree(TestDbV2.repoRoot.resolve("docs/tz/v2/ПОЛКА-ШАБЛОНЫ-КОМПОНЕНТОВ.json").toFile()),
            orbita.kernel.api.Provenance(orbita.kernel.api.Channel.PACKAGE, "поставка"),
        )
        сцены1до6()
    }

    /** Волны 1–2 в одну строку: до сцены 7 доходим уже проверенным путём. */
    private fun сцены1до6() {
        // Класс миссии без обязательных моделей к MCR: с 30.12 точка MCR в Pre-A
        // требует обязательные модели профиля, а без класса профиля нет вовсе.
        store.create("MC-T", "mission_class", Area.Library, null,
            mapper.readTree("""{"name":"класс теста","mandatory_models":[]}"""),
            orbita.kernel.api.Provenance(orbita.kernel.api.Channel.PACKAGE, "поставка"))
        router.handle("POST", "/v2/projects", emptyMap(), """{"name":"Волна 3","code":"$проект","mission_class":"MC-T"}""")
        router.handle("POST", "/v2/intent", параметры,
            """{"for_whom":"перевозчики","what":"телеметрия груза","where":"СМП","horizon":"2033","accepted":true}""")
        val стороны = (1..3).map { n ->
            router.handle("POST", "/v2/stakeholders", параметры, """{"name":"Сторона $n","role":"customer"}""")!!
                .body.path("code").asText()
        }
        стороны.forEachIndexed { i, код ->
            router.handle("POST", "/v2/needs", параметры,
                """{"statement":"нужда стороны ${i + 1} в связи","owner":"$код"}""")
        }
        val нужды = router.handle("GET", "/v2/entities", параметры + ("kind" to "need"), null)!!
            .body.path("items").map { it.path("code").asText() }
        router.handle("POST", "/v2/goals", параметры,
            """{"statement":"отслеживаемость перевозок","year":2033,"covers":${mapper.writeValueAsString(нужды)}}""")
        router.handle("POST", "/v2/constraints", параметры,
            """{"text":"полезная нагрузка — только регенеративная","category":"техническое"}""")
        router.handle("POST", "/v2/services", параметры,
            """{"name":"передача коротких сообщений","qos_class":"B′","covers":${mapper.writeValueAsString(нужды)}}""")
        // Класс обслуживания покрытой нужды — выход сцены 6 (решение владельца
        // 12.09): до неё нужда несёт TBR, здесь класс назначает человек.
        нужды.forEach { код ->
            router.handle("PATCH", "/v2/entities/$код", параметры,
                """{"fields":{"qos_class":"B′"},"author":"Иванов И.","reason":"класс назначен на сцене сервисов"}""")
        }
    }

    private fun фаза(): JsonNode = router.handle("GET", "/v2/phase", параметры, null)!!.body

    private fun сцена(ключ: String): JsonNode =
        фаза().path("scenes").single { it.path("key").asText() == ключ }

    private fun узел(код: String, имя: String, род: String, уровень: Int, вид: String) =
        router.handle("POST", "/v2/components", параметры,
            """{"code":"$код","name":"$имя","nature":"$род","level":$уровень,"kind":"$вид"}""")

    @Test
    fun `сцена 7 держится составом и развёртыванием, и говорит чем именно`() {
        assertEquals("open", сцена("7").path("state").asText(), "после сервисов сцена 7 открывается сама")
        assertTrue(
            сцена("7").path("blockers").toString().contains("узлов состава 0 из 3"),
            "пустой состав называется числом: ${сцена("7").path("blockers")}",
        )

        узел("SC", "Космический аппарат", "node", 1, "system")
        узел("OBC-CPU", "БЦВМ", "node", 4, "assembly")
        узел("OBC-SW", "ПО управления КА", "behaviour", 4, "assembly")

        assertTrue(
            сцена("7").path("blockers").toString().contains("OBC-SW"),
            "поведение без носителя держит сцену поимённо: ${сцена("7").path("blockers")}",
        )

        router.handle("POST", "/v2/components/deploy", параметры,
            """{"behaviour":"OBC-SW","node":"OBC-CPU","rationale":"поведение исполняется на БЦВМ"}""")
        assertTrue(
            сцена("7").path("blockers").toString().contains("базовый вариант не назван"),
            "остаётся последнее: выбор варианта с обоснованием — ${сцена("7").path("blockers")}",
        )

        концепция()
        assertEquals("done", сцена("7").path("state").asText(), сцена("7").path("blockers").toString())
    }

    /** Базовая концепция: вариант с обоснованием и отказами от объёма. */
    private fun концепция() {
        router.handle("POST", "/v2/concept", параметры,
            """{"variant":"V1","rationale":"единственный вариант, закрывающий все нужды в рамках Р2",
                "rejected":[{"variant":"V2","reason":"масса вне 12U…100 кг"}],
                "descopes":[{"text":"межспутниковая связь","impact":"задержка до 6 ч"}],
                "author":"Чернов Д."}""")
    }

    /**
     * Отказы от объёма читаются экраном и дописываются к решению.
     *
     * §9 отчёта о концепции миссии («Что вынесено за границы первой очереди»)
     * разворачивает `descopes` принятой концепции. Экран их не видел (ответ
     * маршрута их не нёс) и дописать не мог — KDP-A держалась неполнотой
     * документа (владелец, 21.09).
     */
    @Test
    fun `отказы от объёма видны экрану и дописываются к решению`() {
        составБезКонцепции()
        концепция()
        val список = router.handle("GET", "/v2/concept", параметры, null)!!.body.path("items").first()
        assertEquals(
            "межспутниковая связь",
            список.path("descopes").first().path("text").asText(),
            "отказы от объёма приходят экрану: без них §9 нечем наполнить",
        )

        val код = список.path("code").asText()
        router.handle("PATCH", "/v2/entities/$код", параметры,
            """{"fields":{"descopes":[{"text":"межспутниковая связь","impact":"задержка до 6 ч"},
                                      {"text":"собственная наземная сеть","impact":"аренда станций партнёра"}]},
                "author":"Чернов Д."}""")
        val стало = router.handle("GET", "/v2/concept", параметры, null)!!.body.path("items").first()
        assertEquals(2, стало.path("descopes").size(), "дописанный отказ лёг в то же решение")
    }

    @Test
    fun `базовый вариант без обоснования не записывается`() {
        составБезКонцепции()
        val отказ = runCatching {
            router.handle("POST", "/v2/concept", параметры, """{"variant":"V1","author":"Чернов Д."}""")
        }.exceptionOrNull()
        assertTrue(
            отказ?.message?.contains("обоснования") == true,
            "выбор без причины — не решение: ${отказ?.message}",
        )
        assertTrue(
            сцена("7").path("blockers").toString().contains("базовый вариант не назван"),
            "сцена остаётся открытой: ${сцена("7").path("blockers")}",
        )
    }

    @Test
    fun `сцена 8 не закрывается требованием на носителе чужой природы`() {
        составИКонцепция()
        val цель = store.list(Area.Project(проект), "goal").single()

        // Требование уровня «интерфейсное», посаженное на узел, — типовая ошибка.
        router.handle("POST", "/v2/requirements", параметры,
            """{"code":"RQ-I-01","level":"interface","title":"обмен кадрами",
                "statement":"Стык должен передавать кадры TM/TC.","category":"interface",
                "carrier":"OBC-CPU","verification_method":"test","ears_pattern":"ubiquitous",
                "acceptance_criteria":"кадр принят","source":[{"kind":"goal","ref":"${цель.id}"}]}""")

        val помеха = сцена("8").path("blockers").toString()
        assertTrue(помеха.contains("не той природы"), "сцена 8 держится природой носителя: $помеха")
        assertTrue(помеха.contains("RQ-I-01"), "разрыв называет требование: $помеха")
    }

    @Test
    fun `строка реестра несёт принятые как есть пометы линта — помета не пропадает`() {
        // Шип 5 §4: «снять линт-помету с причиной» — правка поля истины
        // `lint_acknowledged`; строка реестра получает его и прячет маркер.
        составИКонцепция()
        val цель = store.list(Area.Project(проект), "goal").single()
        router.handle("POST", "/v2/requirements", параметры,
            """{"code":"RQ-S-09","level":"system","title":"доставка",
                "statement":"Система должна доставлять сообщения.","category":"functional",
                "carrier":"OBC-CPU","verification_method":"test","ears_pattern":"ubiquitous",
                "acceptance_criteria":"сообщение доставлено","source":[{"kind":"goal","ref":"${цель.id}"}]}""")
        val правка = router.handle("PATCH", "/v2/entities/RQ-S-09", параметры,
            """{"fields":{"lint_acknowledged":[{"rule":"R-EARS","by":"Иванов И.","at":"2026-09-26","note":"так и задумано"}]},"author":"Иванов И."}""")!!
        assertEquals(200, правка.code, правка.body.toString())
        val строка = router.handle("GET", "/v2/requirements", параметры, null)!!.body.path("items")
            .first { it.path("code").asText() == "RQ-S-09" }
        assertEquals("R-EARS", строка.path("lint_acknowledged")[0].path("rule").asText())
        assertEquals("так и задумано", строка.path("lint_acknowledged")[0].path("note").asText())
    }

    @Test
    fun `сцены 7 и 8 прожиты — MCR открывается и фиксируется`() {
        составИКонцепция()
        val цель = store.list(Area.Project(проект), "goal").single()

        router.handle("POST", "/v2/components", параметры,
            """{"code":"IF-TTC","name":"кадры TM/TC","kind":"assembly","level":4,"nature":"node"}""")
        store.create(
            "IF-DATA-BUS", "interface", Area.Project(проект), "8",
            mapper.readTree(
                """{"name":"шина данных","type":"data",
                    "a":"${store.byCode(Area.Project(проект), "OBC-CPU")!!.id}",
                    "b":"${store.byCode(Area.Project(проект), "OBC-SW")!!.id}",
                    "direction":"bi","requirement_classes":["data"]}""",
            ),
            orbita.kernel.api.Provenance(orbita.kernel.api.Channel.MANUAL, "Чернов Д."),
        )

        fun требование(код: String, уровень: String, носитель: String, формулировка: String) =
            router.handle("POST", "/v2/requirements", параметры,
                """{"code":"$код","level":"$уровень","title":"требование $код",
                    "statement":"$формулировка","category":"functional","carrier":"$носитель",
                    "verification_method":"test","ears_pattern":"ubiquitous",
                    "acceptance_criteria":"проверено на испытании",
                    "source":[{"kind":"goal","ref":"${цель.id}"}]}""")!!

        требование("RQ-P-01", "project", "SC", "КА должен передавать сообщения перевозчиков не реже раза в сутки.")
        требование("RQ-S-01", "system", "OBC-CPU", "БЦВМ должна хранить принятые сообщения не менее 24 ч.")
        val последнее = требование(
            "RQ-I-01", "interface", "IF-DATA-BUS", "Шина должна передавать кадры TM/TC без потерь.",
        )
        assertEquals("interface", последнее.body.path("carrier_kind").asText(), "носитель развёрнут видом")
        assertTrue(последнее.body.path("notes").isEmpty, "формулировка по шаблону замечаний не даёт")

        assertEquals("done", сцена("8").path("state").asText(), сцена("8").path("blockers").toString())

        val mcr = фаза().path("gates").single { it.path("key").asText() == "MCR" }
        assertEquals(0, mcr.path("blocking").size(), "сцены прожиты — MCR открыт: ${mcr.path("blocking")}")
        val пройдена = router.handle("POST", "/v2/gates/MCR/pass", параметры, """{"author":"Чернов Д."}""")!!
        assertTrue(
            пройдена.body.path("gates").single { it.path("key").asText() == "MCR" }.path("passed").asBoolean(),
            "после выполнения всех условий точка фиксируется",
        )
    }

    @Test
    fun `базирование через маршрут отказывает списком, а незрелая технология даёт условный элемент`() {
        составИКонцепция()
        val цель = store.list(Area.Project(проект), "goal").single()

        // Требование с ЧИСЛОМ БЕЗ ЕДИНИЦЫ: это ворота базирования словами
        // истины (`lint_rules.hard_gates_only`, 19.09). Помета линта воротами
        // больше не считается — «слово цели» базирование не держит (З-15).
        router.handle("POST", "/v2/requirements", параметры,
            """{"code":"RQ-P-09","level":"project","title":"плохое","statement":"Необходимо обеспечить связь.",
                "category":"functional","carrier":"SC","verification_method":"test","ears_pattern":"ubiquitous",
                "acceptance_criteria":"—","source":[{"kind":"goal","ref":"${цель.id}"}]}""")
        val безЕдиницы = store.byCode(Area.Project(проект), "RQ-P-09")!!
        store.update(
            безЕдиницы.id,
            безЕдиницы.doc.deepCopy<com.fasterxml.jackson.databind.node.ObjectNode>().apply {
                putObject("measure").put("value", 100)
            },
            orbita.kernel.api.Provenance(orbita.kernel.api.Channel.MANUAL, "Чернов Д."),
        )

        val отказ = router.handle("POST", "/v2/baselines", параметры,
            """{"name":"SRR","kind":"functional","gate":"SRR","author":"Чернов Д."}""")!!
        assertEquals(409, отказ.code, "набор с помехами не базируется")
        val причины = отказ.body.path("blockers").toString()
        assertTrue(причины.contains("RQ-P-09"), "отказ называет объект: $причины")
        assertTrue(причины.contains("без единицы"), "ворота истины названы словами: $причины")
        assertTrue(!причины.contains("слово цели"), "помета линта воротами не считается: $причины")

        // Правим формулировку и величину, добавляем незрелую технологию на узел.
        val плохое = store.byCode(Area.Project(проект), "RQ-P-09")!!
        store.update(
            плохое.id,
            плохое.doc.deepCopy<com.fasterxml.jackson.databind.node.ObjectNode>()
                .put("statement", "КА должен передавать сообщения не реже раза в сутки.").apply {
                    putObject("measure").put("value", 1).put("unit", "сут")
                },
            orbita.kernel.api.Provenance(orbita.kernel.api.Channel.MANUAL, "Чернов Д."),
        )
        store.create(
            "TECH-ISL", "technology", Area.Project(проект), "10",
            mapper.readTree(
                """{"name":"межспутниковая линия","component":"${store.byCode(Area.Project(проект), "SC")!!.id}",
                    "trl_current":4,"trl_required":6,"required_by":"PDR"}""",
            ),
            orbita.kernel.api.Provenance(orbita.kernel.api.Channel.MANUAL, "Чернов Д."),
        )

        val снимок = router.handle("POST", "/v2/baselines", параметры,
            """{"name":"SRR","kind":"functional","gate":"SRR","author":"Чернов Д."}""")!!
        assertEquals(201, снимок.code, снимок.body.toString())
        val условные = снимок.body.path("items").filter { it.path("firmness").asText() == "conditional" }
        assertTrue(
            условные.any { it.path("code").asText() == "RQ-P-09" && it.path("conditional_on").asText() == "TECH-ISL" },
            "требование на узле незрелой технологии входит условным: ${снимок.body.path("items")}",
        )
        assertTrue(
            условные.first().path("why").asText().contains("TRL 4"),
            "условие названо словами: ${условные.first().path("why")}",
        )
    }

    /** Сцена 7 целиком: состав, развёртывание, базовая концепция. */
    private fun составИКонцепция() {
        составБезКонцепции()
        концепция()
    }

    private fun составБезКонцепции() {
        узел("SC", "Космический аппарат", "node", 1, "system")
        узел("OBC-CPU", "БЦВМ", "node", 4, "assembly")
        узел("OBC-SW", "ПО управления КА", "behaviour", 4, "assembly")
        router.handle("POST", "/v2/components/deploy", параметры,
            """{"behaviour":"OBC-SW","node":"OBC-CPU","rationale":"поведение исполняется на БЦВМ"}""")
    }
}
