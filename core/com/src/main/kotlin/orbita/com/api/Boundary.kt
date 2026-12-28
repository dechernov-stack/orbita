// Граница модуля (TZ-MOD-002, TZ-COM-007): каждый вход валидируется по схеме
// целевого типа; невалидные данные отклоняются с путём до поля, правилом и,
// для нарушений Р1–Р9, идентификатором ADR (TZ-MOD-003). Объекты ядра шага 2
// принимаются через контур требований: связи выводятся из документов.
package orbita.com.api

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ObjectNode
import orbita.mod.model.CoreType
import orbita.mod.model.Lifecycle
import orbita.mod.model.inputVersionsComplete
import orbita.mod.model.resolveScenario
import orbita.mod.schema.SchemaRegistry
import orbita.mod.schema.SchemaValidationException
import orbita.mod.schema.ValidationError
import orbita.mod.store.ModelViolationException
import orbita.mod.store.tx
import orbita.mod.store.LinkStore
import orbita.mod.store.ObjectStore
import orbita.mod.store.ParamStore
import orbita.mod.store.ResultStore
import orbita.mod.store.StoredObject
import orbita.bal.VisibilityPrecompute
import orbita.net.LoRaWanAdapter
import orbita.net.validateAdapterContract
import orbita.kernel.api.projectMissionClass
import orbita.out.DemandViews
import orbita.out.Matrices
import orbita.out.MaturityReports
import orbita.out.ScreenViews
import orbita.out.SpacecraftViews
import orbita.ai.PromptPackageBuilder
import orbita.ai.ProposalScreening
import orbita.ai.ResponseParser
import orbita.out.WizardViews
import orbita.req.ReqService
import orbita.usr.TerminalRules
import java.sql.Connection

class Boundary(private val registry: SchemaRegistry, private val conn: Connection) {

    val objects = ObjectStore(conn)

    init {
        // Печать подписывает единицы тем же справочником, что и экраны:
        // «12 кг», а не «12 kg» — второй таблицы подписей не заводится.
        orbita.out.PrintHumanizer.unitLabel = orbita.req.UnitLabels()::label
        orbita.out.PrintHumanizer.enumLabel = orbita.req.EnumLabels()::label
    }
    val auth = orbita.mod.store.AuthStore(conn)
    val links = LinkStore(conn)
    val params = ParamStore(conn)
    val results = ResultStore(conn)
    val req = ReqService(conn, registry)
    val matrices = Matrices(req)
    val maturity = MaturityReports(req)

    /** Готовые строки экранов: расчётов в клиенте нет (STEP-6 §3.2). */
    val screens = ScreenViews(req)

    /** Экраны мастера Ш1–Ш7 (STEP-7-9 §9.1). */
    val wizard = WizardViews(req)

    /** Экран 4: карта спроса — слои и веса считаются здесь (TZ-USR-004). */
    val demand = DemandViews()

    /** Экран 5: бюджеты аппарата — масса, энергетика, линии, маяк (TZ-KA). */
    val spacecraft = SpacecraftViews()
    /** ADR-044: узлы КА дерева состава и сборка контракта аппарата из них. */
    val carriers: Carriers by lazy { Carriers(this) }
    /** ADR-046: граф трассировки и impact — проекция модели без хранимых координат. */
    val traceGraph: TraceGraph by lazy { TraceGraph(this) }
    /** ADR-050: модели системы — ответ на вопрос, а не файл. */
    val systemModels: SystemModels by lazy { SystemModels(this) }

    /**
     * ИИ-контур (TZ-AI). Генерация происходит ВНЕ системы: инженер копирует
     * пакет во внешний интерфейс LLM и вставляет ответ обратно. Здесь —
     * сборка пакета, локальный разбор и структурный фильтр.
     */
    val packages = PromptPackageBuilder(registry = registry)
    val parser = ResponseParser()
    val screening = ProposalScreening()

    /** Расчётный контур шага 3: адаптер протокола и предрасчёт геометрии. */
    val protocolAdapter = LoRaWanAdapter()
    val visibility = VisibilityPrecompute()

    /** Импорт — третий канал в модель (шаг 14, ADR-024): правовой режим источников. */
    val importPolicy = orbita.mod.model.ImportPolicy()

    /**
     * Рабочий слой (шаг 15): ввод, правка и отмена через интерфейс. Правила —
     * те же, что у приёма и импорта; собственных у форм нет.
     */
    val editing: Editing by lazy { Editing(this) }

    /** Спина процесса (блок B, ADR-029): прохождение точек и возвраты. */
    val gatePassing: GatePassing by lazy { GatePassing(this) }

    /** Процесс к точке (МВП-П1): задания-разрывы и личный разрез готовности. */
    val processTasks: ProcessTasks by lazy { ProcessTasks(this) }

    /** Сравнение построений (МВП-М2) — из того же интеграла видимости. */
    val compareMetrics: orbita.bal.CompareMetrics by lazy {
        orbita.bal.CompareMetrics(visibility)
    }

    /** Служба ИИ (П5): профиль → промпт → вызов → фильтр → журнал. */
    // Ж-01: перегрузка модели повторяется трижды (2 · 4 · 8 с) — запрос
    // идемпотентен, в модель до акцепта человеком ничего не пишется
    /** Вызовы службы фоновой задачей (ADR-069): сеть в фоне, база на потоке запросов. */
    val aiJobs: AiJobs by lazy { AiJobs(ai) }

    val ai: AiService by lazy {
        AiService(this, orbita.ai.RetryingTransport(orbita.ai.HttpProviderTransport()))
    }

    /** Соединение — журналу вызовов и прочим служебным хранилищам. */
    val connection: Connection get() = conn

