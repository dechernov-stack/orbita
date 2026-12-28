// Фабрика живого контура: наружу отдаются порты, реализация невидима.
package orbita.ai.api

import com.fasterxml.jackson.databind.ObjectMapper
import orbita.ai.internal.Atomizer
import orbita.ai.internal.BackgroundAtomizer
import orbita.ai.internal.BackgroundSynthesizer
import orbita.ai.internal.DocumentReader
import orbita.ai.internal.FunctionAllocationDistributor
import orbita.ai.internal.FunctionDeriver
import orbita.ai.internal.GoalCoverageDistributor
import orbita.ai.internal.InterfaceDeriver
import orbita.ai.internal.QuestionnaireDeriver
import orbita.ai.internal.RiskDeriver
import orbita.ai.internal.ScenarioProposer
import orbita.ai.internal.NeedDistributor
import orbita.ai.internal.RequirementDeriver
import orbita.ai.internal.StatementImporter
import orbita.ai.internal.HttpTransport
import orbita.ai.internal.JournalService
import orbita.ai.internal.RetryingTransport
import orbita.ai.internal.SemanticReconciler
import orbita.ai.internal.Synthesizer
import orbita.kernel.api.EntityStore
import orbita.knowledge.api.FactIntake
import orbita.knowledge.api.Intake
import orbita.knowledge.api.KnowledgeFactory
import orbita.knowledge.api.Reconcile

/** Разбор материала живым вызовом: канон → факты с якорями. */
fun interface Atomize {
    fun atomize(project: String, material: String, intent: String, author: String): FactIntake
}

/**
 * Чтение документа в постановку одним вызовом (РЕШЕНИЕ-ЧИТАТЬ-СМЫСЛ, 15.09).
 * Прочитанное ложится запуском постановки — тем же экраном и тем же акцептом,
 * что и синтез из поля.
 */
fun interface ReadDocument {
    fun read(project: String, material: String, author: String): SynthesisRun
}

/**
 * Эталон постановки → предложения (ПМИ-7): чего чтение не добрало против
 * эталона, добирается пакетом тем же экраном и тем же акцептом.
 */
fun interface ImportStatement {
    fun import(project: String, material: String, statement: com.fasterxml.jackson.databind.JsonNode, author: String): SynthesisRun
}

/**
 * Деривация требований узла вниз (§2.1 шипа 6) — образец помощника Phase A:
 * машина находит родительские требования узла и ставит ворота, модель
 * формулирует, предложения ложатся РУЧНЫМ прогоном постановки. Кнопка карточки
 * узла ведёт в «Предложения» с отбором по этому прогону.
 */
fun interface DeriveRequirements {
    fun derive(project: String, node: String, author: String): SynthesisRun
}

/**
 * Вывод функций узлов из шагов сценариев (§2.2 шипа 6) — помощник Phase A:
 * машина находит шаги с участником-узлом, модель формулирует функцию, всё
 * ложится РУЧНЫМ прогоном постановки. Кнопка сцены 9 ведёт в «Предложения» по
 * прогону. Проект целиком — срез по всем сценариям.
 */
fun interface DeriveFunctions {
    fun derive(project: String, author: String): SynthesisRun
}

/**
 * Стыки из обменов (§2.3 шипа 6) — помощник Phase A: машина находит обмены,
 * пересекающие границу узла, и внешних участников сценариев, модель
 * формулирует стык (стороны, тип и направление словами истины), всё ложится
 * РУЧНЫМ прогоном постановки. Кнопка A4/A5 карточки узла («стыки узла») ведёт
 * в «Предложения» по прогону. Срез — узел и его соседи за границей.
 */
fun interface DeriveInterfaces {
    fun derive(project: String, node: String, author: String): SynthesisRun
}

/**
 * Анкета узла из паспорта изделия (§2.4 шипа 6) — помощник Phase A: машина
 * находит поставщика узла (грань «Поставщик») и его документ роли supplier,
 * модель формулирует величины анкеты с дословной цитатой и якорем; всё ложится
 * РУЧНЫМ прогоном постановки, ворота — срез и сторож чисел. Кнопка «параметры»
 * строки долга узла ведёт в «Предложения» по прогону.
 */
