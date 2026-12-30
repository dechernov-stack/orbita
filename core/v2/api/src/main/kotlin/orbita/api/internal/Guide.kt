// Ведущий по методике (КОНЦЕПЦИЯ-ВЕДУЩИЙ-И-ПРОФИЛИ-МИССИЙ §3.3, этап Э3).
//
// Ведущий знает методику, но решает не он. Он ведёт РП разговором по
// сцене, на языке миссии, даёт разумные оценки с допущениями и предлагает
// записи. Каждая запись — предложение, которое РП принимает галками, и
// принятие идёт ТОЙ ЖЕ ручной формой вида, с её проверками. Принятое
// значение получает допущение до ближайшей точки: оценка ведущего — не факт.
//
// Где проект, ведущий не гадает: следующий шаг сервера, сцена и её условия,
// профиль миссии и записи проекта собираются машиной в каждый ход. Знание
// сверх этого он берёт инструментами чтения (словарь, узлы, факты, нормативы,
// сцена, похожее). Если модель недоступна или вызовы не включены, ход
// записывается словами следующего шага сервера: ИИ не на критическом пути.
package orbita.api.internal

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode
import orbita.ai.api.AiService
import orbita.ai.api.ProviderUnavailable
import orbita.ai.api.Sourcing
import orbita.ai.api.Tool
import orbita.ai.api.ToolHandler
import orbita.kernel.api.Area
import orbita.kernel.api.Channel
import orbita.kernel.api.Entity
import orbita.kernel.api.EntityStore
import orbita.kernel.api.Provenance
import orbita.kernel.api.projectMissionClass
import orbita.kernel.schema.GeneratedKinds
import java.time.OffsetDateTime