    /**
     * Роутер v2 (фасад совместимости, ТЗ-BACKEND §3).
     *
     * Собирается здесь, потому что здесь уже есть соединение с БД. Ядро v2
     * работает со своей схемой `orbita_kernel` и ничего не знает о таблицах
     * первой версии; движок процесса читает шаблон фазы с полки.
     */
    fun v2Router(): orbita.api.internal.V2Router {
        val mapper = com.fasterxml.jackson.databind.ObjectMapper()
        val store = orbita.kernel.api.KernelFactory.entityStore(conn, mapper)
        val links = orbita.kernel.api.KernelFactory.linkRegistry(conn)
        // Миграция понятий при старте (шип 4 §1): нужда — много носителей,
        // интерес — список у стороны. Идемпотентна; отказ не роняет стенд, а
        // называется в журнале.
        runCatching { orbita.knowledge.api.KnowledgeFactory.migrateConcepts(store, links, mapper) }
            .onSuccess { итоги -> итоги.forEach { println("orbita core: $it") } }
            .onFailure { println("orbita core: миграция понятий не прошла — ${it.message}") }
        // Поставщик узла — полем (диф 27.09-b): связи «владеет» сторона → узел,
        // записанные до дифа, переносятся в поле узла и снимаются.
        runCatching { orbita.architecture.api.ArchitectureFactory.migrateSuppliers(store, links) }
            .onSuccess { println("orbita core: $it") }
            .onFailure { println("orbita core: миграция поставщика не прошла — ${it.message}") }
        // Противоречия фактов по правилу 26.09 (блокер ПМИ-8): только у
        // однозначного; перечни («нуждается в: …») спором больше не красятся.
        runCatching { orbita.knowledge.api.KnowledgeFactory.recountContradictions(store, links, mapper) }
            .onSuccess { итоги -> итоги.forEach { println("orbita core: $it") } }
            .onFailure { println("orbita core: пересчёт противоречий не прошёл — ${it.message}") }
        val корень = java.nio.file.Path.of(System.getenv("ORBITA_REPO_ROOT") ?: ".")
        // Умолчание стенда для НОВЫХ проектов: поле знаний v2 (синтез, сверка,
        // ранг доверия). Переменную среды читает только граница — маршруты
        // спрашивают KnowledgeFlag, иначе правило размазывается по коду.
        // До зелёной меры ПМИ-6 переменная не выставлена, и умолчание
        // выключено: проект прохода живёт по-прежнему.
        orbita.kernel.api.KnowledgeFlag.newProjectsDefault =
            orbita.kernel.api.KnowledgeFlag.defaultFrom(
                System.getenv(orbita.kernel.api.KnowledgeFlag.DEFAULT_ENV),
            )
        val шаблоны = корень.resolve("docs/tz/v2/полки-порождённые")
        val полки = orbita.library.api.LibraryFactory.shelves(store) { код ->
            val файл = шаблоны.resolve(
                when (код) {
                    "PHT-9001" -> "ШАБЛОН-ФАЗЫ-PRE-A-NASA.json"
                    "PHT-9002" -> "ШАБЛОН-ФАЗЫ-PHASE-A-NASA.json"
                    else -> "$код.json"
                },
            ).toFile()
            if (файл.isFile) mapper.readTree(файл) else null
        }
        // Контуры волны 3 собираются ДО оценщика: они приносят ему условия
        // сцен 7–8, которые сам оценщик знать не может (он слоем ниже).
        val требования = orbita.requirements.api.RequirementsFactory.requirements(store, links, mapper)
        // Что из формулировки держит базирование — истина онтологии, не код
        // требований: правила П13–П20 остались пометами (журнал ПМИ-7, З-15).
        val снимки = orbita.requirements.api.RequirementsFactory.baselines(
            store, links, mapper,
            hardGates = orbita.knowledge.schema.GeneratedOntology.hardGatesOnly,
        )
        val архитектура = orbita.architecture.api.ArchitectureFactory.architecture(store, links, mapper)
        val программатика = orbita.programmatics.api.ProgrammaticsFactory.programmatics(store, mapper)
        val проверкиТребований = orbita.requirements.api.RequirementsFactory.gateChecks(store, снимки, links)
        val проверкиАрхитектуры = orbita.architecture.api.ArchitectureFactory.gateChecks(store, архитектура)
        val проверкиПрограмматики =
            orbita.programmatics.api.ProgrammaticsFactory.gateChecks(store, программатика)
        // Записи точек (шип D): пройденность, решения и замечания — в реестре,
        // а не в памяти api: зафиксированный MCR переживает перезапуск.
        val записиТочек = orbita.api.internal.GateRecords(store, mapper)
        // Условия про документы заводятся ниже, когда есть сам порт документов;
        // оценщик спрашивает их при вызове, а не при сборке.
        var проверкиДокументов: orbita.readiness.api.ExtraChecks? = null
        // Условия про точки (позиции экспертиз, матрица зрелости, даты точек
        // фазы) — слой над контурами: им нужен шаблон фазы и записи точек.
        var проверкиТочек: orbita.readiness.api.ExtraChecks? = null
        val оценщик = orbita.readiness.api.ReadinessFactory.gateEvaluator(
            store, links,
            scenesDone = { emptySet() },
            gatesPassed = { p -> записиТочек.passed(p) },
            extra = { проект, условие ->
                проверкиТребований.of(проект, условие)
                    ?: проверкиАрхитектуры.of(проект, условие)
                    ?: проверкиПрограмматики.of(проект, условие)
                    ?: проверкиДокументов?.of(проект, условие)
                    ?: проверкиТочек?.of(проект, условие)
            },
            kindTitle = { вид -> runCatching { orbita.kernel.schema.GeneratedKinds.of(вид).title }.getOrDefault(вид) },
            // Чем закрывается нужда — истина онтологии (`need.coverage_expected`):
            // сцена 6 считает только нужды, которые закрываются сервисом.
            needCoverage = orbita.knowledge.api.Coverage.resolver(store, links),
        )
        val движок = orbita.process.api.ProcessFactory.engine(
            // Шаблон читается С ПОЛКИ; файл поставки — запасной путь, пока
            // полка не загружена (см. EntityShelves.phaseTemplate).
            template = { код -> полки.phaseTemplate(код) },
            evaluator = оценщик,
            passedGates = { p -> записиТочек.passed(p) },
            findings = { p -> записиТочек.findings(p) },
            decisions = { p -> записиТочек.decisions(p) },
            phaseOf = { p -> записиТочек.phaseOf(p) },
            onDecision = { p, точка, кем, исход, помета, фаза -> записиТочек.record(p, точка, кем, исход, помета, фаза) },
            // Шип G: после KDP-A проект живёт по шаблону Phase A — он записан в
            // проекте решением точки, а экземпляры сцены аванпроекта — по
            // узлам состава нужного вида.
            // Профиль проекта (класс миссии): какие анализы рода миссии он
            // называет — условия шаблона с полем profile видны только при них.
            profileAnalyses = { p ->
                store.projectMissionClass(p)?.doc?.path("analyses")
                    ?.mapNotNull { it.path("key").asText("").ifBlank { null } }?.toSet()
            },
            phaseTemplateOf = { p ->
                записиТочек.phaseTemplateOf(p) ?: run {
                    // Проекты, прошедшие KDP-A до шипа G: шаблон фазы не записан —
                    // берётся с полки по имени фазы и записывается один раз
                    // вместе с точками (ADR-067 «Последствия»).
                    val фаза = записиТочек.phaseOf(p)
                    val шаблон = фаза?.let { ф -> полки.of("phase_template").firstOrNull { it.doc.path("phase").asText("") == ф }?.code }
                    шаблон?.also { код ->
                        записиТочек.setPhaseTemplate(p, код, "движок: шаблон фазы по имени фазы")
                        записиТочек.ensureGates(p, полки.phaseTemplate(код))
                    }
                }
            },
            onTemplateOpened = { p, код ->
                записиТочек.setPhaseTemplate(p, код)
                записиТочек.ensureGates(p, полки.phaseTemplate(код))
            },
            instances = { p, вид ->
                store.list(orbita.kernel.api.Area.Project(p), "component")
                    .filter { it.status != "cancelled" && it.doc.path("kind").asText("") == вид }
                    .sortedBy { it.code }
                    .map { it.code to it.doc.path("name").asText(it.code) }
            },
            gatePlan = { проект ->
                // Пройденная точка — днём решения, остальные — плановой датой.
                store.list(orbita.kernel.api.Area.Project(проект), "gate")
                    .associate { it.code to (it.doc.path("decided_at").asText("").ifBlank { it.doc.path("planned_date").asText("") }) }
                    .filterValues { it.isNotBlank() }
            },
            // Методология ЖЦ — данными полки: входные потоки сцен берутся
            // оттуда, имена стадий и экспертиз в интерфейс не идут.
            processReference = { полки.of("lifecycle_process_reference").firstOrNull()?.doc },
            // Счёт выходов мероприятий: числа берутся из данных, а не из
            // состояния движка — иначе схема разойдётся с моделью.
            outputCounter = { проект, вид ->
                store.list(orbita.kernel.api.Area.Project(проект), вид)
                    // Снятое с учёта выходом не считается: «требования к
                    // системе 1/3» сверху при «0 из 3» снизу — это счёт
                    // отменённой записи (проход владельца, 18.09).
                    .filter { it.status != "cancelled" }
                    .count { вид != "intent" || it.status == "accepted" }
            },
            sceneWindows = { проект ->
                store.list(orbita.kernel.api.Area.Project(проект), "plan").lastOrNull()
                    ?.doc?.path("scene_windows")
                    ?.associate {
                        it.path("scene").asText() to
                            (it.path("start").asText("") to it.path("end").asText(""))
                    }
                    ?.filterValues { it.first.isNotBlank() }
                    .orEmpty()
            },
        )
        val знания = orbita.knowledge.api.KnowledgeFactory.intake(store, links, mapper, полки)
        val постановка = orbita.formulation.api.FormulationFactory.formulation(
            store, links,
            // Чем закрывается нужда — истина онтологии: матрица не спрашивает
            // сервиса у нужды регулятора или поставщика.
            needCoverage = orbita.knowledge.api.Coverage.resolver(store, links),
        )
        val волна3 = orbita.api.internal.ReqArchRoutes(store, требования, снимки, архитектура, mapper)
        // Свёртки моделей нужны и маршрутам волны 4, и мостику (сигнал массы
        // против рамки): один экземпляр на оба — второй считал бы то же самое.
        val модели = orbita.models.api.ModelsFactory.models(store, mapper)
        val волна4 = orbita.api.internal.ModelRoutes(
            store,
            модели,
            orbita.models.api.ModelsFactory.variants(store),
            orbita.models.api.ModelsFactory.impact(store, links),
            программатика,
            mapper,
        )
        // Живой контур: разбор входного документа — один вызов на версию,
        // ответ кэшируется отпечатком промпта (решение владельца 06.09).
        // Бюджет живых вызовов (часть Б): 50 $ на проект до KDP-B; служба
        // вызовов — единственная дверь к транспорту, пропуск до сети.
        val бюджетВызовов = orbita.ai.api.AiFactory.budget(store, mapper)
        val служба = orbita.ai.api.AiFactory.service(store, mapper = mapper, budget = бюджетВызовов)
        // Документы идут ПЕРЕД фронтом волны 4: без них выходы сцен висят
        // в воздухе, и проход владельца проверять нечем.
        val документы = orbita.documents.api.DocumentsFactory.documents(
            store, links,
            // Шаблон документа читается С ПОЛКИ: в образе стенда каталога
            // поставки нет, и файл — только запасной путь разработчика.
            template = { код ->
                полки.item(код)?.doc
                    ?: шаблоны.resolve("ШАБЛОН-" + код.uppercase() + ".json").toFile()
                        .takeIf { it.isFile }?.let { mapper.readTree(it) }
            },
            mapper = mapper,
            // «Написать связно» идёт тем же контуром, что разбор: журнал
            // вызовов один, и видно, за что заплачено.
            writer = { проект, промпт ->
                val ответ = служба.ask(проект, "document_render", промпт)
                ответ.text to ответ.model
            },
        )
        проверкиДокументов = orbita.documents.api.DocumentsFactory.gateChecks(документы)
        проверкиТочек = orbita.api.internal.PointChecks(
            store, записиТочек, документы,
            roles = { p -> runCatching { auth.listRoles(p) }.getOrDefault(emptyMap()) },
        ) { p ->
            runCatching { полки.phaseTemplate(записиТочек.phaseTemplateOf(p) ?: "PHT-9001") }.getOrNull()
        }
        val документыМаршруты = orbita.api.internal.DocRoutes(
            store, документы, mapper,
            // Связный текст и печать — фоновыми заданиями (шип 4 §4): сеть и Typst в фоне, база на потоке запросов.
            jobs = orbita.api.internal.DocumentJobs(документы, служба),
        ) { полки.phaseTemplate("PHT-9001") }
        val точки = orbita.api.internal.PointRoutes(движок, записиТочек, mapper)
        // База знаний и инструменты модели (шип 4 §2): индекс ядра, словарь, полки, сцены фазы.
        val индексЗнаний = orbita.knowledge.api.KnowledgeFactory.index(
            store,
            orbita.kernel.api.KernelFactory.textIndex(conn, mapper, orbita.ai.api.AiFactory.embeddingDim()),
            orbita.ai.api.AiFactory.embeddings(mapper), mapper,
        )
        val инструментыМодели = orbita.api.internal.ModelToolbox(
            store, orbita.knowledge.api.KnowledgeFactory.glossary(store, mapper, links), индексЗнаний, движок, mapper,
        )
        // Разбор фоновой задачей (ADR-069): сеть в фоне, база — на потоке запросов.
        // Очередь одна: ею же идёт партия каталога (шип 4 §3).
        val очередьРазбора = orbita.ai.api.AiFactory.atomizeJobs(store, знания, служба, mapper)
        val знанияМаршруты = orbita.api.internal.KnowledgeRoutes(
            знания,
            orbita.ai.api.AiFactory.atomize(store, знания, служба, mapper) { проект -> инструментыМодели.tools() to инструментыМодели.handler(проект) },
            служба,
            mapper,
            jobs = очередьРазбора,
            // Чтение документа в постановку одним вызовом (РЕШЕНИЕ-ЧИТАТЬ-СМЫСЛ, 15.09).
            read = orbita.ai.api.AiFactory.readDocument(store, знания, служба, mapper),
            importStatement = orbita.ai.api.AiFactory.importStatement(store, знания, служба, mapper),
            // Раздача нужд по целям и сервисам (решение владельца 17.09).
            distribute = orbita.ai.api.AiFactory.distributeNeeds(store, links, служба, mapper),
            // Раздача ТРЕБОВАНИЙ по целям (просьба владельца 20.09): условие
            // сцены 8 «каждая цель покрыта требованием» закрывается картой.
            distributeGoals = orbita.ai.api.AiFactory.distributeGoals(store, служба, mapper),
            // Ворота сверки (знания v2): без реестра маршрут не знает флага проекта
            // и пускал бы несверенный ввод — на стенде ворота были бы выключены.
            store = store,
            // Сценарии сцены 9 предложением из сервисов и цепочек Arcadia (шип 1, п. 1.7).
            proposeScenarios = orbita.ai.api.AiFactory.proposeScenarios(store, служба, mapper),
            // Функции → узлы (сцена 7) — четвёртая раздача на общем порядке.
            allocateFunctions = orbita.ai.api.AiFactory.allocateFunctions(store, служба, mapper),
            // Деривация требований узла вниз (§2.1 шипа 6): помощник Phase A,
            // предложения ручным прогоном. links — для суммы бюджета и связи derives.
            derive = orbita.ai.api.AiFactory.deriveRequirements(store, знания, служба, mapper, links),
            // Функции из шагов сценариев (§2.2 шипа 6): помощник Phase A, проект целиком.
            deriveFn = orbita.ai.api.AiFactory.deriveFunctions(store, знания, служба, mapper),
            // Стыки из обменов узла (§2.3 шипа 6): помощник Phase A, срез — узел.
            deriveIf = orbita.ai.api.AiFactory.deriveInterfaces(store, знания, служба, mapper),
            // Анкета узла из паспорта изделия поставщика (§2.4 шипа 6): помощник
            // Phase A, срез — узел: поставщик, его документ, анкета из полки.
            deriveQp = orbita.ai.api.AiFactory.deriveParameters(store, знания, служба, mapper),
            // Риски из разрывов фазы (§2.5 шипа 6): помощник Phase A, срез —
            // фаза целиком: разрывы машина находит сама, модель только пишет
            // формулировку; links — покрытие целей и суммы бюджетов.
            deriveRisks = orbita.ai.api.AiFactory.deriveRisks(store, знания, links, служба, mapper),
        )
        // Обмен (шип F): служба StrictDoc — по ORBITA_STRICTDOC_URL, снимки
        // .sdoc — в томе файлов стенда рядом с базированиями документов.
        val обмен = orbita.api.internal.ExchangeRoutes(
            store,
            orbita.exchange.api.ExchangeFactory.exchange(store, links, знания, mapper),
            движок, документы, mapper,
        )
        val внешняяМодель = orbita.api.internal.ExternalModelRoutes(
            orbita.architecture.api.ArchitectureFactory.externalModel(store, mapper), mapper,
        )
        // ——— Поле знаний v2 (флаг проекта knowledge_v2) ———
        //
        // Контур собирается ЦЕЛИКОМ и всегда: развилку держит флаг проекта, а
        // не сборка стенда. Один стенд держит проект прохода ПМИ-5 (прежний
        // порядок) и новый проект одновременно, поэтому «не собирать на
        // старом стенде» тут не годится — собирать пришлось бы дважды.
        //
        // Ступень 1 сверки (ключ идентичности, без токенов) собирается ОДИН
        // раз и отдаётся семантике как `deterministic`: собери её служба
        // заново — и кандидат-факты разошлись бы по двум сверкам.
        val сверкаПоКлючу = orbita.knowledge.api.KnowledgeFactory.reconcile(
            store, links, mapper, полки, intake = знания,
        )
        val сверка = orbita.ai.api.AiFactory.reconcile(store, сверкаПоКлючу, служба, mapper)
        // Синтез — фоновой задачей (ADR-069): он идёт по всему полю и считается
        // минутами, а однопоточный стенд на прямом вызове замолчал бы весь срок.
        val синтез = orbita.ai.api.AiFactory.synthesisJobs(store, знания, служба, mapper)
        // Исследование службы ИИ не получает ВОВСЕ: внешний контур на то и
        // внешний — мера «журнал ИИ после формулирования и запуска не
        // прирастает» держится сборкой, а не обещанием.
        val исследование = orbita.knowledge.api.KnowledgeFactory.research(
            store, links, mapper, полки, intake = знания,
        )
        val проверка = orbita.documents.api.DocumentsFactory.verification(store, links, документы, mapper)
        val синтезМаршруты = orbita.api.internal.SynthesisRoutes(
            store, синтез, сверка, mapper, links,
            // Шаблон EARS определяется по форме формулировки (истина схем:
            // `ears_pattern: accept:auto`) — правило живёт в модуле требований.
            ears = { формулировка -> требования.detectEars(формулировка).schemaName },
            // Единицу узнаёт СПРАВОЧНИК (полка LIB, решение ранга ADR): без
            // него «P95 не более 180 мин» дало бы показателем «95 не».
            units = UnitBoundary.registryOf(this)?.let { реестр -> { е: String -> реестр.known(е) } },
        )
        val сверкаМаршруты = orbita.api.internal.ReconcileRoutes(store, сверка, знания, mapper)
        val исследованиеМаршруты = orbita.api.internal.ResearchRoutes(store, исследование, mapper)
        val проверкаМаршруты = orbita.api.internal.VerifyRoutes(store, документы, проверка, mapper)
        // Мостик ведущего и рабочий лист специалиста (шип 2, экран 6): очередь
        // решений, блокирующие точки, команда и сигналы — из уже сосчитанного
        // движком, программатикой, моделями и постановкой.
        // Проверка качества шага: правила сцен бесплатно, роли-линзы — живым
        // вызовом через ту же службу (бюджет, журнал, кэш).
        val проверкаКачества = orbita.ai.api.AiFactory.quality(store, links, служба, mapper)
        val источники = orbita.api.internal.SourceRoutes(
            store, links,
            канон = { p, м -> runCatching { знания.canon(p, м) }.getOrNull()?.takeIf { it.isNotEmpty() }?.associate { it.anchor to it.text } },
            mapper = mapper,
        )
        // Помощники на шагах (пункт 3 карты): срез и сводка — машиной, предложения —
        // одним вызовом службы; принятие идёт ручной формой волны 4 (те же
        // проверки), принятому — объявленное допущение реестра источников.
        val помощники = orbita.api.internal.StepHelpers(
            store, служба, бюджетВызовов, mapper,
            форма = { метод, путь, p, тело -> волна4.handle(метод, путь, mapOf("project" to p), тело) },
            допущение = { p, запись, владелец, точка, чем ->
                val тело = mapper.createObjectNode().put("target", запись).put("way", "assumption")
                    .put("owner", владелец).put("confirm_by", точка).put("validation", чем).put("author", владелец)
                источники.handle("POST", "/v2/sources", mapOf("project" to p), тело.toString(), null)
            },
        )
        // Ведущий по методике (Э3): где проект, сцена и запись — через тот же
        // маршрутизатор, что у экрана: ведущий пишет только ручными формами.
        val маршрутизатор = arrayOfNulls<orbita.api.internal.V2Router>(1)
        fun черезМаршруты(метод: String, путь: String, p: String, тело: String?) =
            маршрутизатор[0]?.handle(метод, путь, mapOf("project" to p), тело)
        val ведущий = orbita.api.internal.Guide(
            store, служба, mapper,
            next = { p -> черезМаршруты("GET", "/v2/next", p, null)?.takeIf { it.code == 200 }?.body },
            scene = { p, ключ ->
                черезМаршруты("GET", "/v2/phase", p, null)?.takeIf { it.code == 200 }?.body
                    ?.path("scenes")?.firstOrNull { it.path("key").asText() == ключ }
            },
            форма = { метод, путь, p, тело -> черезМаршруты(метод, путь, p, тело) },
            допущение = { p, запись, владелец, точка, чем ->
                val тело = mapper.createObjectNode().put("target", запись).put("way", "assumption")
                    .put("owner", владелец).put("confirm_by", точка).put("validation", чем).put("author", владелец)
                источники.handle("POST", "/v2/sources", mapOf("project" to p), тело.toString(), null)
            },
            tools = инструментыМодели.tools(),
            handler = { p -> инструментыМодели.handler(p) },
        )
        val мостикМаршруты = orbita.api.internal.BridgeRoutes(
            store, движок, mapper,
            formulation = постановка, programmatics = программатика, models = модели,
            intake = знания,
            budget = бюджетВызовов,
            quality = проверкаКачества,
            helpers = { p, сцена -> помощники.forScene(p, сцена) },
            ai = { orbita.ai.api.AiFactory.configured() },
        )
        return orbita.api.internal.V2Router(
            store, links, движок, полки, знания, постановка, mapper, волна3, волна4,
            документыМаршруты, знанияМаршруты, точки, обмен, внешняяМодель,
            синтезМаршруты, сверкаМаршруты, исследованиеМаршруты, проверкаМаршруты,
            bridgeRoutes = мостикМаршруты,
            budgetRoutes = orbita.api.internal.BudgetRoutes(бюджетВызовов, mapper, orbita.ai.api.AiFactory.provider()),
            qualityRoutes = orbita.api.internal.QualityRoutes(проверкаКачества, движок, mapper),
            jointResearchRoutes = orbita.api.internal.JointResearchRoutes(
                store, orbita.ai.api.AiFactory.jointResearch(store, links, исследование, знания, служба, mapper), mapper,
            ),
            // Диспут и Delphi на решениях: позиции ролей и сводка, оценки
            // раундами — живые вызовы через ту же службу (бюджет, журнал, кэш).
            decisionRoutes = orbita.api.internal.DecisionRoutes(
                orbita.ai.api.AiFactory.disputes(store, служба, mapper),
                orbita.ai.api.AiFactory.delphi(store, служба, mapper),
                mapper,
            ),
            // Источники значений (пункт 5 карты): документ проверяется по канону
            // материала — якорь и цитата должны быть в тексте блока.
            sourceRoutes = источники,
            helperRoutes = orbita.api.internal.HelperRoutes(помощники, mapper),
            guideRoutes = orbita.api.internal.GuideRoutes(ведущий, mapper, orbita.api.internal.ProfileBuilder(store, служба, mapper)),
            // Экспертиза сервисом foresight (§3.5): адрес и ключ — окружением стенда;
            // нет их — запросы ждут, значения остаются допущениями.
            expertiseRoutes = orbita.api.internal.ExpertiseRoutes(
                orbita.api.internal.Expertise(
                    store, mapper, orbita.api.internal.HttpExpertiseClient.fromEnv(mapper),
                    правка = { p, код, поля, кто, зачем ->
                        val тело = mapper.createObjectNode().put("author", кто).put("reason", зачем)
                        тело.set<JsonNode>("fields", поля)
                        черезМаршруты("PATCH", "/v2/entities/$код", p, тело.toString())
                    },
                    источник = { p, тело -> источники.handle("POST", "/v2/sources", mapOf("project" to p), тело.toString(), null) },
                ),
                mapper,
            ),
            // Замер (пункт 8 карты): маршрут — сцены и точки шаблонов обеих
            // фаз, время до точки — по решениям точек, расход — по бюджету.
            trialRoutes = orbita.api.internal.TrialRoutes(
                store, mapper,
                маршрут = {
                    val шаблоныФаз = listOf("PHT-9001", "PHT-9002").mapNotNull { runCatching { полки.phaseTemplate(it) }.getOrNull() }
                    orbita.api.internal.TrialRoutes.Маршрут(
                        scenes = шаблоныФаз.flatMap { ш -> ш.path("scenes").map { it.path("key").asText() to it.path("title").asText("") } },
                        gates = шаблоныФаз.flatMap { ш -> ш.path("points").map { it.path("key").asText() to it.path("title").asText("").ifBlank { it.path("key").asText() } } },
                    )
                },
                проверяемые = { проверкаКачества.scenes().toSet() },
                точки = { p ->
                    val прошли = записиТочек.passed(p)
                    записиТочек.decisions(p).filter { it.key in прошли && it.value.outcome == "approve" }.mapValues { it.value.at }
                },
                расход = { p -> бюджетВызовов.state(p).let { it.spentUsd to it.unpriced } },
                источники = { p -> источники.counts(p) },
                поВидам = { p -> бюджетВызовов.state(p).byKind },
            ),
            // База знаний (шип 4 §2): индекс ядра + эмбеддинги провайдера, если он задан окружением.
            searchRoutes = orbita.api.internal.SearchRoutes(индексЗнаний, mapper),
            jobs = очередьРазбора,
            // Материал файлом (docx · pdf · xlsx · pptx): текст извлекает тот же
            // разбор, что у документов v1 — канон в markdown; формат — на границе.
            extract = { имя, байты ->
                orbita.out.DocumentParse.parse(имя, байты)?.canonMd?.takeIf { it.isNotBlank() }
                    ?: orbita.out.TextExtractor.extract(имя, байты)
            },
            // Единицы v2 — из ОДНОЙ истины: записи вида `unit` полки LIB
            // (§0.1 шипа 6). /v2/units, Normalize и пикер читают их из хранилища;
            // граница v1-реестр сюда больше не пробрасывает.
        ).also { маршрутизатор[0] = it }
    }