fun interface DeriveParameters {
    fun derive(project: String, node: String, author: String): SynthesisRun
}

/**
 * Риски из разрывов фазы (§2.5 шипа 6) — помощник Phase A: машина сама находит
 * разрывы (TRL ниже порога точки · пустые грани лестницы · запас бюджета ниже
 * политики · цели без требований), модель лишь переформулирует готовое
 * условие · событие · последствие; модели нет — формулировка шаблонная, ИИ не
 * на критическом пути. Кнопка реестра рисков (A8) ведёт в «Предложения»
 * по прогону, приём — та же сверка.
 */
fun interface DeriveRisks {
    fun derive(project: String, author: String): SynthesisRun
}

/**
 * Раздача нужд по целям и сервисам одним вызовом (решение владельца 17.09):
 * полные перечни проекта → карта связей предложениями; приём массовый и
 * обратимый.
 */
interface DistributeNeeds {
    fun distribute(project: String, author: String): DistributionRun
    fun latest(project: String): DistributionRun?
    fun view(project: String, run: String): DistributionRun
    fun accept(project: String, run: String, chosen: List<String>, author: String, reason: String): DistributionAccepted
    fun undo(project: String, run: String, author: String): DistributionUndone
}

/**
 * Сценарии сцены 9 предложением из сервисов проекта и цепочек полки Arcadia
 * (шип 1, п. 1.7): один вызов → сценарии с шагами «участник — что происходит»,
 * приём галками, откат.
 */
interface ProposeScenarios {
    fun propose(project: String, author: String): ScenarioProposalRun
    fun latest(project: String): ScenarioProposalRun?
    fun view(project: String, run: String): ScenarioProposalRun
    fun accept(project: String, run: String, chosen: List<String>, author: String): ScenariosAccepted
    fun undo(project: String, run: String, author: String): ScenariosUndone
}

object AiFactory {
    /** Эмбеддинги для базы знаний (шип 4 §2): провайдер из окружения, без него — null (поиск лексический). */
    fun embeddings(mapper: ObjectMapper = ObjectMapper()): orbita.knowledge.api.Embeddings? =
        orbita.ai.internal.HttpEmbeddings.fromEnv(mapper)

    /** Размерность вектора провайдера (ORBITA_EMBED_DIM), умолчание 1024. */
    fun embeddingDim(): Int = orbita.ai.internal.HttpEmbeddings.dimFromEnv()


    /** Сценарии сцены 9 предложением — из сервисов и цепочек Arcadia, приём обратимый. */
    fun proposeScenarios(
        store: EntityStore,
        service: AiService,
        mapper: ObjectMapper = ObjectMapper(),
    ): ProposeScenarios {
        val работник = ScenarioProposer(store, service, mapper)
        return object : ProposeScenarios {
            override fun propose(project: String, author: String) = работник.propose(project, author)
            override fun latest(project: String) = работник.latest(project)
            override fun view(project: String, run: String) = работник.view(project, run)
            override fun accept(project: String, run: String, chosen: List<String>, author: String) =
                работник.accept(project, run, chosen, author)
            override fun undo(project: String, run: String, author: String) = работник.undo(project, run, author)
        }
    }

    /**
     * Поставщик моделей — окружением стенда: `ORBITA_AI_PROVIDER=openrouter`
     * (модели разных компаний одним ключом, стоимость в ответе) либо прямой
     * канал (умолчание). Ключ — `ORBITA_AI_KEY` у обоих.
     */
    fun provider(): String =
        System.getenv("ORBITA_AI_PROVIDER")?.trim()?.lowercase()?.takeIf { it.isNotBlank() } ?: "anthropic"

