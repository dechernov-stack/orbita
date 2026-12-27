// Замер (ЗАДАНИЕ-ЗАМЕР, пункт 8 карты маршрута): два прогона одной миссии —
// нынешним путём и с ведением — и меры цели «ведение до KDP-B».
//
// Время идёт от создания проекта: мера цели — «от создания проекта до пакета
// KDP-B». Перерывы из него вычитаются. Точки берутся из решений точек, а не из
// отметок ведущего: время до точки — то, что записала система. Ведущий
// испытаний ставит только то, чего система знать не может: вопрос «что делать
// дальше?», выход из интерфейса, обращение к разработчику, отказ без причины.
//
// На конце прогона меры снимаются в запись: позднейшие правки проекта их не
// меняют. Клиент ничего не считает — минуты, проценты и слова отдаёт сервер.
package orbita.api.internal

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode
import orbita.api.api.Actor
import orbita.kernel.api.Area
import orbita.kernel.api.Channel
import orbita.kernel.api.Entity
import orbita.kernel.api.EntityStore
import orbita.kernel.api.Provenance
import java.time.Duration
import java.time.OffsetDateTime
import kotlin.math.roundToInt

class TrialRoutes(
    private val store: EntityStore,
    private val mapper: ObjectMapper,
    /** Маршрут до KDP-B: сцены и точки шаблонов фаз по порядку. */
    private val маршрут: () -> Маршрут,
    /** Сцены, у которых есть проверка качества (правила и роли). */
    private val проверяемые: () -> Set<String>,
    /** Пройденные точки проекта: ключ → когда решено (ISO). */
    private val точки: (String) -> Map<String, String>,
    /** Расход живых вызовов: доллары и число вызовов без цены; null — бюджета нет. */
    private val расход: (String) -> Pair<Double, Int>?,
    /** Источники значений: счёт по состояниям (`Sourcing`); null — реестра нет. */
    private val источники: (String) -> Map<String, Int>? = { null },
    private val сейчас: () -> OffsetDateTime = { OffsetDateTime.now() },
) {
    data class Маршрут(val scenes: List<Pair<String, String>>, val gates: List<Pair<String, String>>)

    private val прогон = Regex("/v2/trials/(TR-[0-9]+)")
    private val шаг = Regex("/v2/trials/(TR-[0-9]+)/(mark|pause|resume|finish)")

    fun handle(method: String, path: String, query: Map<String, String>, body: String?, actor: Actor?): V2Router.Ответ? {
        if (!path.startsWith("/v2/trials")) return null
        val проект = query["project"]?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("укажите ?project=<код проекта>")
        val тело = (mapper.readTree(body ?: "{}") as? ObjectNode) ?: mapper.createObjectNode()
        val автор = actor?.name ?: тело.path("author").asText("").trim().ifBlank { query["author"].orEmpty().trim() }
        fun нуженАвтор(что: String) = require(автор.isNotBlank()) { "укажите author — $что" }

        return try {
            when {
                method == "GET" && path == "/v2/trials" -> {
                    val узел = mapper.createObjectNode()
                    val все = прогоны(проект)
                    все.firstOrNull { it.doc.path("stage").asText() != "finished" }?.let { узел.set<JsonNode>("current", вид(проект, it)) }
                        ?: узел.putNull("current")
                    узел.putArray("trials").also { а -> все.forEach { а.add(вид(проект, it)) } }
                    V2Router.Ответ(200, узел)
                }
                method == "GET" && path == "/v2/trials/compare" -> {
                    val другой = query["other"]?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("укажите ?other=<проект второго прогона>")
                    V2Router.Ответ(200, сравнение(проект, другой))
                }
                method == "POST" && path == "/v2/trials" -> {
                    нуженАвтор("кто ведёт испытания")
                    V2Router.Ответ(201, вид(проект, начать(проект, тело, автор)))
                }
                method == "POST" && шаг.matches(path) -> {
                    нуженАвтор("кто ставит отметку")
                    val (код, что) = шаг.matchEntire(path)!!.destructured
                    val запись = найти(проект, код)
                    check(запись.doc.path("stage").asText() != "finished") { "прогон $код завершён: отметки и перерывы в него больше не пишутся" }
                    val д = запись.doc.deepCopy() as ObjectNode
                    when (что) {
                        "mark" -> отметка(д, тело, автор)
                        "pause" -> {
                            check(д.path("stage").asText() == "running") { "прогон уже на перерыве" }
                            массив(д, "pauses").addObject().put("from", сейчас().toString())
                                .also { п -> тело.path("reason").asText("").trim().ifBlank { null }?.let { п.put("reason", it) } }
                            д.put("stage", "paused")
                        }
                        "resume" -> {
                            check(д.path("stage").asText() == "paused") { "прогон не на перерыве" }
                            (массив(д, "pauses").lastOrNull() as? ObjectNode)?.put("to", сейчас().toString())
                            д.put("stage", "running")
                        }
                        else -> {
                            if (д.path("stage").asText() == "paused") (массив(д, "pauses").lastOrNull() as? ObjectNode)?.put("to", сейчас().toString())
                            val конец = сейчас()
                            д.put("stage", "finished").put("finished_at", конец.toString())
                            д.set<JsonNode>("result", снимок(проект, д, конец))
                        }
                    }
                    V2Router.Ответ(200, вид(проект, store.update(запись.id, д, Provenance(Channel.MANUAL, автор))))
                }
                method == "GET" && прогон.matches(path) ->
                    V2Router.Ответ(200, вид(проект, найти(проект, прогон.matchEntire(path)!!.groupValues[1])))
                else -> null
            }
        } catch (e: IllegalStateException) {
            V2Router.Ответ(409, mapper.createObjectNode().put("error", e.message ?: "в этом состоянии так нельзя"))
        }
    }

    // ---- записи ----

    private fun прогоны(проект: String): List<Entity> =
        store.list(Area.Project(проект), "trial").sortedByDescending { it.code }

    private fun найти(проект: String, код: String): Entity =
        store.byCode(Area.Project(проект), код)?.takeIf { it.kind == "trial" }
            ?: throw NoSuchElementException("прогона «$код» в проекте $проект нет")

    private fun начать(проект: String, тело: ObjectNode, автор: String): Entity {
        val область = Area.Project(проект)
        val путь = тело.path("path").asText("")
        require(путь in ПУТИ) { "укажите path — current (нынешний путь) или guided (с ведением)" }
        val миссия = тело.path("mission").asText("").trim()
        require(миссия.isNotBlank()) { "укажите mission — одна миссия в обоих прогонах, иначе время не сравнить" }
        val кто = тело.path("tester").asText("").trim()
        require(кто.isNotBlank()) { "укажите tester — руководителя проекта, который проходит маршрут" }
        val сам = store.byCode(область, проект) ?: throw IllegalArgumentException("проекта $проект нет: замер начинается с созданного проекта")
        прогоны(проект).firstOrNull { it.doc.path("stage").asText() != "finished" }?.let {
            throw IllegalStateException("в проекте уже идёт прогон ${it.code}: завершите его, прежде чем начинать новый")
        }
        val документ = mapper.createObjectNode()
            .put("path", путь).put("mission", миссия).put("tester", кто).put("observer", автор)
            .put("stage", "running")
            // Мера цели — от создания проекта: время до заведения замера тоже работа РП.
            .put("started_at", сам.createdAt.toString())
        документ.putArray("pauses")
        документ.putArray("marks")
        val занято = store.list(область, "trial").mapNotNull { Regex("^TR-(\\d+)$").find(it.code)?.groupValues?.get(1)?.toIntOrNull() }
        return store.create(
            "TR-%04d".format((занято.maxOrNull() ?: 0) + 1), "trial", область, "1", документ, Provenance(Channel.MANUAL, автор),
        )
    }

    private fun отметка(д: ObjectNode, тело: ObjectNode, автор: String) {
        val вид = тело.path("kind").asText("")
        require(вид in ОТМЕТКИ) { "укажите kind — ${ОТМЕТКИ.joinToString(", ")}" }
        val текст = тело.path("text").asText("").trim()
        // Вопрос «что дальше» — уже находка; остальное без слов ничего не скажет разбору.
        require(вид == "question" || текст.length >= 3) { "опишите, что случилось: без слов отметку не разобрать" }
        val у = массив(д, "marks").addObject().put("at", сейчас().toString()).put("kind", вид).put("by", автор)
        тело.path("scene").asText("").trim().ifBlank { null }?.let { у.put("scene", it) }
        текст.ifBlank { null }?.let { у.put("text", it) }
    }

    private fun массив(д: ObjectNode, поле: String): ArrayNode =
        (д.get(поле) as? ArrayNode) ?: д.putArray(поле)

    // ---- меры ----

    /** Минуты работы между началом прогона и моментом: перерывы вычтены. */
    private fun минуты(д: JsonNode, до: OffsetDateTime): Double {
        val начало = OffsetDateTime.parse(д.path("started_at").asText())
        if (!до.isAfter(начало)) return 0.0
        var всего = Duration.between(начало, до).seconds.toDouble()
        д.path("pauses").forEach { п ->
            val с = OffsetDateTime.parse(п.path("from").asText())
            val по = п.path("to").asText("").ifBlank { null }?.let { OffsetDateTime.parse(it) } ?: до
            val а = if (с.isBefore(начало)) начало else с
            val б = if (по.isAfter(до)) до else по
            if (б.isAfter(а)) всего -= Duration.between(а, б).seconds.toDouble()
        }
        return Math.round(всего / 60.0 * 10) / 10.0
    }

    /** Меры на момент: живой прогон считает их сейчас, завершённый — берёт снимок. */
    private fun меры(проект: String, д: JsonNode): ObjectNode {
        if (д.path("result").isObject) return д.path("result") as ObjectNode
        return снимок(проект, д, сейчас())
    }

    private fun снимок(проект: String, д: JsonNode, до: OffsetDateTime): ObjectNode {
        val у = mapper.createObjectNode()
        у.put("active_minutes", минуты(д, до))
        val начало = OffsetDateTime.parse(д.path("started_at").asText())
        val пройдено = точки(проект)
        val в = у.putArray("gates")
        маршрут().gates.forEach { (ключ, имя) ->
            val когда = пройдено[ключ]?.let { runCatching { OffsetDateTime.parse(it) }.getOrNull() } ?: return@forEach
            if (когда.isBefore(начало) || когда.isAfter(до)) return@forEach
            в.addObject().put("gate", ключ).put("title", имя).put("at", когда.toString()).put("minutes", минуты(д, когда))
        }
        val есть = проверяемые()
        у.putArray("unchecked_scenes").also { а -> маршрут().scenes.filter { it.first !in есть }.forEach { а.add(it.first) } }
        расход(проект)?.let { (usd, безЦены) -> у.put("cost_usd", Math.round(usd * 100) / 100.0).put("unpriced", безЦены) }
        источники(проект)?.let { счёт -> у.putObject("sources").also { и -> счёт.forEach { (к, н) -> и.put(к, н) } } }
        return у
    }

    private fun счёт(д: JsonNode, вид: String) = д.path("marks").count { it.path("kind").asText() == вид }

    private fun вид(проект: String, запись: Entity): ObjectNode {
        val д = запись.doc
        val м = меры(проект, д)
        val у = mapper.createObjectNode()
        у.put("code", запись.code).put("project", проект)
        listOf("path", "mission", "tester", "observer", "stage", "started_at").forEach { у.put(it, д.path(it).asText("")) }
        д.path("finished_at").asText("").ifBlank { null }?.let { у.put("finished_at", it) }
        у.put("active_minutes", м.path("active_minutes").asDouble()).put("active_words", время(м.path("active_minutes").asDouble()))
        у.set<JsonNode>("pauses", д.path("pauses").takeIf { it.isArray } ?: mapper.createArrayNode())
        у.set<JsonNode>("marks", д.path("marks").takeIf { it.isArray } ?: mapper.createArrayNode())
        у.putObject("counts").also { с -> ОТМЕТКИ.forEach { с.put(it, счёт(д, it)) } }
        у.putArray("gates").also { а ->
            м.path("gates").forEach { т ->
                а.addObject().put("gate", т.path("gate").asText()).put("title", т.path("title").asText(""))
                    .put("at", т.path("at").asText()).put("minutes", т.path("minutes").asDouble())
                    .put("words", "${т.path("title").asText("").ifBlank { т.path("gate").asText() }} — за ${время(т.path("minutes").asDouble())}")
            }
        }
        val имена = маршрут().scenes.toMap()
        у.putArray("unchecked_scenes").also { а ->
            м.path("unchecked_scenes").forEach { к -> а.addObject().put("scene", к.asText()).put("title", имена[к.asText()] ?: к.asText()) }
        }
        у.set<JsonNode>("measures", строкиМер(д, м))
        у.put(
            "words",
            when (д.path("stage").asText()) {
                "running" -> "замер идёт: ${время(м.path("active_minutes").asDouble())} работы"
                "paused" -> "перерыв: время стоит на ${время(м.path("active_minutes").asDouble())}"
                else -> "прогон завершён: ${время(м.path("active_minutes").asDouble())} работы" +
                    (м.path("gates").lastOrNull()?.let { ", последняя точка — ${it.path("title").asText("").ifBlank { it.path("gate").asText() }}" } ?: ", точек не пройдено")
            },
        )
        return у
    }

    /** Меры цели и ПМИ одной таблицей: что меряли, цель, факт словами, достигнута ли. */
    private fun строкиМер(д: JsonNode, м: JsonNode): ArrayNode {
        val а = mapper.createArrayNode()
        fun строка(ключ: String, имя: String, цель: String, значение: Double?, слова: String, ок: Boolean?) {
            val у = а.addObject().put("key", ключ).put("label", имя).put("target", цель).put("words", слова)
            if (значение == null) у.putNull("value") else у.put("value", значение)
            if (ок == null) у.putNull("ok") else у.put("ok", ок)
        }
        val kdpB = м.path("gates").firstOrNull { it.path("gate").asText() == ПОСЛЕДНЯЯ }
        строка(
            "time", "Время от создания проекта до KDP-B", "меньше, чем нынешним путём",
            kdpB?.path("minutes")?.asDouble(),
            kdpB?.let { время(it.path("minutes").asDouble()) } ?: "KDP-B не пройдена; работы ${время(м.path("active_minutes").asDouble())}",
            null,
        )
        fun ноль(ключ: String, вид: String, имя: String) {
            val н = счёт(д, вид)
            строка(ключ, имя, "0", н.toDouble(), н.toString(), н == 0)
        }
        ноль("questions", "question", "Вопросы «что делать дальше?»")
        val без = м.path("unchecked_scenes").size()
        строка("unchecked", "Шаги без проверки качества", "0", без.toDouble(), "$без из ${маршрут().scenes.size}", без == 0)
        val счёт = м.path("sources")
        if (счёт.isObject) {
            val немые = счёт.path("none").asInt(0)
            val без = немые + счёт.path("assumption").asInt(0) + счёт.path("expert_pending").asInt(0)
            строка(
                "unsourced", "Значения без источника", "видны все: каждое — с источником или объявленным допущением",
                без.toDouble(),
                if (без == 0) "0" else "$без: объявлены допущениями ${счёт.path("assumption").asInt(0)}, " +
                    "ждут слова специалиста ${счёт.path("expert_pending").asInt(0)}, не разобраны $немые",
                немые == 0,
            )
        } else {
            строка("unsourced", "Значения без источника", "видны все: каждое — с источником или объявленным допущением", null, "реестра источников на стенде нет", null)
        }
        if (м.has("cost_usd")) {
            val usd = м.path("cost_usd").asDouble()
            строка(
                "cost", "Стоимость внешних вызовов", "≤ ${деньги(ЛИМИТ)}", usd,
                деньги(usd) + (м.path("unpriced").asInt(0).takeIf { it > 0 }?.let { " · без цены $it" } ?: ""), usd <= ЛИМИТ,
            )
        } else {
            строка("cost", "Стоимость внешних вызовов", "≤ ${деньги(ЛИМИТ)}", null, "бюджета вызовов на стенде нет", null)
        }
        ноль("exits", "exit", "Выходы из интерфейса")
        ноль("help", "help", "Обращения к разработчику")
        ноль("silent", "silent", "Отказы без причины")
        return а
    }

    // ---- сравнение ----

    private fun сравнение(проект: String, другой: String): ObjectNode {
        val а = прогоны(проект).firstOrNull() ?: throw IllegalStateException("в проекте $проект прогона нет")
        val б = прогоны(другой).firstOrNull() ?: throw IllegalStateException("в проекте $другой прогона нет")
        val пути = setOf(а.doc.path("path").asText(), б.doc.path("path").asText())
        check(пути == ПУТИ) { "оба прогона одним путём: сравнивают нынешний путь с ведением" }
        val (нын, вед) = if (а.doc.path("path").asText() == "current") (проект to а) to (другой to б) else (другой to б) to (проект to а)
        val вН = вид(нын.first, нын.second)
        val вВ = вид(вед.first, вед.second)
        val у = mapper.createObjectNode()
        у.set<JsonNode>("current", вН)
        у.set<JsonNode>("guided", вВ)
        val предупреждения = у.putArray("warnings")
        if (вН.path("mission").asText().trim().lowercase() != вВ.path("mission").asText().trim().lowercase()) {
            предупреждения.add("миссии названы по-разному («${вН.path("mission").asText()}» и «${вВ.path("mission").asText()}»): время сравнимо, только если миссия одна")
        }
        listOf(вН, вВ).filter { it.path("stage").asText() != "finished" }.forEach {
            предупреждения.add("прогон ${it.path("code").asText()} ещё не завершён: его меры на сейчас")
        }
        if (вН.path("tester").asText().trim() == вВ.path("tester").asText().trim()) {
            предупреждения.add("оба прогона прошёл один человек: второй прогон быстрее уже потому, что миссия знакома")
        }

        val минН = вН.path("gates").associate { it.path("gate").asText() to it.path("minutes").asDouble() }
        val минВ = вВ.path("gates").associate { it.path("gate").asText() to it.path("minutes").asDouble() }
        val строки = у.putArray("gates")
        маршрут().gates.forEach { (ключ, имя) ->
            val н = минН[ключ]
            val в = минВ[ключ]
            if (н == null && в == null) return@forEach
            строки.addObject().put("gate", ключ).put("title", имя)
                .put("current", н?.let { время(it) } ?: "не пройдена").put("guided", в?.let { время(it) } ?: "не пройдена")
                .put("words", if (н != null && в != null) разница(н, в) else "сравнить нельзя: точку прошёл один прогон")
        }
        у.putArray("measures").also { м ->
            вН.path("measures").forEachIndexed { i, мН ->
                val мВ = вВ.path("measures").get(i)
                м.addObject().put("key", мН.path("key").asText()).put("label", мН.path("label").asText()).put("target", мН.path("target").asText())
                    .put("current", мН.path("words").asText()).put("guided", мВ.path("words").asText())
                    .also { х -> if (мВ.path("ok").isBoolean) х.put("guided_ok", мВ.path("ok").asBoolean()) else х.putNull("guided_ok") }
            }
        }
        val общая = маршрут().gates.map { it.first }.lastOrNull { it in минН && it in минВ }
        у.put(
            "headline",
            общая?.let { к ->
                val имя = маршрут().gates.first { it.first == к }.second
                "до $имя: с ведением ${время(минВ[к]!!)}, нынешним путём ${время(минН[к]!!)} — ${разница(минН[к]!!, минВ[к]!!)}"
            } ?: "общей пройденной точки нет: сравнивать время рано",
        )
        общая?.let { к ->
            val н = минН[к]!!
            if (н > 0) у.put("speedup_percent", ((н - минВ[к]!!) / н * 100).roundToInt()) else у.putNull("speedup_percent")
        } ?: у.putNull("speedup_percent")
        return у
    }

    companion object {
        val ПУТИ = setOf("current", "guided")
        val ОТМЕТКИ = listOf("question", "exit", "help", "silent", "note")
        const val ПОСЛЕДНЯЯ = "KDP-B"
        /** Лимит цели «ведение до KDP-B»: 50 $ на проект. */
        const val ЛИМИТ = 50.0

        fun время(минут: Double): String {
            val м = минут.roundToInt()
            return if (м < 60) "$м мин" else "${м / 60} ч ${"%02d".format(м % 60)} мин"
        }

        fun деньги(x: Double): String = BudgetRoutes.деньги(x)

        /** Нынешний путь против ведения: на сколько процентов быстрее или медленнее. */
        fun разница(нынешний: Double, сВедением: Double): String {
            if (нынешний <= 0.0) return "нынешний путь не занял времени: сравнить нельзя"
            val п = ((нынешний - сВедением) / нынешний * 100).roundToInt()
            return when {
                п > 0 -> "с ведением быстрее на $п %"
                п < 0 -> "с ведением медленнее на ${-п} %"
                else -> "одинаково"
            }
        }
    }
}