    /** Реестр схем — службе ИИ: предложение проверяется схемой целевого вида. */
    val schemas: SchemaRegistry get() = registry

    private val terminalRules = TerminalRules(registry)

    /**
     * Приём объекта ядра. Типы контура требований идут через ReqService —
     * прикладные правила (Р9, flow down) и связи из документа; сценарий
     * сохраняется напрямую после валидации по схеме.
     */
    fun ingest(
        type: CoreType,
        json: String,
        createdBy: String = "api",
        projectId: String = orbita.mod.store.ObjectStore.DEFAULT_PROJECT,
    ): StoredObject = when (type) {
        CoreType.Need -> req.ingestNeed(json, createdBy, projectId)
        CoreType.Service -> req.ingestService(json, createdBy, projectId)
        CoreType.Requirement -> req.ingestRequirement(json, createdBy, projectId)
        CoreType.Component -> req.ingestComponent(json, createdBy, projectId)
        // CR-003: свидетельства, валидации и интерфейсы — самостоятельные объекты
        CoreType.Evidence -> req.ingestEvidence(json, createdBy, projectId)
        CoreType.Validation -> req.ingestValidation(json, createdBy, projectId)
        CoreType.Interface -> req.ingestInterface(json, createdBy, projectId)
        CoreType.Risk -> req.ingestRisk(json, createdBy, projectId)
        CoreType.Conops -> req.ingestConops(json, createdBy, projectId)
        CoreType.Function -> req.ingestFunction(json, createdBy, projectId)
        CoreType.ModelElement -> req.ingestModelElement(json, createdBy, projectId)
        CoreType.ArchLink -> req.ingestArchLink(json, createdBy, projectId)
        CoreType.SystemModel -> req.ingestSystemModel(json, createdBy, projectId)
        CoreType.FunctionChain -> req.ingestFunctionChain(json, createdBy, projectId)
        // ADR-052: слои Arcadia — способность (OA) и логический компонент (LA)
        CoreType.Capability -> req.ingestCapability(json, createdBy, projectId)
        CoreType.LogicalComponent -> req.ingestLogicalComponent(json, createdBy, projectId)
        CoreType.MissionGoal -> req.ingestMissionGoal(json, createdBy, projectId)
        // Блок C: замечание обзора несёт правило закрытия сверх схемы
        CoreType.ReviewItem -> {
            val doc = parse(json)
            registry.require(type.schemaName, doc)
            req.requireApplicationRules("review_item", doc)
            store(type, doc, createdBy, projectId)
        }
        // Блок C: альтернативы, стоимость, ODA, WBS — схема и статусная модель;
        // ADR-030: исходный документ — тем же общим путём
        CoreType.Alternative, CoreType.CostEstimate, CoreType.Oda, CoreType.WbsElement,
        CoreType.AiProfile, CoreType.SourceDocument,
        // Библиотечные полки (СТРУКТУРА-БИБЛИОТЕКИ §2) — общим путём: схема
        // и статусная модель, прикладных правил сверх схемы у полок нет
        CoreType.NormativeDocument, CoreType.MissionClass, CoreType.StakeholderProfile -> {
            val doc = parse(json)
            validate(type, doc)
            store(type, doc, createdBy, projectId)
        }
        CoreType.ComponentUsage -> {
            val doc = parse(json)
            validate(type, doc)   // схема + правила В2.1: дерево, ацикличность
            val stored = store(type, doc, createdBy, projectId)
            // появление ЕДИНСТВЕННОГО корня раздаёт носителя проектным
            // требованиям (ОТВЕТЫ-Т1-ДОП §2) — автором действия, не службой
            req.autoAllocateOnRoot(projectId, createdBy)
            stored
        }
        CoreType.TypicalRisk, CoreType.LibraryFragment, CoreType.DocumentTemplate,
        CoreType.SectionText, CoreType.SavedView, CoreType.Task, CoreType.UnitRegistry,
        // Ф-13: стейкхолдер проекта — простой объект по схеме, как полочные виды
        CoreType.Glossary, CoreType.GeoMask, CoreType.PropertyForm, CoreType.Stakeholder,
        // Чек-лист обзора — данные полки: инспекция ведётся по нему, но
        // сам он такой же объект по схеме, как прочие полочные виды
        CoreType.PhaseTask, CoreType.ReviewChecklist, CoreType.QualityDictionary -> {
            val doc = parse(json)
            registry.require(type.schemaName, doc)
            store(type, doc, createdBy, projectId)
        }
        // Решение проверяется правилом C3 сверх схемы; технология, проект и
        // выпуск документа — схема и статусная модель, общий путь сохранения
        CoreType.Decision -> {
            val doc = parse(json)
            registry.require(type.schemaName, doc)
            req.requireApplicationRules("decision", doc)
            store(type, doc, createdBy, projectId)
        }
        CoreType.DocumentIssue -> {
            val doc = parse(json)
            registry.require(type.schemaName, doc)
            // Шаг 17 C5: создание — это выпуск. Сразу approved не бывает:
            // одобрение — отдельное действие поверх выпущенного.
            if (doc.path("status").asText() != "issued") {
                throw orbita.mod.store.ModelViolationException(
                    "C5: выпуск создаётся со статусом issued; approved — правкой выпущенного"
                )
            }
            store(type, doc, createdBy, projectId)
        }
        CoreType.Technology, CoreType.Project -> {
            val doc = parse(json)
            registry.require(type.schemaName, doc)
            // круг 2 стартового потока: порядок дат вех — одно правило
            req.requireApplicationRules(type.dbType, doc)
            // проект — контейнер сам себе (ADR-022): контекст ему не нужен
            val owner = if (type == CoreType.Project) doc["id"].asText() else projectId
            store(type, doc, createdBy, owner)
        }
        CoreType.Scenario -> {
            val doc = parse(json)
            registry.require(type.schemaName, doc)
            if (doc is ObjectNode) stampInputVersions(doc)
            // Ссылки разрешаются ДО сохранения: сценарий со ссылкой в никуда
            // не расчётный случай, а обещание невоспроизводимого результата.
            val problems = resolveScenario(doc) { ref -> objects.current(ref)?.let { CoreType.byDbType(it.type) } } +
                inputVersionsComplete(doc)
            if (problems.isNotEmpty()) {
                throw ModelViolationException("сценарий ${doc.path("id").asText()}: " + problems.joinToString("; "))
            }
            requireRefsInProject(doc, projectId)
            store(type, doc, createdBy, projectId)
        }
        // CR-005/ADR-021: входы моделирования. Прикладных правил связей у них
        // нет — только схема и статусная модель, поэтому общий путь сохранения.
        // ADR-044: модель аппарата растворена в дереве состава — отдельный
        // объект больше не заводится; старые читаются из истории.
        CoreType.Spacecraft -> throw ModelViolationException(
            "ADR-044: вид spacecraft растворён в дереве состава — заведите узел КА " +
                "(component с profile.role = spacecraft) и его поддерево",
        )
        CoreType.Constellation, CoreType.DemandMap,
        CoreType.TerminalProfile, CoreType.GroundStations, CoreType.ProtocolAdapter -> {
            val doc = parse(json)
            registry.require(type.schemaName, doc)
            if (type == CoreType.TerminalProfile) {
                // класс терминала подчиняется правилам TZ-USR-001 сверх схемы
                terminalRules.validate(doc).takeIf { it.isNotEmpty() }
                    ?.let { throw SchemaValidationException(type.schemaName, it) }
            }
            store(type, doc, createdBy, projectId)
        }
    }