class Guide(
    private val store: EntityStore,
    /** Служба живых вызовов; null — вызовов на стенде нет, ведущий говорит словами следующего шага. */
    private val service: AiService?,
    private val mapper: ObjectMapper,
    /** Следующий шаг сервера (NextStep): где проект и что держит. */
    private val next: (project: String) -> JsonNode?,
    /** Сцена фазы проекта: вопрос, условия выхода с причинами (движок). */
    private val scene: (project: String, scene: String) -> JsonNode?,
    /** Ручная форма вида: метод, путь, проект, тело → ответ. Принятие идёт через неё. */
    private val форма: (method: String, path: String, project: String, body: String?) -> V2Router.Ответ?,
    /** Объявить допущение принятому значению: проект, запись, владелец, точка, чем подтвердится. */
    private val допущение: (project: String, target: String, owner: String, gate: String, validation: String) -> Unit = { _, _, _, _, _ -> },
    /** Инструменты чтения (ModelToolbox); пусто — знание только из контекста хода. */
    private val tools: List<Tool> = emptyList(),
    private val handler: (project: String) -> ToolHandler? = { null },
    private val сейчас: () -> OffsetDateTime = { OffsetDateTime.now() },
) {
    /** Ведущий тоже не обходит ворота: отбитое машиной — с причиной. */
    private class Отбито(причина: String) : RuntimeException(причина)

    fun start(project: String, author: String, сцена: String?): ObjectNode {
        require(author.isNotBlank()) { "укажите author — кто ведёт разговор: решать будет человек" }
        val область = Area.Project(project)
        val занято = сессии(project).mapNotNull { Regex("^GS-(\\d+)$").find(it.code)?.groupValues?.get(1)?.toIntOrNull() }
        val д = mapper.createObjectNode().put("author", author)
        сцена?.takeIf { it.isNotBlank() }?.let { д.put("scene", it) }
        д.putArray("turns"); д.putArray("proposals"); д.putArray("expertise"); д.putArray("refused")
        val запись = store.create("GS-%04d".format((занято.maxOrNull() ?: 0) + 1), "guide_session", область, сцена, д, Provenance(Channel.MANUAL, author))
        return вид(запись)
    }

    fun list(project: String): ObjectNode {
        val у = mapper.createObjectNode()
        val м = у.putArray("items")
        сессии(project).sortedByDescending { it.code }.forEach { м.add(кратко(it)) }
        return у
    }

    fun view(project: String, code: String): ObjectNode = вид(сессия(project, code))

    /** Ход РП: реплика → ответ ведущего с предложениями. Ответ модели проходит ворота машины. */
    fun say(project: String, code: String, text: String, author: String): ObjectNode {
        require(text.isNotBlank()) { "реплика пуста: скажите, что вы хотите сделать или спросить" }
        require(author.isNotBlank()) { "укажите author" }
        val запись = сессия(project, code)
        val д = запись.doc.deepCopy<ObjectNode>()
        val ходы = (д.path("turns") as? ArrayNode) ?: д.putArray("turns")
        val n = ходы.size() + 1
        val шаг = next(project)
        val ключСцены = шаг?.path("scene")?.asText("")?.ifBlank { null } ?: д.path("scene").asText("").ifBlank { null }
        ходы.addObject().put("n", n).put("role", "pm").put("text", text.trim()).put("at", сейчас().toString())
            .also { у -> ключСцены?.let { у.put("scene", it) } }

        val контекст = контекст(project, д, шаг, ключСцены)
        val ответ = mapper.createObjectNode().put("n", n + 1).put("role", "guide").put("at", сейчас().toString())
        ключСцены?.let { ответ.put("scene", it) }
        val отбито = mutableListOf<String>()
        val предложения = mutableListOf<ObjectNode>()
        val экспертиза = mutableListOf<ObjectNode>()
        if (service == null) {
            ответ.put("text", безМодели(шаг)).put("note", "вызовы ИИ на стенде не включены: ведущий говорит словами следующего шага")
        } else {
            val промпт = промпт(контекст, text.trim())
            try {
                val а = service.askWithTools(project, "guide_turn", промпт, tools, handler(project) ?: ToolHandler { имя, _ ->
                    mapper.createObjectNode().put("error", "инструмента «$имя» нет")
                }, maxTokens = 6000, schema = схема())
                val узел = runCatching { mapper.readTree(а.text) }.getOrNull() ?: throw ProviderUnavailable("ответ ведущего не разобрался как JSON")
                ответ.put("text", узел.path("reply").asText("").ifBlank { "(ведущий промолчал)" })
                узел.path("proposals").forEachIndexed { i, п ->
                    try { предложения += предложение(project, контекст.коды, п, n + 1, i + 1) } catch (e: Отбито) {
                        отбито += "«${п.path("title").asText(п.path("target_kind").asText("?"))}»: ${e.message}"
                    }
                }
                узел.path("expertise").forEach { э ->
                    val класс = э.path("question_class").asText("")
                    if (класс in КЛАССЫ && э.path("object").asText("").isNotBlank() && э.path("question").asText("").isNotBlank()) {
                        экспертиза += mapper.createObjectNode().put("turn", n + 1).put("object", э.path("object").asText())
                            .put("question_class", класс).put("question", э.path("question").asText()).put("why", э.path("why").asText(""))
                    }
                }
                ответ.put("note", "предложено ${предложения.size}" + (if (отбито.isNotEmpty()) ", машина отбила ${отбито.size}" else "") +
                    (if (экспертиза.isNotEmpty()) ", на экспертизу ${экспертиза.size}" else ""))
            } catch (e: ProviderUnavailable) {
                ответ.put("text", безМодели(шаг)).put("note", "модель недоступна (${e.message}): ведущий говорит словами следующего шага")
            }
        }
        ходы.add(ответ)
        val пп = (д.path("proposals") as? ArrayNode) ?: д.putArray("proposals"); предложения.forEach { пп.add(it) }
        val ээ = (д.path("expertise") as? ArrayNode) ?: д.putArray("expertise"); экспертиза.forEach { ээ.add(it) }
        val оо = (д.path("refused") as? ArrayNode) ?: д.putArray("refused"); отбито.forEach { оо.add(it) }
        store.update(запись.id, д, Provenance(Channel.MANUAL, author))
        return вид(сессия(project, code))
    }

    fun accept(project: String, code: String, keys: List<String>, author: String): ObjectNode {
        require(author.isNotBlank()) { "укажите author — кто принимает" }
        require(keys.isNotEmpty()) { "отметьте, что принять: keys" }
        val запись = сессия(project, code)
        val д = запись.doc.deepCopy<ObjectNode>()
        val точка = ближайшаяТочка(project)
        val принято = mapper.createArrayNode()
        val отказ = mapper.createArrayNode()
        keys.forEach { ключ ->
            val п = д.path("proposals").firstOrNull { it.path("key").asText() == ключ } as? ObjectNode
                ?: throw NoSuchElementException("предложения «$ключ» в разговоре $code нет")
            check(п.path("state").asText() == "pending") { "предложение «$ключ» уже решено: ${п.path("state").asText()}" }
            val вид = п.path("target_kind").asText()
            val путь = ФОРМЫ.getValue(вид)
            val тело = (mapper.readTree(п.path("body").asText()) as ObjectNode).put("author", author)
            try {
                val ответ = форма("POST", путь, project, тело.toString())
                    ?: throw IllegalStateException("ручная форма «$путь» на этом стенде не включена")
                check(ответ.code in 200..299) { ответ.body.path("error").asText(ответ.body.toString()) }
                val новая = ответ.body.path("code").asText("").ifBlank {
                    ответ.body.path("id").asText("").let { id -> if (id.isBlank()) "" else store.byId(id)?.code.orEmpty() }
                }
                п.put("state", "accepted").put("record", новая).put("by", author).put("at", сейчас().toString())
                var основание = ""
                if (новая.isNotBlank() && вид in Sourcing.KINDS && точка != null) {
                    runCatching {
                        допущение(project, новая, author, точка, "предложено ведущим; допущения: ${п.path("assumptions").asText()}")
                    }.onSuccess { основание = "допущение до точки $точка" }
                }
                принято.addObject().put("key", ключ).put("record", новая).put("basis", основание)
            } catch (e: IllegalArgumentException) {
                отказ.addObject().put("key", ключ).put("error", e.message ?: "форма отказала")
            } catch (e: IllegalStateException) {
                отказ.addObject().put("key", ключ).put("error", e.message ?: "форма отказала")
            }
        }
        store.update(запись.id, д, Provenance(Channel.MANUAL, author))
        return вид(сессия(project, code)).also { у -> у.set<JsonNode>("accepted", принято); у.set<JsonNode>("failed", отказ) }
    }

    fun reject(project: String, code: String, keys: List<String>, reason: String, author: String): ObjectNode {
        require(author.isNotBlank()) { "укажите author — кто отклоняет" }
        val запись = сессия(project, code)
        val д = запись.doc.deepCopy<ObjectNode>()
        keys.forEach { ключ ->
            val п = д.path("proposals").firstOrNull { it.path("key").asText() == ключ } as? ObjectNode
                ?: throw NoSuchElementException("предложения «$ключ» в разговоре $code нет")
            check(п.path("state").asText() == "pending") { "предложение «$ключ» уже решено" }
            п.put("state", "rejected").put("by", author).put("at", сейчас().toString())
            reason.trim().ifBlank { null }?.let { п.put("reason", it) }
        }
        store.update(запись.id, д, Provenance(Channel.MANUAL, author))
        return вид(сессия(project, code))
    }

    // --- контекст хода ---------------------------------------------------------

    private class Контекст(val текст: String, val коды: Set<String>)

    private fun контекст(project: String, д: JsonNode, шаг: JsonNode?, ключСцены: String?): Контекст {
        val с = StringBuilder()
        val коды = mutableSetOf<String>()
        с.appendLine("## Где проект (следующий шаг сервера)")
        if (шаг == null) с.appendLine("шаг не вычислен") else {
            с.appendLine("сцена ${шаг.path("scene").asText()} «${шаг.path("scene_title").asText()}»; почему этот шаг: ${шаг.path("why_this").asText()}")
            с.appendLine("что сделать: ${шаг.path("do").asText()}")
            шаг.path("now").asText("").takeIf { it.isNotBlank() }?.let { с.appendLine("чего не хватает: $it") }
            шаг.path("why").asText("").takeIf { it.isNotBlank() }?.let { с.appendLine("зачем: $it") }
            шаг.path("result").asText("").takeIf { it.isNotBlank() }?.let { с.appendLine("что получится: $it") }
        }
        ключСцены?.let { scene(project, it) }?.let { сц ->
            с.appendLine("вопрос сцены: ${сц.path("question").asText()}; роль: ${сц.path("role").asText()}")
            сц.path("exit").forEach { у ->
                с.appendLine("  условие ${if (у.path("passed").asBoolean()) "✓" else "☐"} ${у.path("title").asText()}" +
                    (у.path("why").asText("").takeIf { it.isNotBlank() }?.let { " — $it" } ?: ""))
            }
        }
        с.appendLine()
        с.appendLine("## Профиль миссии")
        val класс = store.projectMissionClass(project)
        if (класс == null) с.appendLine("класс миссии не выбран: оси вариантов орбитальные, условия шаблона все") else {
            с.appendLine("${класс.code} «${класс.doc.path("name").asText()}»: ${класс.doc.path("prompt_context").asText("")}")
            класс.doc.path("trade_space").takeIf { it.size() > 0 }?.let { о ->
                с.appendLine("оси вариантов: " + о.joinToString("; ") { "${it.path("axis").asText()} — ${it.path("name").asText()} [${it.path("unit").asText()}]" +
                    (it.path("values").takeIf { в -> в.size() > 0 }?.let { в -> ": " + в.joinToString(" · ") { x -> x.asText() } } ?: "") })
            }
            класс.doc.path("analyses").takeIf { it.size() > 0 }?.let { а -> с.appendLine("анализы рода миссии: " + а.joinToString(", ") { it.path("name").asText() }) }
        }
        с.appendLine()
        с.appendLine("## Записи проекта (коды — то, на что можно ссылаться)")
        var строк = 0
        ВИДЫ_СРЕЗА.forEach { вид ->
            живые(project, вид).forEach { e ->
                коды += e.code
                if (строк < 80) { с.appendLine("${e.code} [$вид] ${текст(e)}"); строк++ }
            }
        }
        if (строк == 0) с.appendLine("записей пока нет")
        с.appendLine()
        с.appendLine("## Разговор до этого хода")
        д.path("turns").toList().takeLast(8).forEach { х ->
            с.appendLine("${if (х.path("role").asText() == "pm") "РП" else "ведущий"}: ${х.path("text").asText().take(800)}")
        }
        return Контекст(с.toString(), коды)
    }

    private fun промпт(к: Контекст, реплика: String): String = buildString {
        // Источники методики (решение владельца 30.12): NASA — основа,
        // РК-11-КТ — ссылкой там, где отечественный порядок расходится.
        appendLine("Ты — ведущий по методике системной инженерии NASA (NPR 7120.5, NPR 7123.1, NASA SE Handbook).")
        appendLine("Основа — NASA. Где отечественный порядок (РК-11-КТ) расходится с NASA, скажи об этом одной ссылкой: что требует РК-11-КТ и чем это отличается.")
        appendLine("Ты ведёшь руководителя проекта (РП) по фазе: от замысла до KDP-B. Решает РП, ты помогаешь дойти до решения.")
        appendLine()
        appendLine("Правила:")
        appendLine("- Говори по-русски, на языке ЭТОЙ миссии (её профиль ниже), коротко. Не больше двух вопросов за ход.")
        appendLine("- Держись сцены, где проект: закрой невыполненное условие. Если РП спрашивает о другом — ответь и верни к шагу.")
        appendLine("- Давай разумные оценки: по аналогам, фактам проекта и общему знанию. Каждое число — допущение: назови основание и чем его подтвердить.")
        appendLine("- Не выдавай оценку за факт и не решай за РП. Не выдумывай коды записей: ссылайся только на коды из среза.")
        appendLine("- Предлагай записи ТОЛЬКО видами из перечня форм ниже; тело — поля формы вида. Не больше пяти предложений за ход.")
        appendLine("- Если оценка несущая (на ней стоит решение или порог), держит точку и опирается только на допущение — предложи поставить её на экспертизу (поле expertise), сам её не утверждай.")
        appendLine("- Если знания не хватает, возьми его инструментами чтения: словарь, узлы, факты, нормативы, сцена, похожее.")
        appendLine()
        appendLine("## Формы, которыми можно записать (вид — поля)")
        ФОРМЫ.keys.forEach { вид -> appendLine("- $вид: ${поляФормы(вид)}") }
        appendLine()
        append(к.текст)
        appendLine()
        appendLine("## Реплика РП")
        appendLine(реплика)
        appendLine()
        appendLine("Ответь JSON: reply — твой ответ РП; proposals — [{target_kind, title, body, why, assumptions, refs}]; expertise — [{object, question_class (trl·cost·schedule·feasibility·risk), question, why}].")
    }

    private fun поляФормы(вид: String): String {
        val спец = GeneratedKinds.byCode[вид] ?: return "поля формы"
        return спец.fields.filter { it !in setOf("author", "status") }.joinToString(", ") { поле ->
            val обязательно = if (поле in спец.requiredFields) "*" else ""
            val перечень = спец.enums[поле]?.let { "[${it.joinToString("|")}]" } ?: ""
            "$поле$обязательно$перечень"
        }
    }

    private fun схема(): JsonNode {
        val к = mapper.createObjectNode().put("type", "object")
        val св = к.putObject("properties")
        св.putObject("reply").put("type", "string")
        val п = св.putObject("proposals").put("type", "array").putObject("items").put("type", "object")
        val пс = п.putObject("properties")
        listOf("target_kind", "title", "why", "assumptions").forEach { пс.putObject(it).put("type", "string") }
        пс.putObject("body").put("type", "object")
        пс.putObject("refs").put("type", "array").putObject("items").put("type", "string")
        п.putArray("required").add("target_kind").add("title").add("body")
        val э = св.putObject("expertise").put("type", "array").putObject("items").put("type", "object")
        val эс = э.putObject("properties")
        listOf("object", "question", "why").forEach { эс.putObject(it).put("type", "string") }
        эс.putObject("question_class").putArray("enum").also { м -> КЛАССЫ.forEach { м.add(it) } }
        к.putArray("required").add("reply")
        return к
    }

    // --- ворота машины ---------------------------------------------------------

    private fun предложение(project: String, коды: Set<String>, п: JsonNode, ход: Int, i: Int): ObjectNode {
        val вид = п.path("target_kind").asText("").trim()
        if (вид !in ФОРМЫ) throw Отбито("вид «$вид» ведущий записывать не умеет: ${ФОРМЫ.keys.joinToString(" · ")}")
        val тело = п.path("body") as? ObjectNode ?: throw Отбито("нет тела формы")
        if (тело.isEmpty) throw Отбито("пустое тело формы")
        val ссылки = п.path("refs").mapNotNull { it.asText("").trim().ifBlank { null } }
        val чужие = ссылки.filter { it !in коды }
        if (чужие.isNotEmpty()) throw Отбито("ссылки вне проекта: ${чужие.joinToString(", ")}")
        val допущения = п.path("assumptions").asText("").trim()
        if (естьЧисло(тело) && допущения.isBlank()) throw Отбито("число без допущений: на чём оно стоит?")
        тело.remove(listOf("author", "code", "project"))
        return mapper.createObjectNode().put("key", "t${ход}p$i").put("turn", ход)
            .put("title", п.path("title").asText("").ifBlank { вид }).put("target_kind", вид)
            .put("body", тело.toString()).put("why", п.path("why").asText("")).put("assumptions", допущения)
            .put("state", "pending")
            .also { у -> у.putArray("refs").also { м -> ссылки.forEach { м.add(it) } } }
    }

    private fun естьЧисло(у: JsonNode): Boolean = when {
        у.isNumber -> true
        у.isContainerNode -> у.any { естьЧисло(it) }
        else -> false
    }

    private fun безМодели(шаг: JsonNode?): String =
        if (шаг == null) "Где проект, сервер сейчас не сказал. Откройте «Сейчас» на мостике."
        else "Сейчас — сцена ${шаг.path("scene").asText()} «${шаг.path("scene_title").asText()}». ${шаг.path("do").asText()}" +
            (шаг.path("now").asText("").takeIf { it.isNotBlank() }?.let { ". Не хватает: $it" } ?: "") +
            (шаг.path("result").asText("").takeIf { it.isNotBlank() }?.let { ". Получится: $it" } ?: "") + "."

    // --- общее -----------------------------------------------------------------

    private fun сессии(project: String): List<Entity> = store.list(Area.Project(project), "guide_session")

    private fun сессия(project: String, code: String): Entity =
        store.byCode(Area.Project(project), code)?.takeIf { it.kind == "guide_session" }
            ?: throw NoSuchElementException("разговора с ведущим «$code» в проекте нет")

    private fun живые(project: String, вид: String): List<Entity> =
        store.list(Area.Project(project), вид).filter { it.status != "cancelled" }.sortedBy { it.code }

    private fun текст(e: Entity): String =
        listOf("name", "statement", "title", "text", "what", "key").firstNotNullOfOrNull { e.doc.path(it).asText("").trim().ifBlank { null } }?.take(140) ?: ""

    private fun ближайшаяТочка(project: String): String? {
        val точки = store.list(Area.Project(project), "gate")
            .filter { it.status != "cancelled" && it.status != "passed" }
            .filter { it.doc.path("kind").asText("phase") == "phase" }
        return точки.filter { it.doc.path("planned_date").asText("").isNotBlank() }
            .minByOrNull { it.doc.path("planned_date").asText("") }?.code
            ?: точки.minByOrNull { it.code }?.code
    }

    private fun кратко(e: Entity): ObjectNode {
        val ходы = e.doc.path("turns")
        return mapper.createObjectNode().put("code", e.code).put("author", e.doc.path("author").asText())
            .put("scene", e.doc.path("scene").asText("")).put("turns", ходы.size())
            .put("pending", e.doc.path("proposals").count { it.path("state").asText() == "pending" })
            .put("last", ходы.lastOrNull()?.path("text")?.asText("")?.take(160) ?: "")
    }

    private fun вид(e: Entity): ObjectNode {
        val у = e.doc.deepCopy<ObjectNode>().put("code", e.code)
        у.put("pending", e.doc.path("proposals").count { it.path("state").asText() == "pending" })
        (у.path("proposals") as? ArrayNode)?.forEach { х ->
            (х as ObjectNode).set<JsonNode>("body", runCatching { mapper.readTree(х.path("body").asText()) }.getOrDefault(mapper.createObjectNode()))
        }
        return у
    }

    companion object {
        /** Вид записи → ручная форма. Ведущий пишет только тем, чем пишет РП. */
        val ФОРМЫ: Map<String, String> = linkedMapOf(
            "stakeholder" to "/v2/stakeholders",
            "need" to "/v2/needs",
            "goal" to "/v2/goals",
            "constraint" to "/v2/constraints",
            "service" to "/v2/services",
            "criterion" to "/v2/criteria",
            "constellation_variant" to "/v2/variants",
            "requirement" to "/v2/requirements",
            "scenario" to "/v2/scenarios",
            "technology" to "/v2/technologies",
            "risk" to "/v2/risks",
            "cost_estimate" to "/v2/wbs/estimate",
        )

        /** Что ведущий держит в срезе: постановка, концепция, требования, программатика. */
        private val ВИДЫ_СРЕЗА = listOf(
            "intent", "stakeholder", "need", "goal", "constraint", "service", "criterion",
            "component", "constellation_variant", "baseline_concept", "requirement", "scenario",
            "technology", "risk", "wbs_package", "cost_estimate", "gate",
        )

        val КЛАССЫ = listOf("trl", "cost", "schedule", "feasibility", "risk")
    }
}