    /**
     * Настроен ли канал живых вызовов: ключ есть, а у OpenRouter названа и
     * модель по умолчанию. Нет — служба работает закрытым контуром, и
     * следующий шаг не зовёт туда, где нужна модель.
     */
    fun configured(env: (String) -> String? = System::getenv): Boolean {
        val ключ = env("ORBITA_AI_KEY")?.isNotBlank() == true
        val openrouter = env("ORBITA_AI_PROVIDER")?.trim()?.lowercase() == "openrouter"
        return ключ && (!openrouter || env("ORBITA_AI_MODEL")?.isNotBlank() == true)
    }

    /** Транспорт по умолчанию: выбранный поставщик с тремя попытками при перегрузке. */
    fun transport(mapper: ObjectMapper = ObjectMapper()): Transport =
        if (provider() == "openrouter") RetryingTransport(orbita.ai.internal.OpenRouterTransport(mapper))
        else RetryingTransport(HttpTransport(mapper))

    /** Модель по умолчанию выбранного поставщика — для оценки вызова без явной модели. */
    private fun defaultModel(): String =
        System.getenv("ORBITA_AI_MODEL")?.takeIf { it.isNotBlank() }
            ?: if (provider() == "openrouter") "" else "claude-sonnet-5"

    /**
     * Бюджет живых вызовов: лимит проекта (умолчание 50 $ до KDP-B, решение
     * владельца 26.12), цены — перечнем OpenRouter и `ORBITA_AI_PRICES` стенда.
     */
    fun budget(store: EntityStore, mapper: ObjectMapper = ObjectMapper()): Budget {
        // Прежняя пара цен стенда (`ORBITA_AI_PRICE_IN/_OUT`) — цена модели по умолчанию.
        val вход = System.getenv("ORBITA_AI_PRICE_IN")?.toDoubleOrNull()
        val выход = System.getenv("ORBITA_AI_PRICE_OUT")?.toDoubleOrNull()
        val пара = orbita.ai.internal.Prices {
            if (вход != null && выход != null && defaultModel().isNotBlank()) mapOf(defaultModel() to orbita.ai.internal.Price(вход, выход))
            else emptyMap()
        }
        val стенда = orbita.ai.internal.Prices.layered(
            orbita.ai.internal.Prices.fromJson(mapper, System.getenv("ORBITA_AI_PRICES")), пара,
        )
        val цены = if (provider() == "openrouter") {
            val адрес = System.getenv("ORBITA_AI_URL")?.takeIf { it.isNotBlank() }
                ?: orbita.ai.internal.OpenRouterTransport.DEFAULT_URL
            orbita.ai.internal.Prices.layered(стенда, orbita.ai.internal.OpenRouterPrices(mapper, адрес))
        } else стенда
        return orbita.ai.internal.ProjectBudget(store, цены, orbita.ai.internal.BudgetConfig.fromEnv(defaultModel()), mapper)
    }

    /**
     * Совместное исследование: ответы нескольких исполнителей разных компаний
     * на вопросы задачи исследования; модели, которых система спрашивает сама, —
     * `ORBITA_AI_RESEARCH_MODELS` (через запятую, «компания/модель»).
     */
    fun jointResearch(
        store: EntityStore,
        links: orbita.kernel.api.LinkRegistry?,
        research: orbita.knowledge.api.Research,
        intake: Intake,
        service: AiService?,
        mapper: ObjectMapper = ObjectMapper(),
        models: List<String> = System.getenv("ORBITA_AI_RESEARCH_MODELS").orEmpty()
            .split(',').map { it.trim() }.filter { it.isNotBlank() },
    ): JointResearch = orbita.ai.internal.JointResearchService(store, links, research, intake, service, models, mapper)

    /** Диспут на решениях: позиции ролей, ведущий без модели, сводка — через службу вызовов. */
    fun disputes(
        store: EntityStore,
        service: AiService?,
        mapper: ObjectMapper = ObjectMapper(),
        models: List<String> = System.getenv("ORBITA_AI_RESEARCH_MODELS").orEmpty()
            .split(',').map { it.trim() }.filter { it.isNotBlank() },
    ): Disputes = orbita.ai.internal.DisputeService(store, service, models, mapper)