    /**
     * ADR-022: ссылки сценария не создают связей, поэтому граница проекта
     * проверяется здесь — сценарий одного проекта не считает по входам другого.
     */
    private fun requireRefsInProject(doc: JsonNode, projectId: String) {
        orbita.mod.model.SCENARIO_REF_FIELDS.keys.forEach { field ->
            val ref = doc.path(field).asText("")
            if (ref.isBlank()) return@forEach
            val target = objects.current(ref) ?: return@forEach
            if (target.projectId != projectId) {
                throw ModelViolationException(
                    "ADR-022: сценарий проекта $projectId ссылается на $ref " +
                        "чужого проекта ${target.projectId}"
                )
            }
        }
    }

    /**
     * Проверка документа БЕЗ сохранения — теми же функциями, что и приём:
     * схема вида плюс прикладные правила (`requireApplicationRules`), плюс
     * особенности отдельных видов. Используется правкой через интерфейс
     * (шаг 15 §1.3), чтобы у форм не завёлся собственный набор правил.
     */
    fun validate(type: CoreType, doc: JsonNode) {
        // Интерфейс схемы своего вида не имеет: в CoreType он делит схему
        // с элементом, а его id ей не соответствует — приём тоже её не требует.
        if (type != CoreType.Interface) registry.require(type.schemaName, doc)
        req.requireApplicationRules(type.dbType, doc)
        when (type) {
            CoreType.TerminalProfile -> terminalRules.validate(doc).takeIf { it.isNotEmpty() }
                ?.let { throw SchemaValidationException(type.schemaName, it) }

            CoreType.Scenario -> {
                if (doc is ObjectNode) stampInputVersions(doc)
                val problems = resolveScenario(doc) { ref -> objects.current(ref)?.let { CoreType.byDbType(it.type) } } +
                    inputVersionsComplete(doc)
                if (problems.isNotEmpty()) {
                    throw ModelViolationException(
                        "сценарий ${doc.path("id").asText()}: " + problems.joinToString("; ")
                    )
                }
            }

            else -> {}
        }
    }

