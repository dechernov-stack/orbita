// Источник у ручного ввода и у слова специалиста (ЗАДАНИЕ-ИСТОЧНИК-РУЧНОГО-ВВОДА,
// пункт 5 карты маршрута).
//
// Значение, введённое руками или принесённое специалистом, получает источник
// записью вида `basis`:
// - документ — абзац материала: якорь должен быть в каноне, цитата — в тексте
//   блока, иначе отказ (как у фактов: на выдуманный абзац не сошлёшься);
// - слово специалиста — его формулировка; основанием становится после
//   подтверждения самим специалистом (секретарь foresight: высказывание
//   становится фактом с авторством после подтверждения);
// - допущение — объявляется с владельцем и точкой, к которой подтвердится.
//
// Реестр показывает все записи маршрута с состоянием источника. Без источника
// значение — допущение, и экран называет его так.
package orbita.api.internal

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import orbita.ai.api.Sourcing
import orbita.api.api.Actor
import orbita.kernel.api.Area
import orbita.kernel.api.Channel
import orbita.kernel.api.Entity
import orbita.kernel.api.EntityStore
import orbita.kernel.api.LinkRegistry
import orbita.kernel.api.Provenance
import orbita.kernel.schema.GeneratedKinds
import java.time.OffsetDateTime