    /** Оценки Delphi: анонимные раунды, медиана и разброс; роли ИИ — через службу вызовов. */
    fun delphi(store: EntityStore, service: AiService?, mapper: ObjectMapper = ObjectMapper()): Delphi =
        orbita.ai.internal.DelphiService(store, service, mapper)

    /** Проверка качества шага: правила сцен и роли-линзы через службу вызовов. */
    fun quality(
        store: EntityStore,
        links: orbita.kernel.api.LinkRegistry?,
        service: AiService?,
        mapper: ObjectMapper = ObjectMapper(),
    ): Quality = orbita.ai.internal.SceneQuality(store, links, service, mapper)

    fun service(
        store: EntityStore,
        transport: Transport = transport(),
        mapper: ObjectMapper = ObjectMapper(),
        budget: Budget? = null,
    ): AiService = JournalService(store, transport, mapper, budget)

    fun atomize(
        store: EntityStore,
        intake: Intake,
        service: AiService,
        mapper: ObjectMapper = ObjectMapper(),
        /** Инструменты модели по проекту (шип 4 §2): набор и исполнитель; нет — прежний промпт с подстановкой. */
        toolbox: ((String) -> Pair<List<Tool>, ToolHandler>)? = null,
    ): Atomize {
        val работник = Atomizer(store, intake, service, mapper, toolbox)
        return Atomize { project, material, intent, author ->
            работник.atomize(project, material, intent, author)
        }
    }

    /**
     * Чтение документа в постановку. Собирается из двух внутренних работников:
     * читатель добывает понятия с цитатами, синтез кладёт их запуском — форма
     * записи на экране одна, и второй её копии нет.
     */
    fun readDocument(
        store: EntityStore,
        intake: Intake,
        service: AiService,
        mapper: ObjectMapper = ObjectMapper(),
    ): ReadDocument {
        val читатель = DocumentReader(store, intake, service, mapper)
        val синтез = Synthesizer(store, intake, service, mapper)
        return ReadDocument { project, material, author ->
            читатель.readInto(project, material, author, синтез)
        }
    }

    /**
     * Вывод функций узлов из шагов сценариев (§2.2 шипа 6): деривер добывает
     * функции с основанием-шагом, синтез кладёт их РУЧНЫМ прогоном — та же
     * запись и приём, что у деривации требований.
     */
    fun deriveFunctions(
        store: EntityStore,
        intake: Intake,
        service: AiService,
        mapper: ObjectMapper = ObjectMapper(),
    ): DeriveFunctions = DeriveFunctions { project, author ->
        FunctionDeriver(store, intake, service, mapper)
            .deriveInto(project, author, Synthesizer(store, intake, service, mapper))
    }

    /**
     * Стыки из обменов (§2.3 шипа 6): деривер добывает стык с основанием-
     * обменом, синтез кладёт его РУЧНЫМ прогоном — та же запись и приём, что у
     * деривации требований и функций.
     */
    fun deriveInterfaces(
        store: EntityStore,
        intake: Intake,
        service: AiService,
        mapper: ObjectMapper = ObjectMapper(),
    ): DeriveInterfaces = DeriveInterfaces { project, node, author ->
        InterfaceDeriver(store, intake, service, mapper)
            .deriveInto(project, node, author, Synthesizer(store, intake, service, mapper))
    }

    /**
     * Анкета узла из паспорта изделия (§2.4 шипа 6): деривер добывает величину
     * с основанием-документом и якорем, синтез кладёт её РУЧНЫМ прогоном —
     * та же запись и приём, что у деривации стыков и требований.
     */
    fun deriveParameters(
        store: EntityStore,
        intake: Intake,
        service: AiService,
        mapper: ObjectMapper = ObjectMapper(),
    ): DeriveParameters = DeriveParameters { project, node, author ->
        QuestionnaireDeriver(store, intake, service, mapper)
            .deriveInto(project, node, author, Synthesizer(store, intake, service, mapper))
    }