    /** Сохранение объекта, у которого прикладных правил связей нет: схема и статус. */
    private fun store(type: CoreType, doc: JsonNode, createdBy: String, projectId: String): StoredObject {
        val lifecycle = doc.path("lifecycle")
        return objects.create(
            id = doc["id"].asText(),
            type = type.dbType,
            doc = doc,
            status = Lifecycle.valueOf(lifecycle.path("status").asText(Lifecycle.Draft.name)),
            version = lifecycle.path("version").asText("1"),
            createdBy = createdBy,
            projectId = projectId,
        )
    }

    /**
     * Валидация контракта между модулями без сохранения (TZ-COM-007).
     * Профиль терминала дополнительно проходит правила классов (TZ-USR-001).
     */
    fun validateContract(schemaName: String, json: String): List<ValidationError> = when (schemaName) {
        "contracts/terminal-profile" -> terminalRules.validate(parse(json))
        // адаптер без нисходящего канала несовместим с Р5/Р6 — правило вне схемы (TZ-NET-002)
        "contracts/protocol-adapter" -> registry.validate(schemaName, parse(json)) +
            validateAdapterContract(parse(json)).map {
                ValidationError("/mac/downlink_supported", "compatibility", it, adr = "ADR-005 (Р5)")
            }
        else -> registry.validate(schemaName, parse(json))
    }

