// Экспертиза сервисом foresight (КОНЦЕПЦИЯ-ВЕДУЩИЙ-И-ПРОФИЛИ-МИССИЙ §3.5, этап Эк;
// контракт — доп-ТЗ foresight `docs/tz-expertise-for-orbita.md`).
//
// orbita спрашивает, foresight оценивает, orbita записывает. Запрос — одна
// оценка одного объекта к одной точке: TRL технологии, диапазон стоимости,
// срок, реализуемость, риск. Карточка возвращается с разбросом, основаниями
// и особым мнением; РП переносит её значение в запись, и у записи появляется
// источник «экспертиза». Пока карточку не решили люди, источник весит как
// допущение. Когда факт наступил, исход уходит обратно — для счёта.
//
// foresight не на критическом пути: не подключён или отказал — запрос лежит
// неотправленным со словами причины, значение записи остаётся допущением.
package orbita.api.internal

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import orbita.kernel.api.Area
import orbita.kernel.api.Channel
import orbita.kernel.api.Entity
import orbita.kernel.api.EntityStore
import orbita.kernel.api.Provenance
import orbita.kernel.api.projectMissionClass
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.OffsetDateTime

/** Клиент сервиса экспертизы (методы доп-ТЗ foresight §8). */
interface ExpertiseClient {
    /** Принять запрос; повтор с тем же id возвращает существующий: {id, status}. */
    fun submit(request: JsonNode): JsonNode
    /** Последняя карточка запроса; null — карточки ещё нет. */
    fun card(id: String): JsonNode?
    /** Поднять этаж. */
    fun escalate(id: String, floor: Int, reason: String): JsonNode
    /** Исход для счёта. */
    fun outcome(id: String, body: JsonNode): JsonNode
}

/** Отказ сервиса словами: код и причина. */
class ExpertiseRefused(val code: Int, reason: String) : RuntimeException(reason)

/** HTTP-клиент: адрес и служебный ключ — окружением стенда, в репозитории их нет. */
class HttpExpertiseClient(
    private val base: String,
    private val key: String,
    private val mapper: ObjectMapper,
    private val client: HttpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build(),
) : ExpertiseClient {
    private fun запрос(method: String, path: String, body: JsonNode?): JsonNode? {
        val r = HttpRequest.newBuilder(URI.create(base.trimEnd('/') + path))
            .timeout(Duration.ofSeconds(30))
            .header("Authorization", "Bearer $key").header("Content-Type", "application/json")
            .method(method, body?.let { HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(it)) } ?: HttpRequest.BodyPublishers.noBody())
            .build()
        val ответ = client.send(r, HttpResponse.BodyHandlers.ofString())
        if (ответ.statusCode() == 404 && method == "GET") return null
        val узел = runCatching { mapper.readTree(ответ.body()) }.getOrNull()
        if (ответ.statusCode() !in 200..299) {
            throw ExpertiseRefused(ответ.statusCode(), узел?.path("error")?.asText("")?.ifBlank { null } ?: "foresight ответил ${ответ.statusCode()}")
        }
        return узел
    }

    override fun submit(request: JsonNode): JsonNode = запрос("POST", "/api/expertise/requests", request)!!
    override fun card(id: String): JsonNode? = запрос("GET", "/api/expertise/requests/$id", null)
    override fun escalate(id: String, floor: Int, reason: String): JsonNode =
        запрос("POST", "/api/expertise/requests/$id/escalate", mapper.createObjectNode().put("floor", floor).put("reason", reason))!!
    override fun outcome(id: String, body: JsonNode): JsonNode = запрос("POST", "/api/expertise/requests/$id/outcome", body)!!

    companion object {
        /** Клиент из окружения: ORBITA_FORESIGHT_URL и ORBITA_FORESIGHT_KEY; нет — null. */
        fun fromEnv(mapper: ObjectMapper, env: (String) -> String? = System::getenv): ExpertiseClient? {
            val адрес = env("ORBITA_FORESIGHT_URL")?.trim()?.ifBlank { null } ?: return null
            val ключ = env("ORBITA_FORESIGHT_KEY")?.trim()?.ifBlank { null } ?: return null
            return HttpExpertiseClient(адрес, ключ, mapper)
        }
    }
}

