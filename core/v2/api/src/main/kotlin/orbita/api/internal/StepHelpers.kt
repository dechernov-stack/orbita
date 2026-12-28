// Помощники на шагах (ЗАДАНИЕ-ПОМОЩНИКИ-НА-ШАГАХ, пункт 3 карты маршрута).
//
// Шагам 7, 10, 12, A5, A8, A9 карты помощника не было: РП заполнял форму с
// чистого листа. Помощник шага устроен одинаково для всех:
//   1. МАШИНА собирает срез проекта и пишет сводку — бесплатно и без модели:
//      что есть, чего не хватает, Парето, узлы ниже TRL 6;
//   2. модель предлагает записи ТЕЛОМ РУЧНОЙ ФОРМЫ вида — одним вызовом через
//      службу (бюджет, журнал, кэш по отпечатку промпта);
//   3. машинные ворота отбивают поимённо: ссылка вне среза, число без
//      допущений, вариант не по всем критериям, «скрытый балл», дубль;
//   4. РП принимает галками; принятие — ТА ЖЕ запись, что у ручной формы
//      (ModelRoutes: те же проверки), и записи сразу объявляется допущение с
//      владельцем и точкой: оценка модели — не факт (пункт 5 карты).
//
// Нумерация карты и ключи сцен шаблона разные: карта A5 (trade studies) —
// сцена A6, карта A8 (ОСЗ и SMA) — сцена A9, карта A9 (программатика) — A10.
package orbita.api.internal

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode
import orbita.ai.api.AiService
import orbita.ai.api.Budget
import orbita.ai.api.ProviderUnavailable
import orbita.ai.api.Sourcing
import orbita.kernel.api.Area
import orbita.kernel.api.Channel
import orbita.kernel.api.Entity
import orbita.kernel.api.EntityStore
import orbita.kernel.api.Provenance
import orbita.kernel.api.projectMissionClass
import java.time.OffsetDateTime