    /** Границы «всё или ничего» для пакетных операций (импорт, ADR-024). */
    fun <T> transaction(block: () -> T): T = conn.tx(block)

    /** Ошибки схемы вида БЕЗ исключения — пакетный отчёт до записи. */
    fun schemaProblems(type: CoreType, doc: JsonNode): List<ValidationError> =
        if (type == CoreType.Interface) emptyList() else registry.validate(type.schemaName, doc)

    /** Проверка по имени схемы: Д2 — ответ службы схемой без объекта модели. */
    fun schemaProblems(schemaName: String, doc: JsonNode): List<ValidationError> =
        registry.validate(schemaName, doc)

    fun schemaNames(): List<String> = registry.names

    /** Схема вида как документ — правке нужны обязательные поля (шаг 15). */
    fun rawSchema(name: String): JsonNode = registry.raw(name)

    /** Допускает ли схема вида поле верхнего уровня — служебные поля правки
     *  навешиваются только тем, чья схема их несёт. */
    fun schemaAllows(type: CoreType, field: String): Boolean =
        registry.raw(type.schemaName).path("properties").has(field)

    /**
     * Схема с раскрытыми ссылками — для форм ввода (шаг 15 §2). Форма строится
     * ПО СХЕМЕ: перечень полей, обязательность и допустимые значения приходят
     * из нормативной структуры, а не переписываются в клиент, где разошлись бы
     * с ней молча. Клиенту незачем ходить за общими схемами отдельно.
     */
    fun bundledSchema(name: String): JsonNode = inline(registry.raw(name), mutableSetOf(name))

