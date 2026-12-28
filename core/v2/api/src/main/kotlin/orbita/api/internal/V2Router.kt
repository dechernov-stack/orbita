// Тонкие маршруты v2 (ТЗ-BACKEND §3: файл ≤ 300 строк, домена внутри нет).
//
// Роутер — диспетчер: он знает только, кому передать путь. Обработчики живут
// рядом файлами по волнам (SceneRoutes — сцены 1–6, ReqArchRoutes — требования
// и архитектура). Ни одного правила предметной области здесь нет: движок
// считает состояние сцен, оценщик отвечает за условия, хранилище держит версии.
package orbita.api.internal

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import orbita.api.api.Actor
import orbita.formulation.api.Formulation
import orbita.kernel.api.EntityStore
import orbita.kernel.api.LinkRegistry
import orbita.knowledge.api.Intake
import orbita.library.api.Shelves
import orbita.process.api.ProcessEngine

class V2Router(
    store: EntityStore,
    links: LinkRegistry,
    engine: ProcessEngine,
    shelves: Shelves,
    intake: Intake,
    formulation: Formulation,
    private val mapper: ObjectMapper = ObjectMapper(),
    /** Маршруты волны 3 (требования и архитектура) — отдельным файлом. */
    private val reqArch: ReqArchRoutes? = null,
    /** Маршруты волны 4 (модели и программатика). */
    private val modelRoutes: ModelRoutes? = null,
    /** Документы: живой снимок сцен — идут перед фронтом волны 4. */
    private val docRoutes: DocRoutes? = null,
    /** Поле знаний: канон, живой разбор, факты и диспозиции. */
    private val knowledgeRoutes: KnowledgeRoutes? = null,
    /** Точки (шип D): чек обзора, замечания, решения, переход фазы. */
    private val pointRoutes: PointRoutes? = null,
    /** Обмен (шип F): StrictDoc, выгрузка знаний с отпечатком, пакет точки. */
    private val exchangeRoutes: ExchangeRoutes? = null,
    /** Внешняя модель (шип G): Capella либо fixture с баннером. */
    private val externalModelRoutes: ExternalModelRoutes? = null,
    // ——— Поле знаний v2 ———
    //
    // Четыре маршрута приходят СНАРУЖИ и по умолчанию пусты: сборка без них
    // (стенд прохода ПМИ-5) отвечает на новые адреса тем же `null`, что и на
    // выдуманный путь, — обвязка превращает его в 404, и ни один прежний
    // ответ не меняется. Сами маршруты спрашивают флаг проекта у ядра, а не
    // у роутера: один стенд держит оба порядка сразу.
    /** Синтез постановки из поля: запуски, диф, дрейф, принятие предложений. */
    private val synthesisRoutes: SynthesisRoutes? = null,
    /** Сверка ввода: четыре вопроса и ЕДИНСТВЕННЫЙ путь изменения модели. */
    private val reconcileRoutes: ReconcileRoutes? = null,
    /** Исследование полноты: вопросы, промпт файлом, результат, источники. */
    private val researchRoutes: ResearchRoutes? = null,
    /** Верификация документа против поля: отчёт, перенос находки, закрытие. */
    private val verifyRoutes: VerifyRoutes? = null,
    /** Мостик ведущего и рабочий лист специалиста (шип 2, экран 6); null — сборка без них. */
    private val bridgeRoutes: BridgeRoutes? = null,
    private val searchRoutes: SearchRoutes? = null,
    /**
     * Очередь фонового разбора (ADR-069) — партия каталога (шип 4 §3) идёт ею;
     * null — партия кладёт документы, разбор запускается по каждому.
     */
    private val jobs: orbita.ai.api.AtomizeJobs? = null,
    /** Текст из двоичного файла материала (docx · pdf · xlsx · pptx) — подставляет граница. */
    private val extract: ((fileName: String, bytes: ByteArray) -> String?)? = null,
    /** Бюджет живых вызовов (ЗАДАНИЕ-СЛЕДУЮЩИЙ-ШАГ-И-БЮДЖЕТ, часть Б); null — сборка без бюджета. */
    private val budgetRoutes: BudgetRoutes? = null,
    /** Проверка качества шага (ЗАДАНИЕ-ПРОВЕРКА-КАЧЕСТВА-ШАГА); null — сборка без неё. */
    private val qualityRoutes: QualityRoutes? = null,
    /** Совместное исследование: стоит в цепочке до исследования полноты. */
    private val jointResearchRoutes: JointResearchRoutes? = null,
    /** Диспут и Delphi на решениях (ЗАДАНИЕ-ДИСПУТ-И-DELPHI); null — сборка без них. */
    private val decisionRoutes: DecisionRoutes? = null,
    /** Замер прогона до KDP-B (ЗАДАНИЕ-ЗАМЕР); null — сборка без него. */
    private val trialRoutes: TrialRoutes? = null,
    /** Источники значений (ЗАДАНИЕ-ИСТОЧНИК-РУЧНОГО-ВВОДА); null — сборка без них. */
    private val sourceRoutes: SourceRoutes? = null,
    /** Помощники на шагах (ЗАДАНИЕ-ПОМОЩНИКИ-НА-ШАГАХ); null — сборка без них. */
    private val helperRoutes: HelperRoutes? = null,
    /** Ведущий по методике (Э3): разговор, предложения галками через ручные формы. */
    private val guideRoutes: GuideRoutes? = null,
    /** Экспертиза сервисом foresight (Эк): запрос, карточка, перенос, исход. */
    private val expertiseRoutes: ExpertiseRoutes? = null,
) {

    /**
     * Ответ роутера: код и тело. HTTP-обвязка — снаружи.
     *
     * @property binary печать: единственный ответ, который не JSON. Байты
     *   объявлены отдельным полем, чтобы обвязка не гадала по телу
     */
    data class Ответ(
        val code: Int,
        val body: JsonNode,
        val binary: ByteArray? = null,
        val contentType: String? = null,
        val fileName: String? = null,
    )

    private val сцены = SceneRoutes(
        store, links, engine, mapper,
        // Роль документа на правке на месте — тем же сторожем, что на загрузке (устав один).
        materialRoleGuard = { проект, код, роль -> intake.roleRefusal(проект, код, роль) },
    )
    // Общие маршруты записи по истине (27.09): заведение записи и связь одним
    // вызовом на все виды — «+ завести» и грани-связи карточки объекта.
    private val записи = RecordRoutes(store, links, mapper)
    private val сквозные = AcrossRoutes(store, links, engine, shelves, intake, formulation, mapper, extract = extract)
    private val словарь = GlossaryRoutes(store, links, orbita.knowledge.api.KnowledgeFactory.glossary(store, mapper, links), mapper)
    // Применимость (шип 4 §5): матрица на Постановке — по данным, решение — человеком.
    private val применимость = ApplicabilityRoutes(orbita.knowledge.api.KnowledgeFactory.applicability(store, links), mapper)
    // Документ как источник — целиком (шип 4 §3): досье, откат, приём режимом,
    // партия каталога (кладёт документы тем же маршрутом, что и форма), взятие.
    private val досье = DossierRoutes(store, intake, mapper, jobs = jobs) { проект, тело ->
        сквозные.handle("POST", "/v2/materials", mapOf("project" to проект), тело)
            ?: throw IllegalStateException("маршрут загрузки материала не ответил")
    }
    // Точки есть у любого роутера: фиксация точки — часть хребта, а не
    // отдельной волны; сборка без явных записей берёт записи над тем же
    // хранилищем.
    private val точки: PointRoutes = pointRoutes ?: PointRoutes(engine, GateRecords(store, mapper), mapper)

    private val базирование = Regex("/v2/documents/([a-z_]+)/baseline")

    /** @param actor учётка и роли — для маршрутов, где решает роль; null — вход не включён */
    fun handle(method: String, path: String, query: Map<String, String>, body: String?, actor: Actor? = null): Ответ? {
        // Согласие на дорогой вызов — явным флагом ЭТОГО запроса; отказ бюджета
        // — ответом со словами, а не 500: вызов в сеть не ушёл, и человек решает.
        val ответ = try {
            orbita.ai.api.BudgetConsent.with(query["budget_confirmed"] == "1") {
                цепочка(method, path, query, body, actor)
            } ?: return null
        } catch (e: orbita.ai.api.BudgetRefused) {
            Ответ(402, BudgetRoutes.отказ(mapper, e.message ?: "бюджет исчерпан", e.estimate, e.state, подтвердить = false))
        } catch (e: orbita.ai.api.BudgetConfirmationNeeded) {
            Ответ(409, BudgetRoutes.отказ(mapper, e.message ?: "нужно подтверждение", e.estimate, e.state, подтвердить = true))
        }
        return приБазировании(method, path, query, ответ)
    }

    private fun цепочка(
        method: String,
        path: String,
        query: Map<String, String>,
        body: String?,
        actor: Actor?,
    ): Ответ? =
        точки.handle(method, path, query, body, actor)
            ?: сцены.handle(method, path, query, body, actor)
            ?: записи.handle(method, path, query, body)
            ?: словарь.handle(method, path, query, body, actor)
            ?: досье.handle(method, path, query, body)
            ?: применимость.handle(method, path, query, body)
            ?: сквозные.handle(method, path, query, body)
            ?: reqArch?.handle(method, path, query, body)
            ?: modelRoutes?.handle(method, path, query, body)
            ?: docRoutes?.handle(method, path, query, body)
            ?: knowledgeRoutes?.handle(method, path, query, body)
            ?: exchangeRoutes?.handle(method, path, query, body)
            ?: externalModelRoutes?.handle(method, path, query)
            ?: synthesisRoutes?.handle(method, path, query, body)
            ?: reconcileRoutes?.handle(method, path, query, body)
            ?: jointResearchRoutes?.handle(method, path, query, body, actor)
            ?: researchRoutes?.handle(method, path, query, body)
            ?: verifyRoutes?.handle(method, path, query, body, actor)
            ?: bridgeRoutes?.handle(method, path, query, body, actor)
            ?: budgetRoutes?.handle(method, path, query, body, actor)
            ?: qualityRoutes?.handle(method, path, query, body, actor)
            ?: decisionRoutes?.handle(method, path, query, body, actor)
            ?: trialRoutes?.handle(method, path, query, body, actor)
            ?: sourceRoutes?.handle(method, path, query, body, actor)
            ?: helperRoutes?.handle(method, path, query, body, actor)
            ?: guideRoutes?.handle(method, path, query, body, actor)
            ?: expertiseRoutes?.handle(method, path, query, body, actor)
            ?: searchRoutes?.handle(method, path, query)

    /**
     * Автоотчёт верификации после базирования — единственное место, где
     * роутер складывает два ответа в один.
     *
     * Почему здесь, а не в DocRoutes: базирует документ его собственный
     * маршрут, и знать о поле знаний v2 ему незачем — снимок базовой линии
     * одинаков на обоих порядках. Сложение идёт СБОКУ и только добавлением
     * ключа: код ответа, снимок и его поля остаются прежними до буквы,
     * поэтому прежние тесты базирования не меняются.
     *
     * `null` возвращает сама верификация, когда поле знаний v2 на проекте
     * выключено, — на проекте прохода ПМИ-5 базирование не прирастает ни
     * одной записью.
     */
    private fun приБазировании(method: String, path: String, query: Map<String, String>, ответ: Ответ): Ответ {
        if (method != "POST" || !базирование.matches(path)) return ответ
        val маршрут = verifyRoutes ?: return ответ
        // Только состоявшееся базирование: на отказе проверять нечего.
        if (ответ.code != 201) return ответ
        val тело = ответ.body as? ObjectNode ?: return ответ
        val проект = query["project"]?.takeIf { it.isNotBlank() } ?: return ответ
        // Автор отчёта — тот, кто базировал: отчёт предъявляется человеку, и
        // безымянного автора проверка не принимает. Снимок без имени —
        // не повод отказать в базировании, поэтому отчёт просто не заводится.
        val кем = тело.path("by").asText("").trim().ifBlank { return ответ }
        val отчёт = маршрут.послеБазирования(
            проект,
            document = базирование.matchEntire(path)!!.groupValues[1],
            author = кем,
            baseline = тело.path("name").asText("").ifBlank { null },
        ) ?: return ответ
        тело.set<JsonNode>("verification", отчёт)
        return ответ
    }
}