class SourceRoutes(
    private val store: EntityStore,
    private val links: LinkRegistry?,
    /** Канон материала: якорь → текст блока; null — канона нет. */
    private val канон: (project: String, material: String) -> Map<String, String>?,
    private val mapper: ObjectMapper,
    private val сейчас: () -> OffsetDateTime = { OffsetDateTime.now() },
) {
    private val подтвердить = Regex("/v2/sources/(BS-[0-9]+)/confirm")

    fun handle(method: String, path: String, query: Map<String, String>, body: String?, actor: Actor?): V2Router.Ответ? {
        if (!path.startsWith("/v2/sources")) return null
        val проект = query["project"]?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("укажите ?project=<код проекта>")
        val тело = (mapper.readTree(body ?: "{}") as? ObjectNode) ?: mapper.createObjectNode()
        val кто = actor?.login ?: тело.path("author").asText("").trim().ifBlank { query["author"].orEmpty().trim() }
        return try {
            when {
                method == "GET" && path == "/v2/sources" -> V2Router.Ответ(200, реестр(проект, query["state"], query["kind"]))
                method == "GET" && path == "/v2/sources/pending" -> {
                    val логин = query["login"]?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("укажите ?login=<учётка специалиста>")
                    val у = mapper.createObjectNode()
                    у.putArray("items").also { а ->
                        Sourcing.records(store, проект).values
                            .filter { it.doc.path("way").asText() == "expert" && it.doc.path("expert").asText() == логин && it.doc.path("confirmed_at").asText("").isBlank() }
                            .forEach { а.add(основание(проект, it)) }
                    }
                    V2Router.Ответ(200, у)
                }
                method == "POST" && path == "/v2/sources" -> {
                    require(кто.isNotBlank()) { "укажите author — кто указывает источник" }
                    V2Router.Ответ(201, основание(проект, указать(проект, тело, кто)))
                }
                method == "POST" && подтвердить.matches(path) -> {
                    require(кто.isNotBlank()) { "укажите author — кто подтверждает" }
                    V2Router.Ответ(200, основание(проект, подтвердитьСлово(проект, подтвердить.matchEntire(path)!!.groupValues[1], кто)))
                }
                else -> null
            }
        } catch (e: IllegalStateException) {
            V2Router.Ответ(409, mapper.createObjectNode().put("error", e.message ?: "в этом состоянии так нельзя"))
        }
    }

    // ---- запись ----

    private fun указать(проект: String, тело: ObjectNode, кто: String): Entity {
        val область = Area.Project(проект)
        val код = тело.path("target").asText("").trim()
        require(код.isNotBlank()) { "укажите target — код записи" }
        val запись = store.byCode(область, код) ?: throw NoSuchElementException("записи «$код» в проекте нет")
        require(запись.kind in Sourcing.KINDS) { "у вида «${название(запись.kind)}» источник значения не ведётся" }
        val путь = тело.path("way").asText("")
        val д = mapper.createObjectNode()
            .put("target", код).put("target_kind", запись.kind).put("target_version", запись.version)
            .put("way", путь).put("author", кто)
        when (путь) {
            "document" -> {
                val материал = тело.path("material").asText("").trim()
                require(материал.isNotBlank()) { "укажите material — материал проекта" }
                require(store.byCode(область, материал)?.kind == "material") { "материала «$материал» в проекте нет" }
                val якорь = тело.path("anchor").asText("").trim()
                require(якорь.isNotBlank()) { "укажите anchor — абзац материала: источник без абзаца не проверить" }
                val блоки = канон(проект, материал) ?: throw IllegalStateException("у материала «$материал» нет канона: дождитесь разбора документа")
                val текст = блоки[якорь] ?: throw IllegalArgumentException("абзаца «$якорь» в материале «$материал» нет")
                val цитата = тело.path("quote").asText("").trim()
                if (цитата.isNotBlank()) {
                    require(сжать(текст).contains(сжать(цитата))) { "цитаты нет в абзаце «$якорь»: источник должен говорить то, что на него ссылается" }
                    д.put("quote", цитата)
                }
                д.put("material", материал).put("anchor", якорь)
            }
            "expert" -> {
                val специалист = тело.path("expert").asText("").trim()
                require(специалист.isNotBlank()) { "укажите expert — чьё это слово" }
                val слово = тело.path("statement").asText("").trim()
                require(слово.length >= 10) { "запишите слово специалиста его формулировкой — хотя бы одной фразой" }
                д.put("expert", специалист).put("statement", слово)
                тело.path("role").asText("").trim().ifBlank { null }?.let { д.put("role", it) }
                // Своё слово специалист подтверждает тем, что сам его записал.
                if (специалист == кто) д.put("confirmed_at", сейчас().toString())
            }
            "assumption" -> {
                val владелец = тело.path("owner").asText("").trim()
                require(владелец.isNotBlank()) { "укажите owner — кто отвечает за допущение" }
                val точка = тело.path("confirm_by").asText("").trim()
                require(точка.isNotBlank()) { "укажите confirm_by — к какой точке допущение подтвердится" }
                require(store.byCode(область, точка)?.kind == "gate") { "точки «$точка» в проекте нет" }
                д.put("owner", владелец).put("confirm_by", точка)
                тело.path("validation").asText("").trim().ifBlank { null }?.let { д.put("validation", it) }
            }
            // Карточка экспертизы foresight (§3.5): основание — запрос и этаж карточки;
            // пока люди не решили, источник весит как допущение.
            "expertise" -> {
                val запрос = тело.path("expertise").asText("").trim()
                require(store.byCode(область, запрос)?.kind == "expertise_request") { "запроса экспертизы «$запрос» в проекте нет" }
                val этаж = тело.path("expertise_status").asText("").trim()
                require(этаж in setOf("screening", "with_experts", "decided")) { "этаж карточки: screening · with_experts · decided" }
                д.put("expertise", запрос).put("expertise_status", этаж)
                тело.path("statement").asText("").trim().ifBlank { null }?.let { д.put("statement", it) }
            }
            else -> throw IllegalArgumentException("укажите way — document (документ), expert (слово специалиста), assumption (допущение) или expertise (экспертиза)")
        }
        val занято = store.list(область, "basis").mapNotNull { Regex("^BS-(\\d+)$").find(it.code)?.groupValues?.get(1)?.toIntOrNull() }
        return store.create(
            "BS-%04d".format((занято.maxOrNull() ?: 0) + 1), "basis", область, null, д,
            Provenance(Channel.MANUAL, кто, source = код),
        )
    }

    private fun подтвердитьСлово(проект: String, код: String, кто: String): Entity {
        val запись = store.byCode(Area.Project(проект), код)?.takeIf { it.kind == "basis" }
            ?: throw NoSuchElementException("источника «$код» в проекте нет")
        check(запись.doc.path("way").asText() == "expert") { "подтверждают только слово специалиста" }
        val специалист = запись.doc.path("expert").asText()
        check(специалист == кто) { "слово подтверждает тот, чьё оно: $специалист" }
        if (запись.doc.path("confirmed_at").asText("").isNotBlank()) return запись
        val д = (запись.doc.deepCopy() as ObjectNode).put("confirmed_at", сейчас().toString())
        return store.update(запись.id, д, Provenance(Channel.MANUAL, кто, source = запись.doc.path("target").asText()))
    }

    // ---- реестр ----

    /** Счёт по состояниям — для замера и шапки реестра. */
    fun counts(проект: String): Map<String, Int> {
        val явные = Sourcing.records(store, проект)
        val счёт = linkedMapOf(
            Sourcing.DOCUMENT to 0, Sourcing.EXPERT to 0, Sourcing.EXPERTISE to 0, Sourcing.EXPERT_PENDING to 0,
            Sourcing.EXPERTISE_PENDING to 0, Sourcing.ASSUMPTION to 0, Sourcing.NONE to 0,
        )
        записи(проект).forEach { з -> Sourcing.state(links, з, явные[з.code]).let { счёт[it] = (счёт[it] ?: 0) + 1 } }
        return счёт
    }

    private fun записи(проект: String): List<Entity> =
        Sourcing.KINDS.flatMap { вид -> store.list(Area.Project(проект), вид) }
            .filter { it.status !in setOf("cancelled", "rejected", "deleted") }

    private fun реестр(проект: String, отбор: String?, вид: String?): ObjectNode {
        val явные = Sourcing.records(store, проект)
        val у = mapper.createObjectNode()
        val счёт = counts(проект)
        у.putObject("counts").also { с -> счёт.forEach { (к, н) -> с.put(к, н) } }
        val всего = счёт.values.sum()
        val без = всего - (счёт[Sourcing.DOCUMENT] ?: 0) - (счёт[Sourcing.EXPERT] ?: 0)
        у.put("total", всего).put("ungrounded", без)
        у.put("words", словаСчёта(счёт))
        // Подписи состояний, материалы и точки — экрану для отбора и формы:
        // своих копий перечней у клиента нет.
        у.putArray("states").also { а -> ПОРЯДОК.forEach { к -> а.addObject().put("key", к).put("title", ИМЕНА.getValue(к)).put("count", счёт[к] ?: 0) } }
        у.putArray("materials").also { а ->
            store.list(Area.Project(проект), "material").sortedBy { it.code }
                .forEach { а.addObject().put("code", it.code).put("title", it.doc.path("title").asText("").ifBlank { it.code }) }
        }
        у.putArray("gates").also { а ->
            store.list(Area.Project(проект), "gate").sortedBy { it.createdAt }
                .forEach { а.addObject().put("key", it.code).put("title", it.doc.path("title").asText("").ifBlank { it.code }) }
        }
        val строки = у.putArray("items")
        записи(проект)
            .filter { вид.isNullOrBlank() || it.kind == вид }
            .map { it to Sourcing.state(links, it, явные[it.code]) }
            .filter { (_, с) -> отбор.isNullOrBlank() || с == отбор }
            .sortedWith(compareBy({ ПОРЯДОК.indexOf(it.second) }, { Sourcing.KINDS.indexOf(it.first.kind) }, { it.first.code }))
            .forEach { (з, с) ->
                val строка = строки.addObject()
                строка.put("code", з.code).put("kind", з.kind).put("kind_title", название(з.kind)).put("name", имя(з))
                строка.put("version", з.version).put("state", с).put("state_title", ИМЕНА.getValue(с))
                val б = явные[з.code]
                строка.put("stale", б != null && !Sourcing.implicit(links, з) && б.doc.path("target_version").asInt() < з.version)
                б?.let { строка.set<JsonNode>("basis", основание(проект, it)) }
                строка.put("words", словаСостояния(с, б, з))
            }
        return у
    }

    private fun основание(проект: String, б: Entity): ObjectNode {
        val у = mapper.createObjectNode().put("code", б.code)
        listOf("target", "target_kind", "way", "material", "anchor", "quote", "expert", "role", "statement", "confirmed_at", "owner", "confirm_by", "validation", "expertise", "expertise_status", "author")
            .forEach { п -> б.doc.path(п).asText("").ifBlank { null }?.let { у.put(п, it) } }
        у.put("target_version", б.doc.path("target_version").asInt())
        у.put("at", б.createdAt.toString())
        у.put("words", словаСостояния(null, б, store.byCode(Area.Project(проект), б.doc.path("target").asText())))
        return у
    }

    private fun словаСостояния(состояние: String?, б: Entity?, з: Entity?): String {
        if (б == null) return if (состояние == Sourcing.DOCUMENT) "из документа: факт или якорь" else "без источника — допущение, не разобрано"
        val д = б.doc
        val основа = when (д.path("way").asText()) {
            "document" -> "документ ${д.path("material").asText()}, абзац ${д.path("anchor").asText()}"
            "expert" -> "слово специалиста ${д.path("expert").asText()}" +
                (if (д.path("confirmed_at").asText("").isBlank()) " — ждёт его подтверждения" else "")
            "expertise" -> "экспертиза ${д.path("expertise").asText()}: " +
                (if (д.path("expertise_status").asText() == "decided") "решено людьми" else "пока оценка агентов — допущение") +
                (д.path("statement").asText("").takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")
            else -> "допущение: отвечает ${д.path("owner").asText()}, подтвердится к ${д.path("confirm_by").asText()}"
        }
        val устарел = з != null && д.path("target_version").asInt() < з.version
        return основа + if (устарел) " · дан к версии ${д.path("target_version").asInt()}, запись с тех пор правили" else ""
    }

    private fun имя(з: Entity): String =
        listOf("name", "title", "statement", "what", "key").firstNotNullOfOrNull { з.doc.path(it).asText("").trim().ifBlank { null } }
            ?.take(120) ?: з.code

    private fun название(вид: String): String = GeneratedKinds.byCode[вид]?.title ?: вид

    companion object {
        /** Сначала то, что требует внимания. */
        val ИМЕНА = mapOf(
            Sourcing.NONE to "не разобрано", Sourcing.EXPERT_PENDING to "ждёт подтверждения специалиста",
            Sourcing.ASSUMPTION to "допущение", Sourcing.EXPERT to "слово специалиста", Sourcing.DOCUMENT to "документ",
            Sourcing.EXPERTISE_PENDING to "экспертиза: оценка агентов", Sourcing.EXPERTISE to "экспертиза, решено людьми",
        )
        val ПОРЯДОК = listOf(
            Sourcing.NONE, Sourcing.EXPERT_PENDING, Sourcing.EXPERTISE_PENDING, Sourcing.ASSUMPTION,
            Sourcing.EXPERT, Sourcing.EXPERTISE, Sourcing.DOCUMENT,
        )

        fun сжать(т: String): String = т.replace(Regex("\\s+"), " ").trim().lowercase()

        fun словаСчёта(с: Map<String, Int>): String {
            val всего = с.values.sum()
            if (всего == 0) return "записей маршрута пока нет"
            val без = (с[Sourcing.NONE] ?: 0) + (с[Sourcing.ASSUMPTION] ?: 0) + (с[Sourcing.EXPERT_PENDING] ?: 0) +
                (с[Sourcing.EXPERTISE_PENDING] ?: 0)
            return "с источником ${всего - без} из $всего" +
                if (без == 0) "" else "; без источника $без: объявлены допущениями ${с[Sourcing.ASSUMPTION] ?: 0}, " +
                    "ждут слова специалиста ${с[Sourcing.EXPERT_PENDING] ?: 0}, " +
                    (if ((с[Sourcing.EXPERTISE_PENDING] ?: 0) > 0) "ждут решения экспертов ${с[Sourcing.EXPERTISE_PENDING]}, " else "") +
                    "не разобраны ${с[Sourcing.NONE] ?: 0}"
        }
    }
}