    /**
     * Риски из разрывов фазы (§2.5 шипа 6): деривер добывает разрывы четырёх
     * источников своими портами (архитектура · программатика · бюджеты ·
     * реестр связей), синтез кладёт предложения РУЧНЫМ прогоном — та же
     * запись и приём, что у остальных помощников шипа 6.
     */
    fun deriveRisks(
        store: EntityStore,
        intake: Intake,
        links: orbita.kernel.api.LinkRegistry,
        service: AiService,
        mapper: ObjectMapper = ObjectMapper(),
    ): DeriveRisks = DeriveRisks { project, author ->
        RiskDeriver(
            store, links,
            orbita.architecture.api.ArchitectureFactory.architecture(store, links, mapper),
            orbita.programmatics.api.ProgrammaticsFactory.programmatics(store, mapper),
            KnowledgeFactory.budgets(store, links, mapper),
            service, mapper,
        ).deriveInto(project, author, Synthesizer(store, intake, service, mapper))
    }

    /**
     * Деривация требований узла вниз (§2.1 шипа 6). Собирается из двух
     * работников: деривер добывает дочерние требования с основанием-родителем,
     * синтез кладёт их РУЧНЫМ прогоном — форма записи и приём те же, что у
     * чтения и синтеза поля.
     */
    fun deriveRequirements(
        store: EntityStore,
        intake: Intake,
        service: AiService,
        mapper: ObjectMapper = ObjectMapper(),
        /** Реестр связей: без него бюджетной пометы нет (принятые доли — по связи derives). */
        links: orbita.kernel.api.LinkRegistry? = null,
    ): DeriveRequirements = DeriveRequirements { project, node, author ->
        // Меры и бюджеты строятся на вызов: снимок справочника и связей свежий к прогону.
        val budgets = links?.let { KnowledgeFactory.budgets(store, it, mapper) }
        val деривер = RequirementDeriver(
            store, intake, service, KnowledgeFactory.measures(store, mapper), budgets, mapper,
        )
        деривер.deriveInto(project, node, author, Synthesizer(store, intake, service, mapper))
    }

    /** Эталон постановки предложениями — той же записью запуска, что и чтение. */
    fun importStatement(
        store: EntityStore,
        intake: Intake,
        service: AiService,
        mapper: ObjectMapper = ObjectMapper(),
    ): ImportStatement {
        val импорт = StatementImporter(store, intake, mapper)
        val синтез = Synthesizer(store, intake, service, mapper)
        return ImportStatement { project, material, statement, author ->
            импорт.import(project, material, statement, author, синтез)
        }
    }

    /**
     * Раздача функций по узлам состава (сцена 7) — четвёртый случай общего
     * порядка раздачи: связь `allocated_to`, пишется поле функции.
     */
    fun allocateFunctions(
        store: EntityStore,
        service: AiService,
        mapper: ObjectMapper = ObjectMapper(),
    ): DistributeNeeds {
        val раздача = FunctionAllocationDistributor(store, service, mapper)
        return object : DistributeNeeds {
            override fun distribute(project: String, author: String) = раздача.distribute(project, author)
            override fun latest(project: String) = раздача.latest(project)
            override fun view(project: String, run: String) = раздача.view(project, run)
            override fun accept(project: String, run: String, chosen: List<String>, author: String, reason: String) =
                раздача.accept(project, run, chosen, author, reason)
            override fun undo(project: String, run: String, author: String) = раздача.undo(project, run, author)
        }
    }

    /** Раздача нужд по целям и сервисам — один вызов, приём обратимый. */
    fun distributeNeeds(
        store: EntityStore,
        links: orbita.kernel.api.LinkRegistry?,
        service: AiService,
        mapper: ObjectMapper = ObjectMapper(),
    ): DistributeNeeds {
        val раздача = NeedDistributor(store, links, service, mapper)
        return object : DistributeNeeds {
            override fun distribute(project: String, author: String) = раздача.distribute(project, author)
            override fun latest(project: String) = раздача.latest(project)
            override fun view(project: String, run: String) = раздача.view(project, run)
            override fun accept(project: String, run: String, chosen: List<String>, author: String, reason: String) =
                раздача.accept(project, run, chosen, author, reason)
            override fun undo(project: String, run: String, author: String) = раздача.undo(project, run, author)
        }
    }