class Expertise(
    private val store: EntityStore,
    private val mapper: ObjectMapper,
    /** Клиент foresight; null — не подключён, запросы лежат неотправленными. */
    private val client: ExpertiseClient?,
    /** Правка записи на месте (PATCH /v2/entities): перенос значения карточки идёт ею. */
    private val правка: (project: String, code: String, fields: ObjectNode, author: String, reason: String) -> V2Router.Ответ?,
    /** Источник значения (POST /v2/sources): способ expertise. */
    private val источник: (project: String, body: ObjectNode) -> V2Router.Ответ?,
    private val сейчас: () -> OffsetDateTime = { OffsetDateTime.now() },
) {
    fun list(project: String): ObjectNode {
        val у = mapper.createObjectNode().put("connected", client != null)
        if (client == null) у.put("note", "foresight не подключён: запросы ждут, значения остаются допущениями")
        val м = у.putArray("items")
        запросы(project).sortedByDescending { it.code }.forEach { м.add(вид(it)) }
        return у
    }

    fun view(project: String, code: String): ObjectNode = вид(запрос(project, code))

    fun create(project: String, тело: JsonNode, author: String): ObjectNode {
        require(author.isNotBlank()) { "укажите author — кто ставит на экспертизу" }
        val область = Area.Project(project)
        val объектКод = тело.path("object").asText("").trim()
        val объект = store.byCode(область, объектКод) ?: throw NoSuchElementException("записи «$объектКод» в проекте нет")
        require(объект.kind in ВИДЫ) { "на экспертизу ставятся: ${ВИДЫ.joinToString(" · ")}; «${объект.kind}» — нет" }
        val класс = тело.path("question_class").asText("").trim()
        require(класс in КЛАССЫ) { "класс вопроса: ${КЛАССЫ.joinToString(" · ")}" }
        val вопрос = тело.path("question").asText("").trim()
        require(вопрос.length >= 10) { "сформулируйте вопрос словами — хотя бы одной фразой" }
        if (класс == "feasibility") require(тело.path("criterion").asText("").isNotBlank()) {
            "у вопроса о реализуемости нужен критерий: какое наблюдаемое событие считается исполнением"
        }
        if (класс in setOf("cost", "schedule")) require(тело.path("unit").asText("").isNotBlank()) { "у оценки стоимости и сроков нужна единица" }
        val точка = тело.path("horizon").path("gate").asText("").trim().ifBlank { ближайшаяТочка(project) }
            ?: throw IllegalStateException("у проекта нет точек фазы: к какой точке нужна оценка?")
        val запись = store.byCode(область, точка)?.takeIf { it.kind == "gate" } ?: throw NoSuchElementException("точки «$точка» в проекте нет")
        val этаж = тело.path("floor").asInt(1).coerceIn(1, 3)
        val д = mapper.createObjectNode().put("object", объект.code).put("object_kind", объект.kind)
            .put("question_class", класс).put("question", вопрос)
            .put("level", метка(project)).put("floor", этаж)
            .put("budget_usd", тело.path("budget_usd").takeIf { it.isNumber }?.asDouble() ?: 2.0)
            .put("state", "draft").put("author", author)
        д.putObject("horizon").put("gate", точка).also { г ->
            запись.doc.path("planned_date").asText("").takeIf { it.isNotBlank() }?.let { г.put("date", it) }
        }
        тело.path("unit").asText("").takeIf { it.isNotBlank() }?.let { д.put("unit", it) }
        тело.path("criterion").asText("").takeIf { it.isNotBlank() }?.let { д.put("criterion", it) }
        д.set<JsonNode>("roles", роли(project, класс))
        val занято = запросы(project).mapNotNull { Regex("^EX-(\\d+)$").find(it.code)?.groupValues?.get(1)?.toIntOrNull() }
        val новая = store.create("EX-%04d".format((занято.maxOrNull() ?: 0) + 1), "expertise_request", область, null, д, Provenance(Channel.MANUAL, author))
        return отправить(project, новая, author)
    }

    /** Отправить неотправленный: foresight подключили позже или он отказал. */
    fun send(project: String, code: String, author: String): ObjectNode = отправить(project, запрос(project, code), author)

    fun refresh(project: String, code: String, author: String): ObjectNode {
        val запись = запрос(project, code)
        val клиент = client ?: return вид(заметка(запись, "foresight не подключён: карточки не будет, пока его не подключат", author))
        val удалённый = запись.doc.path("remote").asText("").ifBlank { null } ?: return вид(заметка(запись, "запрос ещё не отправлен", author))
        val карточка = try { клиент.card(удалённый) } catch (e: Exception) {
            return вид(заметка(запись, "foresight не ответил: ${e.message}", author))
        } ?: return вид(заметка(запись, "карточки ещё нет: foresight оценивает", author))
        val д = запись.doc.deepCopy<ObjectNode>()
        val статус = карточка.path("status").asText("screening")
        д.put("state", if (статус in setOf("screening", "with_experts", "decided", "declined")) статус else "sent")
        д.set<JsonNode>("card", сжать(карточка))
        д.put("note", "карточка версии ${карточка.path("version").asInt(1)}: ${словаЭтажа(статус)}")
        store.update(запись.id, д, Provenance(Channel.MANUAL, author))
        return вид(запрос(project, code))
    }

    /**
     * Перенести значение карточки в запись и указать источник «экспертиза».
     * Поле записи — по классу вопроса: TRL технологии, диапазон оценки,
     * вероятность и влияние риска. У сроков и реализуемости поля в записи
     * нет — у них остаётся только источник.
     */
    fun apply(project: String, code: String, author: String): ObjectNode {
        require(author.isNotBlank()) { "укажите author — кто переносит" }
        val запись = запрос(project, code)
        val карточка = запись.doc.path("card").takeIf { it.isObject } ?: throw IllegalStateException("карточки нет: обновите запрос, когда foresight ответит")
        val статус = карточка.path("status").asText("")
        check(статус in setOf("screening", "with_experts", "decided")) { "карточку «$статус» переносить нельзя" }
        val значение = карточка.path("value")
        check(!значение.path("no_data").asBoolean(false)) { "у карточки «нет данных»: переносить нечего — это тоже ответ, а не ноль" }
        val класс = запись.doc.path("question_class").asText()
        val объект = запись.doc.path("object").asText()
        val поля = поля(класс, значение, запись.doc.path("unit").asText(""))
        if (поля != null) {
            val о = правка(project, объект, поля, author, "экспертиза $code: ${карточка.path("summary").asText("").take(200)}")
                ?: throw IllegalStateException("правка записи на этом стенде не включена")
            check(о.code in 200..299) { о.body.path("error").asText(о.body.toString()) }
        }
        val основание = mapper.createObjectNode().put("target", объект).put("way", "expertise")
            .put("expertise", code).put("expertise_status", статус).put("author", author)
            .put("statement", карточка.path("summary").asText("").take(400))
        if (запись.doc.path("object_kind").asText() in orbita.ai.api.Sourcing.KINDS) {
            источник(project, основание)?.let { о -> check(о.code in 200..299) { о.body.path("error").asText(о.body.toString()) } }
        }
        val д = запрос(project, code).doc.deepCopy<ObjectNode>()
        val применено = д.putObject("applied")
        применено.put("field", поля?.fieldNames()?.asSequence()?.joinToString(",") ?: "—")
        применено.set<JsonNode>("value", значение)
        применено.put("version", карточка.path("version").asInt(1)).put("by", author).put("at", сейчас().toString())
        д.put("note", if (поля == null) "поля записи у класса «$класс» нет: перенесён источник" else "перенесено в $объект; источник — экспертиза (${словаЭтажа(статус)})")
        store.update(запись.id, д, Provenance(Channel.MANUAL, author))
        return вид(запрос(project, code))
    }

    fun outcome(project: String, code: String, тело: JsonNode, author: String): ObjectNode {
        val запись = запрос(project, code)
        check(запись.doc.path("outcome").isMissingNode || запись.doc.path("outcome").isNull) { "исход по $code уже записан" }
        require(!тело.path("value").isMissingNode) { "укажите value — что получилось на деле" }
        val источник = тело.path("source").asText("").trim()
        require(источник.isNotBlank()) { "укажите source — откуда известен исход: документ, испытание, контракт" }
        val дата = тело.path("date").asText("").trim().ifBlank { сейчас().toLocalDate().toString() }
        val исход = mapper.createObjectNode().put("source", источник).put("date", дата).put("by", author)
        исход.set<JsonNode>("value", тело.path("value"))
        var отправлен = false
        var слово = "исход записан"
        val удалённый = запись.doc.path("remote").asText("").ifBlank { null }
        if (client != null && удалённый != null) {
            try {
                client.outcome(удалённый, mapper.createObjectNode().put("source", источник).put("date", дата).put("by", author).set("value", тело.path("value")))
                отправлен = true; слово = "исход отправлен в foresight для счёта"
            } catch (e: Exception) { слово = "исход записан; foresight не принял: ${e.message}" }
        } else if (client == null) слово = "исход записан; foresight не подключён — отправится, когда подключат"
        исход.put("sent", отправлен)
        val д = запись.doc.deepCopy<ObjectNode>().also { it.set<JsonNode>("outcome", исход); it.put("note", слово) }
        store.update(запись.id, д, Provenance(Channel.MANUAL, author))
        return вид(запрос(project, code))
    }

    // --- внутреннее ------------------------------------------------------------

    private fun отправить(project: String, запись: Entity, author: String): ObjectNode {
        val клиент = client ?: return вид(заметка(запись, "foresight не подключён: запрос ждёт; значение остаётся допущением", author))
        if (запись.doc.path("level").asText() == "L2") {
            return вид(заметка(запись, "закрытые материалы (L2) из контура не уходят: такой запрос foresight оценит только в контуре заказчика", author))
        }
        return try {
            val ответ = клиент.submit(запросДляСервиса(project, запись))
            val д = запись.doc.deepCopy<ObjectNode>().put("state", "sent").put("remote", ответ.path("id").asText(запись.code))
                .put("note", "принят foresight: ${ответ.path("status").asText("ждёт оценки")}")
            store.update(запись.id, д, Provenance(Channel.MANUAL, author))
            вид(запрос(project, запись.code))
        } catch (e: ExpertiseRefused) {
            вид(заметка(запись, "foresight отказал (${e.code}): ${e.message}", author, состояние = if (e.code in setOf(400, 402, 403)) "declined" else "draft"))
        } catch (e: Exception) {
            вид(заметка(запись, "foresight не ответил: ${e.message}", author))
        }
    }

    /** Тело запроса по доп-ТЗ foresight §3: открытая часть текстом, метка, роли данными. */
    private fun запросДляСервиса(project: String, запись: Entity): ObjectNode {
        val д = запись.doc
        val область = Area.Project(project)
        val объект = store.byCode(область, д.path("object").asText())
        val класс = store.projectMissionClass(project)
        val у = mapper.createObjectNode().put("id", "$project/${запись.code}")
            .put("question_class", д.path("question_class").asText()).put("question", д.path("question").asText())
            .put("level", д.path("level").asText()).put("floor", д.path("floor").asInt(1)).put("budget_usd", д.path("budget_usd").asDouble(2.0))
        у.putObject("project").put("code", project).put("name", store.byCode(область, project)?.doc?.path("name")?.asText("") ?: "")
        у.putObject("object").put("code", д.path("object").asText()).put("kind", д.path("object_kind").asText())
            .put("name", объект?.let { текст(it) } ?: "")
        у.set<JsonNode>("horizon", д.path("horizon"))
        д.path("unit").asText("").takeIf { it.isNotBlank() }?.let { у.put("unit", it) }
        д.path("criterion").asText("").takeIf { it.isNotBlank() }?.let { у.put("criterion", it) }
        у.set<JsonNode>("roles", д.path("roles"))
        у.put("context_open", buildString {
            класс?.let { appendLine("Род миссии: ${it.doc.path("name").asText()}. ${it.doc.path("prompt_context").asText("")}") }
            store.list(область, "intent").firstOrNull()?.let { appendLine("Замысел: для кого — ${it.doc.path("for_whom").asText()}; что — ${it.doc.path("what").asText()}; где — ${it.doc.path("where").asText()}; горизонт — ${it.doc.path("horizon").asText()}") }
            объект?.let { appendLine("Объект оценки: ${it.code} — ${текст(it)}") }
        }.trim())
        объект?.let { о -> текущее(д.path("question_class").asText(), о)?.let { у.set<JsonNode>("current", it) } }
        return у
    }

    private fun текущее(класс: String, о: Entity): JsonNode? = when (класс) {
        "trl" -> о.doc.path("trl_current").takeIf { it.isNumber }?.let { mapper.createObjectNode().put("trl", it.asInt()) }
        "cost" -> о.doc.path("range").takeIf { it.isObject }
        "risk" -> mapper.createObjectNode().put("probability", о.doc.path("probability").asInt(0)).put("impact", о.doc.path("impact").asInt(0))
            .takeIf { о.doc.path("probability").isNumber }
        else -> null
    }

    /** Поля записи из значения карточки по классу; null — у класса поля нет. */
    private fun поля(класс: String, значение: JsonNode, единица: String): ObjectNode? = when (класс) {
        "trl" -> значение.path("trl").takeIf { it.isNumber }?.let { mapper.createObjectNode().put("trl_current", it.asInt().coerceIn(1, 9)) }
            ?: throw IllegalStateException("в карточке нет TRL")
        "cost" -> {
            val min = значение.path("min"); val max = значение.path("max")
            check(min.isNumber && max.isNumber) { "в карточке нет диапазона min–max" }
            mapper.createObjectNode().also { у ->
                у.putObject("range").put("min", min.asDouble()).put("max", max.asDouble())
                    .put("unit", значение.path("unit").asText("").ifBlank { единица })
            }
        }
        "risk" -> {
            val в = значение.path("probability"); val вл = значение.path("impact")
            check(в.isNumber && вл.isNumber) { "в карточке нет вероятности и влияния" }
            mapper.createObjectNode().put("probability", в.asInt().coerceIn(1, 5)).put("impact", вл.asInt().coerceIn(1, 5))
        }
        else -> null
    }

    /** Роли из профиля миссии: те, чьи шкалы покрывают класс вопроса, и критик. */
    private fun роли(project: String, класс: String): JsonNode {
        val м = mapper.createArrayNode()
        store.projectMissionClass(project)?.doc?.path("expertise")?.forEach { р ->
            val шкалы = р.path("scales").map { it.asText() }
            if (класс in шкалы || р.path("role").asText() == "critic") м.add(р)
        }
        return м
    }

    /** Метка по грифу материалов проекта; без материалов данные проекта всё равно внутренние — L1. */
    private fun метка(project: String): String {
        val грифы = store.list(Area.Project(project), "material").map { it.doc.path("classification").asText("") }
        return when {
            грифы.any { it in setOf("dsp", "state_secret") } -> "L2"
            грифы.isNotEmpty() && грифы.all { it == "open" } -> "L0"
            else -> "L1"
        }
    }

    private fun сжать(к: JsonNode): ObjectNode {
        val у = mapper.createObjectNode().put("version", к.path("version").asInt(1)).put("status", к.path("status").asText(""))
        у.set<JsonNode>("value", к.path("value"))
        у.put("summary", сводка(к))
        к.path("dissent").takeIf { it.isArray && it.size() > 0 }?.let { д -> у.put("dissent", д.joinToString("; ") { "${it.path("who").asText(it.path("role").asText())}: ${it.path("position").asText(it.asText())}" }) }
        к.path("check_first").let { ч -> (if (ч.isArray) ч.joinToString("; ") { it.asText() } else ч.asText("")).takeIf { it.isNotBlank() }?.let { у.put("check_first", it) } }
        к.path("cost_usd").takeIf { it.isNumber }?.let { у.put("cost_usd", it.asDouble()) }
        return у
    }

    /** Значение карточки словами — сервер, а не экран. */
    private fun сводка(к: JsonNode): String {
        val в = к.path("value")
        if (в.path("no_data").asBoolean(false)) return "нет данных"
        return when {
            в.has("trl") -> "TRL ${в.path("trl").asInt()}" + (в.path("ad2").takeIf { it.isNumber }?.let { ", трудность повышения AD2 ${it.asInt()}" } ?: "") +
                (в.path("years_to_trl6").takeIf { it.isObject }?.let { ", до TRL 6 ${it.path("min").asText()}–${it.path("max").asText()} лет" } ?: "")
            в.has("probability") && в.has("impact") -> "вероятность ${в.path("probability").asInt()}, влияние ${в.path("impact").asInt()}"
            в.has("probability") -> "вероятность ${в.path("probability").asText()} %"
            в.has("min") && в.has("max") -> "${в.path("min").asText()}–${в.path("max").asText()} ${в.path("unit").asText("")}".trim() +
                (в.path("likely").takeIf { it.isNumber }?.let { ", вероятнее ${it.asText()}" } ?: "")
            else -> в.toString().take(200)
        } + " · ${словаЭтажа(к.path("status").asText())}"
    }

    private fun словаЭтажа(с: String) = when (с) {
        "screening" -> "оценка агентов"
        "with_experts" -> "у экспертов"
        "decided" -> "решено людьми"
        "declined" -> "отклонено foresight"
        else -> с
    }

    private fun заметка(запись: Entity, слово: String, author: String, состояние: String? = null): Entity {
        val д = запись.doc.deepCopy<ObjectNode>().put("note", слово)
        состояние?.let { д.put("state", it) }
        store.update(запись.id, д, Provenance(Channel.MANUAL, author))
        return store.byId(запись.id) ?: запись
    }

    private fun запросы(project: String): List<Entity> = store.list(Area.Project(project), "expertise_request")

    private fun запрос(project: String, code: String): Entity =
        store.byCode(Area.Project(project), code)?.takeIf { it.kind == "expertise_request" }
            ?: throw NoSuchElementException("запроса экспертизы «$code» в проекте нет")

    private fun текст(e: Entity): String =
        listOf("name", "statement", "title", "text").firstNotNullOfOrNull { e.doc.path(it).asText("").trim().ifBlank { null } }?.take(200) ?: e.code

    private fun ближайшаяТочка(project: String): String? {
        val точки = store.list(Area.Project(project), "gate")
            .filter { it.status != "cancelled" && it.status != "passed" }
            .filter { it.doc.path("kind").asText("phase") == "phase" }
        return точки.filter { it.doc.path("planned_date").asText("").isNotBlank() }
            .minByOrNull { it.doc.path("planned_date").asText("") }?.code
            ?: точки.minByOrNull { it.code }?.code
    }

    private fun вид(e: Entity): ObjectNode = e.doc.deepCopy<ObjectNode>().put("code", e.code)

    companion object {
        val ВИДЫ = setOf("technology", "cost_estimate", "risk", "constellation_variant", "wbs_package")
        val КЛАССЫ = listOf("trl", "cost", "schedule", "feasibility", "risk")
    }
}