    private fun inline(node: JsonNode, seen: MutableSet<String>): JsonNode {
        if (node.isArray) {
            val arr = (node as com.fasterxml.jackson.databind.node.ArrayNode).deepCopy()
            for (i in 0 until arr.size()) arr.set(i, inline(arr[i], seen))
            return arr
        }
        if (!node.isObject) return node
        val obj = (node as com.fasterxml.jackson.databind.node.ObjectNode).deepCopy()
        val ref = obj.path("\$ref").asText("")
        if (ref.startsWith(SCHEMA_URI_PREFIX)) {
            val target = ref.removePrefix(SCHEMA_URI_PREFIX).removeSuffix(".schema.json")
            // Циклическая ссылка оставляется ссылкой: форма покажет её полем
            // структурного ввода, а не уйдёт в бесконечную подстановку.
            if (target in seen) return obj
            val resolved = inline(registry.raw(target), (seen + target).toMutableSet())
            val merged = (resolved as com.fasterxml.jackson.databind.node.ObjectNode).deepCopy()
            merged.remove(listOf("\$id", "\$schema"))
            // собственные поля ссылки (description и т.п.) важнее общих
            obj.properties().forEach { (k, v) -> if (k != "\$ref") merged.set<JsonNode>(k, v) }
            return merged
        }
        obj.properties().toList().forEach { (k, v) -> obj.set<JsonNode>(k, inline(v, seen)) }
        return obj
    }