class StepHelpers(
    private val store: EntityStore,
    /** Служба живых вызовов; null — на стенде вызовов нет, помощник даёт только сводку. */
    private val service: AiService?,
    /** Бюджет — оценка цены до вызова; null — оценки нет. */
    private val budget: Budget?,
    private val mapper: ObjectMapper,
    /** Ручная форма вида (ModelRoutes): метод, путь, проект, тело → ответ. Принятие идёт через неё. */
    private val форма: (method: String, path: String, project: String, body: String?) -> V2Router.Ответ?,
    /** Объявить допущение принятому значению (SourceRoutes): проект, запись, владелец, точка, чем подтвердится. */
    private val допущение: (project: String, target: String, owner: String, gate: String, validation: String) -> Unit = { _, _, _, _, _ -> },
    private val сейчас: () -> OffsetDateTime = { OffsetDateTime.now() },
) {

    /** Срез проекта: строки для промпта, коды, на которые можно ссылаться, сводка словами и помеха звать модель. */
    class Срез(val строки: List<String>, val коды: Set<String>, val сводка: String, val помеха: String? = null)

    /** Предложение помощника: тело ручной формы и слова для человека. */
    class Предложение(val title: String, val body: ObjectNode, val why: String, val assumptions: String, val refs: List<String>)

    /** Машина отбила предложение модели — поимённо, с причиной. */
    class Отбито(причина: String) : RuntimeException(причина)

    /** Поле ответа модели: имя, тип JSON-схемы, пояснение, обязательно ли. */
    private class Поле(val имя: String, val тип: String, val что: String, val обязательно: Boolean = true)

    private class Рецепт(
        val key: String,
        val title: String,
        /** Что делает — одной фразой: её видит РП и следующий шаг. */
        val что: String,
        val scenes: Set<String>,
        /** Вид записи, которую ложит принятие. */
        val вид: String,
        /** Путь ручной формы (POST). */
        val путь: String,
        val срез: (String) -> Срез,
        val задача: String,
        val поля: List<Поле>,
        val разобрать: (String, Срез, JsonNode) -> Предложение,
        val ответ: Int = 6_000,
        /** Анализ рода миссии (Э1): помощник виден, только если профиль проекта его называет. */
        val анализ: String? = null,
    )

    private val рецепты: List<Рецепт> = listOf(вариантыAoA(), критерииTrade(), технологииTrl(), оценкаRom(), осз())

    fun has(scene: String): Boolean = рецепты.any { scene in it.scenes }

    /**
     * Помощники проекта: помощник анализа рода миссии (ОСЗ) — только у профиля,
     * который этот анализ называет; проект без класса видит всех, как прежде.
     */
    private fun видимые(project: String): List<Рецепт> {
        val анализы = store.projectMissionClass(project)?.doc?.path("analyses")
            ?.mapNotNull { it.path("key").asText("").ifBlank { null } }?.toSet()
        return рецепты.filter { р -> р.анализ == null || анализы == null || р.анализ in анализы }
    }

    /** Помощник сцены для следующего шага: название и что делает; null — у сцены помощника нет. */
    fun forScene(project: String, scene: String): Pair<String, String>? =
        видимые(project).firstOrNull { scene in it.scenes && runCatching { it.срез(project).помеха == null }.getOrDefault(false) }
            ?.let { it.title to it.что }

    /** Помощники сцены: сводка машины (бесплатно), готовность, оценка цены вызова, последний прогон. */
    fun list(project: String, scene: String?): ObjectNode {
        val ответ = mapper.createObjectNode()
        val массив = ответ.putArray("items")
        видимые(project).filter { scene == null || scene in it.scenes }.forEach { р ->
            val срез = р.срез(project)
            val у = массив.addObject()
                .put("key", р.key).put("title", р.title).put("what", р.что)
                .put("kind", р.вид).put("summary", срез.сводка)
                .put("ready", срез.помеха == null && service != null)
            when {
                срез.помеха != null -> у.put("why_not", срез.помеха)
                service == null -> у.put("why_not", "живые вызовы на стенде не включены: есть только сводка машины")
            }
            if (срез.помеха == null && budget != null) {
                runCatching { budget!!.estimate(project, вызов(р), промпт(р, project, срез).length, р.ответ) }.getOrNull()?.let { о ->
                    у.putObject("estimate").put("words", о.usd?.let { "≈ ${BudgetRoutes.деньги(it)}" } ?: "цена модели не известна")
                        .also { if (о.usd == null) it.putNull("usd") else it.put("usd", о.usd) }
                }
            }
            прогоны(project).filter { it.doc.path("helper").asText() == р.key }.maxByOrNull { it.code }?.let { у.set<JsonNode>("last", вид(it)) }
        }
        return ответ
    }

    /** Позвать помощника: срез, один вызов, ворота; прогон записывается и без модели — со сводкой и причиной. */
    fun run(project: String, key: String, scene: String, author: String): ObjectNode {
        require(author.isNotBlank()) { "укажите author — кто зовёт помощника: принимать будет человек" }
        val р = рецепт(key)
        require(scene in р.scenes) { "помощник «${р.title}» работает на сценах ${р.scenes.sorted().joinToString(", ")}, а не на $scene" }
        require(р in видимые(project)) { "помощник «${р.title}» — анализ, которого профиль миссии проекта не называет" }
        val срез = р.срез(project)
        val предложения = mutableListOf<Предложение>()
        val отбито = mutableListOf<String>()
        val итог: String = when {
            срез.помеха != null -> срез.помеха
            service == null -> "живые вызовы на стенде не включены: помощник дал только сводку машины"
            else -> try {
                val ответ = service.ask(project, вызов(р), промпт(р, project, срез), maxTokens = р.ответ, schema = схема(р))
                val корень = runCatching { mapper.readTree(ответ.text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()) }.getOrNull()
                if (корень == null || !корень.path("items").isArray) {
                    "ответ модели не разобран: предложений нет, сводка машины — выше"
                } else {
                    корень.path("items").forEachIndexed { i, узел ->
                        val имя = узел.path(р.поля.first().имя).asText("").ifBlank { "предложение ${i + 1}" }
                        try {
                            val п = р.разобрать(project, срез, узел)
                            val чужие = п.refs.filter { it !in срез.коды }
                            if (чужие.isNotEmpty()) throw Отбито("ссылки вне среза: ${чужие.joinToString(", ")}")
                            if (п.assumptions.isBlank()) throw Отбито("нет допущений: оценка без допущений выдаёт себя за факт")
                            if (предложения.any { it.title == п.title }) throw Отбито("повтор в ответе")
                            предложения += п
                        } catch (e: Отбито) {
                            отбито += "$имя: ${e.message}"
                        }
                    }
                    buildString {
                        append("предложено ${предложения.size}")
                        if (отбито.isNotEmpty()) append(", отбито ${отбито.size}")
                        if (ответ.cached) append(" — ответ из журнала, вызова не было: срез не менялся")
                    }
                }
            } catch (e: ProviderUnavailable) {
                "модель недоступна (${e.message ?: "причина не названа"}): предложений нет, сводка машины — выше"
            }
        }
        val д = mapper.createObjectNode()
            .put("helper", р.key).put("scene", scene).put("author", author)
            .put("summary", срез.сводка).put("note", итог)
        val массив = д.putArray("proposals")
        предложения.forEachIndexed { i, п ->
            val у = массив.addObject()
                .put("key", "p${i + 1}").put("title", п.title).put("target_kind", р.вид)
                .put("body", п.body.toString()).put("why", п.why).put("assumptions", п.assumptions)
                .put("state", "pending")
            у.putArray("refs").also { а -> п.refs.forEach { а.add(it) } }
        }
        д.putArray("refused").also { а -> отбито.forEach { а.add(it) } }
        val область = Area.Project(project)
        val занято = прогоны(project).mapNotNull { Regex("^HR-(\\d+)$").find(it.code)?.groupValues?.get(1)?.toIntOrNull() }
        val запись = store.create("HR-%04d".format((занято.maxOrNull() ?: 0) + 1), "helper_run", область, scene, д, Provenance(Channel.MANUAL, author))
        return вид(запись)
    }

    fun view(project: String, code: String): ObjectNode = вид(прогон(project, code))

    /**
     * Принять предложения: каждое — через ручную форму вида (те же проверки,
     * что у РП), принятому — объявленное допущение с владельцем и точкой.
     * Отказ формы не роняет остальных: предложение остаётся ждать, причина — в ответе.
     */
    fun accept(project: String, code: String, keys: List<String>, author: String): ObjectNode {
        require(author.isNotBlank()) { "укажите author — кто принимает" }
        require(keys.isNotEmpty()) { "отметьте, что принять: keys" }
        val запись = прогон(project, code)
        val р = рецепт(запись.doc.path("helper").asText())
        val д = запись.doc.deepCopy<ObjectNode>()
        val точка = ближайшаяТочка(project)
        val принято = mapper.createArrayNode()
        val отказ = mapper.createArrayNode()
        keys.forEach { ключ ->
            val п = д.path("proposals").firstOrNull { it.path("key").asText() == ключ } as? ObjectNode
                ?: throw NoSuchElementException("предложения «$ключ» в прогоне $code нет")
            check(п.path("state").asText() == "pending") { "предложение «$ключ» уже решено: ${п.path("state").asText()}" }
            val тело = (mapper.readTree(п.path("body").asText()) as ObjectNode).put("author", author)
            try {
                val ответ = форма("POST", р.путь, project, тело.toString())
                    ?: throw IllegalStateException("ручная форма «${р.путь}» на этом стенде не включена")
                check(ответ.code in 200..299) { ответ.body.path("error").asText(ответ.body.toString()) }
                val новая = кодЗаписи(project, р, тело, ответ.body)
                п.put("state", "accepted").put("record", новая).put("by", author).put("at", сейчас().toString())
                var допущениеСлово = ""
                if (новая.isNotBlank() && р.вид in Sourcing.KINDS && точка != null) {
                    runCatching {
                        допущение(project, новая, author, точка, "предложено помощником «${р.title}»; допущения: ${п.path("assumptions").asText()}")
                    }.onSuccess { допущениеСлово = "допущение до точки $точка" }
                }
                принято.addObject().put("key", ключ).put("record", новая).put("basis", допущениеСлово)
            } catch (e: IllegalArgumentException) {
                отказ.addObject().put("key", ключ).put("error", e.message ?: "форма отказала")
            } catch (e: IllegalStateException) {
                отказ.addObject().put("key", ключ).put("error", e.message ?: "форма отказала")
            }
        }
        store.update(запись.id, д, Provenance(Channel.MANUAL, author))
        return вид(прогон(project, code)).also { у -> у.set<JsonNode>("accepted", принято); у.set<JsonNode>("failed", отказ) }
    }

    fun reject(project: String, code: String, keys: List<String>, reason: String, author: String): ObjectNode {
        require(author.isNotBlank()) { "укажите author — кто отклоняет" }
        val запись = прогон(project, code)
        val д = запись.doc.deepCopy<ObjectNode>()
        keys.forEach { ключ ->
            val п = д.path("proposals").firstOrNull { it.path("key").asText() == ключ } as? ObjectNode
                ?: throw NoSuchElementException("предложения «$ключ» в прогоне $code нет")
            check(п.path("state").asText() == "pending") { "предложение «$ключ» уже решено" }
            п.put("state", "rejected").put("by", author).put("at", сейчас().toString())
            reason.trim().ifBlank { null }?.let { п.put("reason", it) }
        }
        store.update(запись.id, д, Provenance(Channel.MANUAL, author))
        return вид(прогон(project, code))
    }

    // --- общее ---------------------------------------------------------------

    private fun рецепт(key: String): Рецепт = рецепты.firstOrNull { it.key == key }
        ?: throw NoSuchElementException("помощника «$key» нет: ${рецепты.joinToString(" · ") { it.key }}")

    private fun вызов(р: Рецепт) = "step_helper_${р.key}"

    private fun прогоны(project: String): List<Entity> = store.list(Area.Project(project), "helper_run")

    private fun прогон(project: String, code: String): Entity =
        store.byCode(Area.Project(project), code)?.takeIf { it.kind == "helper_run" }
            ?: throw NoSuchElementException("прогона помощника «$code» в проекте нет")

    private fun вид(e: Entity): ObjectNode {
        val у = e.doc.deepCopy<ObjectNode>().put("code", e.code)
        val р = рецепты.firstOrNull { it.key == e.doc.path("helper").asText() }
        у.put("title", р?.title ?: e.doc.path("helper").asText())
        val п = e.doc.path("proposals")
        у.put("pending", п.count { it.path("state").asText() == "pending" })
        у.put("accepted_count", п.count { it.path("state").asText() == "accepted" })
        // Тело формы — объектом: экран показывает поля, а не строку JSON.
        (у.path("proposals") as? ArrayNode)?.forEach { х ->
            (х as ObjectNode).set<JsonNode>("body", runCatching { mapper.readTree(х.path("body").asText()) }.getOrDefault(mapper.createObjectNode()))
        }
        return у
    }

    /** Код записи, которую положила форма: у оценки WBS кода в ответе нет — она находится по пакету. */
    private fun кодЗаписи(project: String, р: Рецепт, тело: JsonNode, ответ: JsonNode): String {
        ответ.path("code").asText("").ifBlank { null }?.let { return it }
        if (р.вид == "cost_estimate") {
            val область = Area.Project(project)
            val пакет = store.byCode(область, тело.path("package").asText()) ?: return ""
            return store.list(область, "cost_estimate").filter { it.doc.path("scope").asText() == пакет.id }
                .maxByOrNull { it.updatedAt }?.code ?: ""
        }
        return ""
    }

    private fun промпт(р: Рецепт, project: String, срез: Срез): String = buildString {
        appendLine("Ты — помощник руководителя проекта $project на шаге «${р.title}».")
        appendLine(р.задача)
        appendLine()
        appendLine("Срез проекта — его собрала машина. Ссылаться (refs) можно только на коды из среза.")
        срез.строки.forEach { appendLine("- $it") }
        appendLine()
        appendLine("Ответ — JSON {\"items\": [...]} по схеме. Поля предложения:")
        р.поля.forEach { appendLine("- ${it.имя}${if (it.обязательно) "" else " (необязательно)"}: ${it.что}") }
        appendLine("- why: почему это предложение, одной-двумя фразами")
        appendLine("- assumptions: на чём держатся числа — аналог, формула, прикидка; без допущений предложение отбивается")
        appendLine("- refs: коды записей среза, из которых предложение выведено")
        appendLine("Число не выдумывай точнее, чем позволяет допущение. Не повторяй то, что в срезе уже есть.")
    }

    private fun схема(р: Рецепт): ObjectNode {
        val пункт = mapper.createObjectNode().put("type", "object")
        val свойства = пункт.putObject("properties")
        val обязательные = пункт.putArray("required")
        (р.поля + listOf(Поле("why", "string", ""), Поле("assumptions", "string", ""), Поле("refs", "array_string", ""))).forEach { п ->
            val с = свойства.putObject(п.имя)
            when (п.тип) {
                "array_string" -> { с.put("type", "array"); с.putObject("items").put("type", "string") }
                "array_object" -> { с.put("type", "array"); с.putObject("items").put("type", "object") }
                else -> с.put("type", п.тип)
            }
            if (п.что.isNotBlank()) с.put("description", п.что)
            if (п.обязательно) обязательные.add(п.имя)
        }
        val корень = mapper.createObjectNode().put("type", "object")
        корень.putObject("properties").putObject("items").put("type", "array").set<JsonNode>("items", пункт)
        корень.putArray("required").add("items")
        return корень
    }

    /** Ближайшая непройденная точка фазы — к ней допущение должно подтвердиться. */
    private fun ближайшаяТочка(project: String): String? {
        val точки = store.list(Area.Project(project), "gate")
            .filter { it.status != "cancelled" && it.status != "passed" }
            .filter { it.doc.path("kind").asText("phase") == "phase" }
        return точки.filter { it.doc.path("planned_date").asText("").isNotBlank() }
            .minByOrNull { it.doc.path("planned_date").asText("") }?.code
            ?: точки.minByOrNull { it.code }?.code
    }

    private fun живые(project: String, вид: String): List<Entity> =
        store.list(Area.Project(project), вид).filter { it.status != "cancelled" }.sortedBy { it.code }

    private fun текст(e: Entity, вперёд: List<String>): String =
        вперёд.firstNotNullOfOrNull { e.doc.path(it).asText("").trim().ifBlank { null } } ?: e.code

    private fun число(узел: JsonNode, поле: String, что: String): Double {
        val у = узел.path(поле)
        if (у.isNumber) return у.asDouble()
        return у.asText("").replace(',', '.').trim().toDoubleOrNull() ?: throw Отбито("$что — не число")
    }

    private fun строка(узел: JsonNode, поле: String): String = узел.path(поле).asText("").trim()

    private fun ссылки(узел: JsonNode): List<String> = узел.path("refs").mapNotNull { it.asText("").trim().ifBlank { null } }

    /** Критерии сравнения проекта: ключ → запись. Пороги без числа — TBR. */
    private fun критерии(project: String): List<Entity> =
        живые(project, "criterion").filter { it.doc.path("key").asText("").isNotBlank() }

    // --- сцена 7 и A6: варианты концепции по осям профиля и одним метрикам -------

    /** Оси варианта — из профиля миссии проекта (Э2); без профиля — орбитальные. */
    private val оси by lazy { ConceptAxes(store, mapper) }

    private fun вариантыAoA() = Рецепт(
        key = "aoa",
        title = "Варианты концепции",
        что = "предложит 2–3 варианта концепции по осям профиля миссии с оценкой по всем критериям проекта — сравнимые по одним метрикам",
        scenes = setOf("7", "A6"),
        вид = "constellation_variant",
        путь = "/v2/variants",
        срез = { p ->
            val критерии = критерии(p)
            val варианты = живые(p, "constellation_variant")
            val строки = mutableListOf<String>()
            живые(p, "intent").firstOrNull()?.let { строки += "замысел ${it.code}: для кого — ${it.doc.path("for_whom").asText()}; что — ${it.doc.path("what").asText()}; где — ${it.doc.path("where").asText()}" }
            живые(p, "goal").forEach { строки += "цель ${it.code}: ${текст(it, listOf("statement"))}" }
            живые(p, "constraint").forEach { строки += "ограничение ${it.code}: ${текст(it, listOf("statement"))}" }
            живые(p, "service").forEach { строки += "сервис ${it.code}: ${текст(it, listOf("name"))}" }
            критерии.forEach { к ->
                строки += "критерий ${к.doc.path("key").asText()} — ${к.doc.path("title").asText()}; хуже, если ${if (к.doc.path("worse_if").asText("greater") == "greater") "больше" else "меньше"}" +
                    (к.doc.path("threshold").takeIf { it.isNumber }?.let { "; порог ${it.asDouble()}" } ?: "; порог TBR")
            }
            оси.of(p).оси.forEach { о ->
                строки += "ось ${о.ключ} — ${о.имя}" + (if (о.единица.isNotBlank()) " [${о.единица}]" else "") +
                    (if (о.значения.isNotEmpty()) ": ${о.значения.joinToString(" · ")}" else ": число")
            }
            варианты.forEach { в ->
                val строение = в.doc.path("parameters").takeIf { it.isArray && it.size() > 0 } ?: в.doc.path("subgroups")
                строки += "вариант ${в.code} «${в.doc.path("name").asText()}»: $строение показатели ${в.doc.path("metrics")}"
            }
            val ключи = критерии.map { it.doc.path("key").asText() }
            val неполные = варианты.filter { в -> ключи.any { к -> в.doc.path("metrics").none { it.path("key").asText() == к } } }
            Срез(
                строки,
                (живые(p, "goal") + живые(p, "constraint") + живые(p, "service") + живые(p, "intent") + варианты).map { it.code }.toSet(),
                buildString {
                    append("вариантов ${варианты.size}, критериев сравнения ${критерии.size}")
                    if (неполные.isNotEmpty()) append("; не по всем критериям: ${неполные.joinToString(", ") { it.code }} — их не сравнить с остальными")
                },
                помеха = if (критерии.isEmpty()) "критериев сравнения нет: назовите их (помощник «Критерии сравнения» или форма сцены 4) — без них варианты не сравнить" else null,
            )
        },
        задача = "Предложи 2–3 варианта концепции системы, ЗАМЕТНО разных по осям профиля миссии из среза, " +
            "задай каждому значения ВСЕХ осей и оцени каждый по ВСЕМ критериям из среза — тем же ключам, без пропусков и без своих критериев. " +
            "Слабое место варианта назови честно.",
        поля = listOf(
            Поле("name", "string", "имя варианта, например «V2 · 36 КА в шести плоскостях»"),
            Поле("parameters", "array_object", "значения осей: [{axis — ключ оси из среза, value — значение из перечня оси или число в её единице}] — по ВСЕМ осям"),
            Поле("metrics", "array_object", "показатели: [{key — ключ критерия из среза, value — число, unit}] — по ВСЕМ критериям"),
            Поле("weakness", "string", "слабое место варианта"),
        ),
        разобрать = { p, срез, у ->
            val имя = строка(у, "name").ifBlank { throw Отбито("нет имени") }
            if (живые(p, "constellation_variant").any { it.doc.path("name").asText().equals(имя, ignoreCase = true) }) throw Отбито("такой вариант уже есть")
            val параметры = у.path("parameters")
            if (!параметры.isArray || параметры.isEmpty) throw Отбито("не названы значения осей профиля миссии")
            оси.problems(p, параметры, полно = true).takeIf { it.isNotEmpty() }?.let { throw Отбито(it.joinToString("; ")) }
            val ключи = критерии(p).map { it.doc.path("key").asText() }
            val метрики = у.path("metrics").associate { it.path("key").asText("") to it }
            val лишние = метрики.keys - ключи.toSet()
            if (лишние.isNotEmpty()) throw Отбито("показатели не из критериев проекта: ${лишние.joinToString(", ")}")
            val нет = ключи.filter { it !in метрики }
            if (нет.isNotEmpty()) throw Отбито("не по всем критериям — нет ${нет.joinToString(", ")}: такой вариант не сравнить")
            val тело = mapper.createObjectNode().put("name", имя).put("working", false)
            // Подгруппу строя при орбитальных осях выведет маршрут вариантов — тот же, что у формы РП.
            тело.set<JsonNode>("parameters", оси.normalized(p, параметры))
            val м = тело.putArray("metrics")
            ключи.forEach { к -> м.addObject().put("key", к).put("value", число(метрики.getValue(к), "value", "показатель $к")).put("unit", метрики.getValue(к).path("unit").asText("")) }
            тело.put("notes", "слабое место: ${строка(у, "weakness").ifBlank { "не названо" }}")
            Предложение(имя, тело, строка(у, "why"), строка(у, "assumptions"), ссылки(у))
        },
    )

    // --- сцены 7 и A6: критерии сравнения без скрытого балла --------------------

    private val скрытыйБалл = Regex("(score|балл|weighted|итог|rating|рейтинг|overall|total)", RegexOption.IGNORE_CASE)

    private fun критерииTrade() = Рецепт(
        key = "criteria",
        title = "Критерии сравнения",
        что = "покажет Парето и отсеянное с причиной, предложит недостающие критерии из целей и ограничений — без скрытого балла",
        scenes = setOf("7", "A6"),
        вид = "criterion",
        путь = "/v2/criteria",
        срез = { p ->
            val критерии = критерии(p)
            val сравнение = runCatching { форма("GET", "/v2/variants", p, null)?.body }.getOrNull()
            val строки = mutableListOf<String>()
            живые(p, "goal").forEach { строки += "цель ${it.code}: ${текст(it, listOf("statement"))}" }
            живые(p, "constraint").forEach { строки += "ограничение ${it.code}: ${текст(it, listOf("statement"))}" }
            критерии.forEach { к -> строки += "уже есть критерий ${к.doc.path("key").asText()} — ${к.doc.path("title").asText()}" }
            val варианты = сравнение?.path("items")?.toList().orEmpty()
            val парето = варианты.filter { it.path("pareto").asBoolean(false) }.map { it.path("name").asText() }
            val отсеяны = варианты.filter { !it.path("rejected_by").isNull && it.path("rejected_by").asText("").isNotBlank() }
            val безПорога = критерии.filter { !it.doc.path("threshold").isNumber }.map { it.doc.path("key").asText() }
            Срез(
                строки,
                (живые(p, "goal") + живые(p, "constraint")).map { it.code }.toSet(),
                buildString {
                    append("критериев ${критерии.size}, вариантов ${варианты.size}")
                    if (варианты.isNotEmpty()) append("; Парето: ${парето.ifEmpty { listOf("нет") }.joinToString(", ")}")
                    отсеяны.forEach { append("; отсеян ${it.path("name").asText()} — ${it.path("rejected_by").asText()}") }
                    if (безПорога.isNotEmpty()) append("; без порога (TBR, не отсеивают): ${безПорога.joinToString(", ")}")
                },
                помеха = if (живые(p, "goal").isEmpty() && живые(p, "constraint").isEmpty()) "нет ни целей, ни ограничений: критерии выводить не из чего" else null,
            )
        },
        задача = "Предложи критерии сравнения вариантов, которых в проекте нет: каждый — измеримый показатель из цели " +
            "или ограничения, со своим направлением. Сводного балла, весов и «итоговой оценки» не предлагай: " +
            "сравнение идёт по показателям отдельно, Парето считает машина.",
        поля = listOf(
            Поле("key", "string", "ключ латиницей snake_case, например revisit_p95_h"),
            Поле("title", "string", "название показателя по-русски с единицей"),
            Поле("direction", "string", "max — больше лучше · min — меньше лучше"),
            Поле("threshold", "number", "порог отсева; нет основания — не давай", обязательно = false),
        ),
        разобрать = { p, _, у ->
            val ключ = строка(у, "key")
            if (!Regex("^[a-z][a-z0-9_]{1,40}$").matches(ключ)) throw Отбито("ключ «$ключ» не snake_case латиницей")
            if (скрытыйБалл.containsMatchIn(ключ) || скрытыйБалл.containsMatchIn(строка(у, "title"))) throw Отбито("сводный балл: сравнение идёт по показателям, а не по скрытой сумме")
            if (критерии(p).any { it.doc.path("key").asText() == ключ }) throw Отбито("такой критерий уже есть")
            val направление = строка(у, "direction")
            if (направление !in setOf("max", "min")) throw Отбито("направление «$направление» — нужно max или min")
            val тело = mapper.createObjectNode().put("key", ключ).put("title", строка(у, "title").ifBlank { ключ })
                .put("direction", направление).put("scene", "7")
            у.path("threshold").takeIf { it.isNumber }?.let { тело.put("threshold", it.asDouble()) }
            Предложение(строка(у, "title").ifBlank { ключ }, тело, строка(у, "why"), строка(у, "assumptions"), ссылки(у))
        },
        ответ = 4_000,
    )

    // --- сцены 10 и A7: технологии с TRL и основанием ---------------------------

    private fun технологииTrl() = Рецепт(
        key = "technologies",
        title = "Технологии и TRL",
        что = "предложит критичные технологии узлов с TRL и его основанием, сроком созревания и резервным решением",
        scenes = setOf("10", "A7"),
        вид = "technology",
        путь = "/v2/technologies",
        срез = { p ->
            val узлы = живые(p, "component")
            val технологии = живые(p, "technology")
            val строки = mutableListOf<String>()
            узлы.forEach { у -> строки += "узел ${у.code} «${текст(у, listOf("name"))}» (${у.doc.path("level").asText()}, ${у.doc.path("nature").asText()})" }
            живые(p, "requirement").take(60).forEach { т -> строки += "требование ${т.code}: ${текст(т, listOf("statement", "title")).take(200)}" }
            технологии.forEach { т -> строки += "уже есть технология ${т.code} «${т.doc.path("name").asText()}» TRL ${т.doc.path("trl_current").asInt()}→${т.doc.path("trl_required").asInt()} к ${т.doc.path("required_by").asText()}" }
            val сТехнологией = технологии.map { it.doc.path("component").asText() }.toSet()
            val без = узлы.filter { it.id !in сТехнологией }
            val ниже6 = технологии.filter { it.doc.path("trl_current").asInt(9) < 6 }
            Срез(
                строки,
                (узлы + живые(p, "requirement").take(60) + технологии).map { it.code }.toSet(),
                buildString {
                    append("узлов ${узлы.size}, технологий ${технологии.size}")
                    if (без.isNotEmpty()) append("; узлы без названной технологии: ${без.take(8).joinToString(", ") { it.code }}${if (без.size > 8) " и ещё ${без.size - 8}" else ""}")
                    if (ниже6.isNotEmpty()) append("; ниже TRL 6: ${ниже6.joinToString(", ") { "${it.doc.path("name").asText()} (${it.doc.path("trl_current").asInt()})" }}")
                },
                помеха = if (узлы.isEmpty()) "узлов нет: технология критична для конкретного узла — сначала состав (сцена 7)" else null,
            )
        },
        задача = "Назови критичные технологии узлов из среза: те, без которых узел не выполнит требование. " +
            "Для каждой — TRL сейчас по шкале NASA с ОСНОВАНИЕМ (лётная история, аналог, стенд), " +
            "нужный TRL и точку, к которой он нужен, и резервное решение.",
        поля = listOf(
            Поле("name", "string", "технология — коротко, например «межспутниковая оптическая связь»"),
            Поле("component", "string", "код узла из среза"),
            Поле("trl_current", "integer", "TRL сейчас, 1–9"),
            Поле("trl_required", "integer", "нужный TRL, 1–9"),
            Поле("required_by", "string", "точка, к которой нужен: PDR · CDR · SDR"),
            Поле("trl_basis", "string", "основание TRL: лётная история, аналог, испытания"),
            Поле("fallback", "string", "резервное решение, если не созреет", обязательно = false),
        ),
        разобрать = { p, срез, у ->
            val имя = строка(у, "name").ifBlank { throw Отбито("нет названия") }
            val узел = строка(у, "component")
            val запись = store.byCode(Area.Project(p), узел)?.takeIf { it.kind == "component" } ?: throw Отбито("узла «$узел» нет в срезе")
            if (узел !in срез.коды) throw Отбито("узла «$узел» нет в срезе")
            val трл = число(у, "trl_current", "TRL сейчас").toInt()
            val нужно = число(у, "trl_required", "нужный TRL").toInt()
            if (трл !in 1..9 || нужно !in 1..9) throw Отбито("TRL вне шкалы 1–9")
            val основание = строка(у, "trl_basis").ifBlank { throw Отбито("TRL без основания") }
            if (живые(p, "technology").any { it.doc.path("component").asText() == запись.id && it.doc.path("name").asText().equals(имя, ignoreCase = true) }) throw Отбито("такая технология у узла уже есть")
            val тело = mapper.createObjectNode().put("name", имя).put("component", узел)
                .put("trl_current", трл).put("trl_required", нужно)
                .put("required_by", строка(у, "required_by").ifBlank { "PDR" })
            строка(у, "fallback").ifBlank { null }?.let { тело.put("fallback", it) }
            Предложение("$имя · $узел · TRL $трл→$нужно", тело, строка(у, "why"), "основание TRL: $основание; ${строка(у, "assumptions")}".trimEnd(' ', ';'), (ссылки(у) + узел).distinct())
        },
    )

    // --- сцены 12 и A10: оценка диапазоном с явными допущениями -----------------

    private fun оценкаRom() = Рецепт(
        key = "estimate",
        title = "Оценка стоимости",
        что = "предложит оценки пакетов WBS диапазоном min–max с методом и явными допущениями, созревание — тоже",
        scenes = setOf("12", "A10"),
        вид = "cost_estimate",
        путь = "/v2/wbs/estimate",
        срез = { p ->
            val пакеты = runCatching { форма("GET", "/v2/wbs", p, null)?.body?.path("items")?.toList() }.getOrNull().orEmpty()
            val безОценки = пакеты.filter { !it.has("estimate") || it.path("estimate").isNull }
            val строки = mutableListOf<String>()
            пакеты.forEach { п ->
                строки += "пакет ${п.path("code").asText()} «${п.path("name").asText()}»" +
                    (п.path("estimate").takeIf { it.isObject }?.let { "; оценка ${it.path("min").asDouble()}–${it.path("max").asDouble()} ${it.path("unit").asText()} (${it.path("method").asText()})" } ?: "; без оценки") +
                    (п.path("pbs_refs").takeIf { it.size() > 0 }?.let { "; узлы ${it.joinToString(", ") { у -> у.asText() }}" } ?: "")
            }
            живые(p, "technology").forEach { т -> строки += "технология ${т.code} «${т.doc.path("name").asText()}» TRL ${т.doc.path("trl_current").asInt()}→${т.doc.path("trl_required").asInt()}" }
            val созревание = безОценки.filter { it.path("code").asText().contains("TECH") }
            Срез(
                строки,
                (пакеты.map { it.path("code").asText() } + живые(p, "technology").map { it.code }).toSet(),
                buildString {
                    append("пакетов WBS ${пакеты.size}, без оценки ${безОценки.size}")
                    if (созревание.isNotEmpty()) append("; созревание без оценки: ${созревание.joinToString(", ") { it.path("code").asText() }}")
                },
                помеха = when {
                    пакеты.isEmpty() -> "пакетов WBS нет: возьмите их окном WBS — оценивать нечего"
                    безОценки.isEmpty() -> "у всех пакетов WBS есть оценка"
                    else -> null
                },
            )
        },
        задача = "Оцени пакеты WBS из среза, у которых нет оценки, ДИАПАЗОНОМ min–max в млн ₽: одно число — не оценка. " +
            "Пакеты созревания технологий не пропускай. Метод — rom (по аналогам), parametric (по параметрам) или bottom_up.",
        поля = listOf(
            Поле("package", "string", "код пакета WBS из среза"),
            Поле("min", "number", "нижняя граница, млн ₽"),
            Поле("max", "number", "верхняя граница, млн ₽"),
            Поле("method", "string", "rom · parametric · bottom_up"),
        ),
        разобрать = { _, срез, у ->
            val пакет = строка(у, "package")
            if (пакет !in срез.коды) throw Отбито("пакета «$пакет» нет в срезе")
            val мин = число(у, "min", "нижняя граница")
            val макс = число(у, "max", "верхняя граница")
            if (мин <= 0 || макс <= мин) throw Отбито("не диапазон: min $мин, max $макс")
            val метод = строка(у, "method").ifBlank { "rom" }
            if (метод !in setOf("rom", "parametric", "bottom_up")) throw Отбито("метод «$метод» не из перечня")
            val допущения = строка(у, "assumptions")
            val тело = mapper.createObjectNode().put("package", пакет).put("min", мин).put("max", макс)
                .put("unit", "млн ₽").put("method", метод).put("assumptions", допущения)
            Предложение("$пакет · $мин–$макс млн ₽ · $метод", тело, строка(у, "why"), допущения, (ссылки(у) + пакет).distinct())
        },
    )

    // --- сцены 11 и A9: оценка засорения по нормативу полки ---------------------

    private fun нормативы(): List<Entity> = store.list(Area.Library, "normative_document").filter { н ->
        val ключи = н.doc.path("clauses").mapNotNull { it.path("limit").path("key").asText("").ifBlank { null } }.toSet()
        "active_lifetime" in ключи && "passive_lifetime" in ключи
    }

    private fun осз() = Рецепт(
        key = "oda",
        анализ = "oda",
        title = "Оценка засорения",
        что = "предложит ОСЗ вариантов: срок схода после увода и при отказе ДУ, Δv увода, модель атмосферы — сверку с нормативом делает машина",
        scenes = setOf("11", "A9"),
        вид = "debris_assessment",
        путь = "/v2/oda",
        срез = { p ->
            val варианты = живые(p, "constellation_variant")
            val оценены = живые(p, "debris_assessment").map { it.doc.path("variant").asText() }.toSet()
            val нормы = нормативы()
            val строки = mutableListOf<String>()
            варианты.forEach { в -> строки += "вариант ${в.code} «${в.doc.path("name").asText()}»: ${в.doc.path("subgroups")}${if (в.code in оценены) " — ОСЗ уже есть" else ""}" }
            нормы.forEach { н ->
                val пределы = н.doc.path("clauses").mapNotNull { к -> к.path("limit").takeIf { it.isObject } }
                    .joinToString("; ") { "${it.path("key").asText()} ≤ ${it.path("value").asText()} ${it.path("unit").asText("лет")}" }
                строки += "норматив ${н.code} (${н.doc.path("designation").asText()}): $пределы"
            }
            живые(p, "component").filter { текст(it, listOf("name")).contains("двигат", ignoreCase = true) || текст(it, listOf("name")).contains("ДУ") }
                .forEach { строки += "узел ${it.code} «${текст(it, listOf("name"))}»" }
            val без = варианты.filter { it.code !in оценены }
            Срез(
                строки,
                (варианты.map { it.code } + нормы.map { it.code }).toSet(),
                buildString {
                    append("вариантов ${варианты.size}, с ОСЗ ${варианты.size - без.size}")
                    if (без.isNotEmpty()) append("; без ОСЗ: ${без.joinToString(", ") { it.code }}")
                    append("; нормативов с порогами на полке ${нормы.size}")
                },
                помеха = when {
                    варианты.isEmpty() -> "вариантов построения нет: засорение считается от варианта"
                    нормы.isEmpty() -> "на полке нет норматива с порогами active_lifetime и passive_lifetime: сверять не с чем"
                    без.isEmpty() -> "у всех вариантов есть ОСЗ"
                    else -> null
                },
            )
        },
        задача = "Оцени засорение для вариантов из среза, у которых ОСЗ нет: время существования после штатного увода, " +
            "пассивный сход при отказе ДУ, Δv увода и баллистический коэффициент. Норматив — код из среза; " +
            "соответствие нормативу НЕ указывай — его считает машина по порогу норматива.",
        поля = listOf(
            Поле("variant", "string", "код варианта из среза"),
            Поле("active_lifetime_years", "number", "лет до схода после штатного увода"),
            Поле("passive_lifetime_years", "number", "лет пассивного схода при отказе ДУ"),
            Поле("deorbit_dv", "number", "Δv увода, м/с"),
            Поле("ballistic_coefficient", "number", "m/(Cd·A), кг/м²"),
            Поле("atmosphere_model", "string", "модель атмосферы, например NRLMSISE-00 при средней активности Солнца"),
            Поле("normative", "string", "код норматива из среза"),
        ),
        разобрать = { _, срез, у ->
            val вариант = строка(у, "variant")
            if (вариант !in срез.коды) throw Отбито("варианта «$вариант» нет в срезе")
            val норма = строка(у, "normative")
            if (норма !in срез.коды) throw Отбито("норматива «$норма» нет в срезе")
            val модель = строка(у, "atmosphere_model").ifBlank { throw Отбито("модель атмосферы не названа") }
            val dv = число(у, "deorbit_dv", "Δv увода")
            val тело = mapper.createObjectNode().put("variant", вариант)
                .put("active_lifetime_years", число(у, "active_lifetime_years", "срок после увода"))
                .put("passive_lifetime_years", число(у, "passive_lifetime_years", "пассивный сход"))
                .put("deorbit_dv", "$dv м/с")
                .put("ballistic_coefficient", число(у, "ballistic_coefficient", "баллистический коэффициент"))
                .put("atmosphere_model", модель)
                .put("normative_active", норма).put("normative_passive", норма)
                .put("notes", "оценка помощника; Δv увода $dv м/с — внесите в бюджет Δv; допущения: ${строка(у, "assumptions")}")
            Предложение("ОСЗ $вариант · увод $dv м/с", тело, строка(у, "why"), строка(у, "assumptions"), (ссылки(у) + вариант + норма).distinct())
        },
    )
}