    /**
     * Раздача требований по целям — один вызов, приём обратимый (20.09).
     *
     * Порядок тот же, что у раздачи нужд: предложения, отметки, «Принять»,
     * «Отменить». Разница в том, ЧТО записывается: не связь, а источник
     * требования — условие сцены 8 смотрит на него.
     */
    fun distributeGoals(
        store: EntityStore,
        service: AiService,
        mapper: ObjectMapper = ObjectMapper(),
    ): DistributeNeeds {
        val раздача = GoalCoverageDistributor(store, service, mapper)
        return object : DistributeNeeds {
            override fun distribute(project: String, author: String) = раздача.distribute(project, author)
            override fun latest(project: String) = раздача.latest(project)
            override fun view(project: String, run: String) = раздача.view(project, run)
            override fun accept(project: String, run: String, chosen: List<String>, author: String, reason: String) =
                раздача.accept(project, run, chosen, author, reason)
            override fun undo(project: String, run: String, author: String) = раздача.undo(project, run, author)
        }
    }

    /** Разбор фоновой задачей (ADR-069): сеть в фоне, база на потоке запросов. */
    fun atomizeJobs(
        store: EntityStore,
        intake: Intake,
        service: AiService,
        mapper: ObjectMapper = ObjectMapper(),
    ): AtomizeJobs = BackgroundAtomizer(Atomizer(store, intake, service, mapper), service)

    // ——— Поле знаний v2: синтез и вторая ступень сверки ———
    //
    // Здесь же объявлен договор о реализациях: `Synthesizer(store, intake,
    // service, mapper)`, `BackgroundSynthesizer(synthesizer, service)` и
    // `SemanticReconciler(store, deterministic, service, mapper)`. Наружу они
    // не видны — снаружи модуль виден только портами этого пакета.

    /**
     * Синтез постановки из поля: срез поля → предложения понятий.
     *
     * Служба отдаёт ПРЕДЛОЖЕНИЯ и принятое не меняет: единственный путь
     * изменения модели — сверка. Знания службе нужны целиком (факты, темы,
     * принятые сущности), поэтому `Intake` приходит сюда, как и разбору.
     */
    fun synthesize(
        store: EntityStore,
        intake: Intake,
        service: AiService,
        mapper: ObjectMapper = ObjectMapper(),
    ): Synthesize {
        val работник = Synthesizer(store, intake, service, mapper)
        return Synthesize { project, trigger, author -> работник.synthesize(project, trigger, author) }
    }

    /**
     * Синтез фоновой задачей (ADR-069): сеть в фоне, база на потоке запросов.
     *
     * Синтез идёт по всему полю и считается минутами; на однопоточном стенде
     * прямой вызов означает молчание сервера всё это время — та же беда, из-за
     * которой разбор уехал в фон.
     */
    fun synthesisJobs(
        store: EntityStore,
        intake: Intake,
        service: AiService,
        mapper: ObjectMapper = ObjectMapper(),
    ): SynthesisJobs = BackgroundSynthesizer(Synthesizer(store, intake, service, mapper), service)

    /**
     * Сверка с семантической ступенью поверх детерминированной.
     *
     * Ступень 1 (ключ идентичности, без токенов) приходит сюда ГОТОВОЙ —
     * `deterministic` из знаний — и остаётся первой: живой вызов идёт только
     * там, где ключ не совпал. Порядок ступеней и есть гарантия «сначала
     * бесплатно, потом токены» (мера: дубль по ключу найден без прироста
     * журнала ИИ), поэтому собирать ступень 1 здесь заново нельзя.
     */
    fun reconcile(
        store: EntityStore,
        deterministic: Reconcile,
        service: AiService,
        mapper: ObjectMapper = ObjectMapper(),
    ): Reconcile = SemanticReconciler(store, deterministic, service, mapper)
}