    private companion object {
        const val SCHEMA_URI_PREFIX = "https://kis.local/schemas/"
    }

    /**
     * Показ автора (круг 2 портфеля §1.3) — ОДИН на систему: карта авторов →
     * учётка → отображаемое имя. «system» на экраны не выходит: это
     * безымянный служебный след, а не человек. Живёт здесь, потому что имена
     * авторов показывает не только портфель — активность схемы потока тоже.
     */
    fun humanAuthor(name: String): String {
        val login = auth.authorMap()[name] ?: name.takeIf { auth.displayNameOf(it) != null }
        return login?.let { auth.displayNameOf(it) }
            ?: if (orbita.req.ServiceAuthors.isService(name)) "служебная запись" else name
    }

    private fun parse(json: String): JsonNode = registry.parse(json)
    /**
     * Фиксация версий входов сценария (V008, TZ-MOD-007): версию знает система,
     * а не инженер — форма ввода словаря версий и не нужна, и вредна: версия,
     * набранная из головы, разойдётся с хранилищем молча. Явно заданные версии
     * НЕ перетираются: это заявка «считаю по той версии», и расхождение с
     * текущей — предмет stale-каскада, а не тихой правки.
     */
    private fun stampInputVersions(doc: ObjectNode) {
        val versions = doc.withObject("/input_versions")
        orbita.mod.model.SCENARIO_REF_FIELDS.keys.forEach { field ->
            val ref = doc.path(field).asText("")
            if (ref.isNotBlank() && versions.path(ref).isMissingNode) {
                objects.current(ref)?.let { versions.put(ref, it.version) }
            }
        }
    }

}
