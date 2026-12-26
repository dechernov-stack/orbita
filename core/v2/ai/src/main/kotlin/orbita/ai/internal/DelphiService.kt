// Оценки Delphi (КАРТА-МАРШРУТА, пункт 7; ЗАДАНИЕ-ДИСПУТ-И-DELPHI).
//
// TRL узла, вероятность риска 1–5, ROM стоимости — числа, которые РП
// получает от специалистов и которые одному человеку назначать рискованно.
// Метод Delphi: анонимные оценки раундами.
//
//   • в открытом раунде оценки других не видны — только счёт: никто не
//     подстраивается под первое названное число;
//   • после закрытия раунда — медиана, межквартильный разброс и доводы без
//     имён; участники видят их и оценивают снова;
//   • сошлось (разброс ≤ 1 балла на шкалах TRL и 1–5, ≤ 20 % медианы на
//     числе) или прошло три раунда — итог: медиана последнего раунда;
//   • роли ИИ могут оценить в том же раунде — одним живым вызовом через
//     службу вызовов; их оценки помечены «ИИ» и считаются наравне.
//
// Итог переносит в поле записи руководитель — новой версией записи.
package orbita.ai.internal

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode
import orbita.ai.api.AiService
import orbita.ai.api.Delphi
import orbita.ai.api.DelphiRound
import orbita.ai.api.DelphiView
import orbita.kernel.api.Area
import orbita.kernel.api.Channel
import orbita.kernel.api.Entity
import orbita.kernel.api.EntityStore
import orbita.kernel.api.Provenance
import java.time.OffsetDateTime

class DelphiService(
    private val store: EntityStore,
    private val service: AiService?,
    private val mapper: ObjectMapper = ObjectMapper(),
    private val данные: JsonNode = SceneQuality.читатьДанные(mapper),
) : Delphi {

    companion object {
        const val KIND = "delphi_lenses"
        const val ПОТОЛОК_ОТВЕТА = 3000
        const val МИНИМУМ = 3
        const val РАУНДОВ = 3
        val ШКАЛЫ = setOf("trl", "score5", "number")

        /** Квантиль с линейной интерполяцией (тот же способ, что у numpy по умолчанию). */
        internal fun квантиль(отсортированные: List<Double>, p: Double): Double {
            if (отсортированные.size == 1) return отсортированные[0]
            val h = (отсортированные.size - 1) * p
            val низ = kotlin.math.floor(h).toInt()
            val верх = kotlin.math.ceil(h).toInt()
            return отсортированные[низ] + (h - низ) * (отсортированные[верх] - отсортированные[низ])
        }

        internal fun сошлось(шкала: String, медиана: Double, q1: Double, q3: Double): Boolean = when (шкала) {
            "number" -> (q3 - q1) <= 0.2 * kotlin.math.abs(медиана) || q3 == q1
            else -> (q3 - q1) <= 1.0
        }
    }

    override fun open(project: String, question: String, scale: String, unit: String?, target: String?, field: String?, author: String): DelphiView {
        require(question.isNotBlank()) { "назовите, что оцениваем" }
        require(scale in ШКАЛЫ) { "шкала — одна из: trl (1–9), score5 (1–5), number (число с единицей)" }
        require(author.isNotBlank()) { "укажите author — кто заводит оценку" }
        if (scale == "number") require(!unit.isNullOrBlank()) { "у числа нужна единица: «млн руб», «кг», «мес»" }
        val область = Area.Project(project)
        target?.takeIf { it.isNotBlank() }?.let { код ->
            require(store.byCode(область, код) != null) { "записи «$код» нет в проекте: итог ложится в поле существующей записи" }
            require(!field.isNullOrBlank()) { "назовите поле записи $код, куда ляжет итог" }
        }
        val документ = mapper.createObjectNode()
        документ.put("question", question.trim()).put("scale", scale).put("stage", "open").put("author", author)
        unit?.takeIf { it.isNotBlank() }?.let { документ.put("unit", it.trim()) }
        target?.takeIf { it.isNotBlank() }?.let { документ.put("target", it.trim()) }
        field?.takeIf { it.isNotBlank() && !target.isNullOrBlank() }?.let { документ.put("field", it.trim()) }
        документ.putArray("rounds").addObject().put("n", 1).putArray("estimates")
        val занято = store.list(область, "delphi").mapNotNull { Regex("^DL-(\\d+)$").find(it.code)?.groupValues?.get(1)?.toIntOrNull() }
        val запись = store.create(
            "DL-%04d".format((занято.maxOrNull() ?: 0) + 1), "delphi", область, null, документ, Provenance(Channel.MANUAL, author),
        )
        return вид(запись, author)
    }

    private fun проверитьЗначение(шкала: String, значение: Double) {
        require(значение.isFinite()) { "оценка — число" }
        when (шкала) {
            "trl" -> require(значение in 1.0..9.0 && значение % 1.0 == 0.0) { "TRL — целое от 1 до 9" }
            "score5" -> require(значение in 1.0..5.0 && значение % 1.0 == 0.0) { "балл — целое от 1 до 5" }
        }
    }

    private fun текущийРаунд(д: ObjectNode): ObjectNode = (д.path("rounds") as ArrayNode).last() as ObjectNode

    private fun положить(д: ObjectNode, участник: String, ии: Boolean, значение: Double, довод: String?) {
        val оценки = текущийРаунд(д).get("estimates") as ArrayNode
        val i = оценки.indexOfFirst { it.path("participant").asText() == участник }
        val о = mapper.createObjectNode().put("participant", участник).put("ai", ии).put("value", значение)
        довод?.trim()?.takeIf { it.isNotBlank() }?.let { о.put("comment", it) }
        if (i >= 0) оценки.set(i, о) else оценки.add(о)
    }

    override fun estimate(project: String, code: String, participant: String, value: Double, comment: String?): DelphiView {
        require(participant.isNotBlank()) { "оценку даёт человек: укажите author" }
        val запись = запись(project, code)
        открыт(запись)
        проверитьЗначение(запись.doc.path("scale").asText(), value)
        val д = запись.doc.deepCopy<ObjectNode>()
        положить(д, participant, false, value, comment)
        return вид(store.update(запись.id, д, Provenance(Channel.MANUAL, participant)), participant)
    }

    override fun lenses(project: String, code: String, author: String): DelphiView {
        val служба = service ?: throw IllegalStateException("живая модель не подключена: роли оценивать некому — проверьте ORBITA_AI_KEY")
        val запись = запись(project, code)
        открыт(запись)
        val шкала = запись.doc.path("scale").asText()
        val роли = данные.path("delphi").map { it.asText() }
        val промпт = промпт(project, запись, роли)
        val ответ = служба.ask(project, KIND, промпт, maxTokens = ПОТОЛОК_ОТВЕТА, schema = схема())
        val д = запись.doc.deepCopy<ObjectNode>()
        var принято = 0
        runCatching { mapper.readTree(ответ.text) }.getOrNull()?.path("estimates")?.forEach { о ->
            val роль = о.path("role").asText("")
            if (роль !in роли || !о.path("value").isNumber) return@forEach
            val значение = о.path("value").asDouble()
            if (runCatching { проверитьЗначение(шкала, значение) }.isFailure) return@forEach
            положить(д, "ИИ: " + данные.path("lenses").path(роль).path("name").asText(роль), true, значение, о.path("comment").asText(""))
            принято += 1
        }
        if (принято == 0) throw IllegalStateException("роли ответили не по схеме: оценок нет")
        return вид(store.update(запись.id, д, Provenance(Channel.SERVICE, author)), author)
    }

    override fun close(project: String, code: String, author: String): DelphiView {
        val запись = запись(project, code)
        открыт(запись)
        val д = запись.doc.deepCopy<ObjectNode>()
        val раунд = текущийРаунд(д)
        val значения = раунд.path("estimates").map { it.path("value").asDouble() }.sorted()
        require(значения.size >= МИНИМУМ) { "оценок ${значения.size}: раунд закрывается с $МИНИМУМ и больше" }
        val медиана = квантиль(значения, 0.5)
        val q1 = квантиль(значения, 0.25)
        val q3 = квантиль(значения, 0.75)
        раунд.put("median", медиана).put("q1", q1).put("q3", q3).put("closed_at", OffsetDateTime.now().toString())
        val n = раунд.path("n").asInt()
        if (сошлось(д.path("scale").asText(), медиана, q1, q3) || n >= РАУНДОВ) {
            д.put("stage", "closed").put("result", медиана)
        } else {
            (д.path("rounds") as ArrayNode).addObject().put("n", n + 1).putArray("estimates")
        }
        return вид(store.update(запись.id, д, Provenance(Channel.MANUAL, author)), author)
    }

    override fun apply(project: String, code: String, author: String): DelphiView {
        val запись = запись(project, code)
        val д = запись.doc
        if (д.path("stage").asText() != "closed") throw IllegalStateException("оценка $code ещё не сошлась: переносить нечего")
        val цель = д.path("target").asText("")
        val поле = д.path("field").asText("")
        if (цель.isBlank() || поле.isBlank()) throw IllegalStateException("у оценки $code не названы запись и поле: итог остаётся в оценке")
        if (д.path("applied").asBoolean(false)) throw IllegalStateException("итог оценки $code уже перенесён")
        val область = Area.Project(project)
        val сущность = store.byCode(область, цель) ?: throw IllegalArgumentException("записи «$цель» нет в проекте")
        val итог = д.path("result").asDouble()
        val новая = сущность.doc.deepCopy<ObjectNode>()
        val было = новая.path(поле)
        when {
            // Мера: значение и единица оценки.
            было.isObject && было.has("value") -> (было as ObjectNode).put("value", итог)
                .also { м -> д.path("unit").asText("").takeIf { it.isNotBlank() }?.let { м.put("unit", it) } }
            д.path("scale").asText() != "number" -> новая.put(поле, Math.round(итог).toInt())
            else -> новая.put(поле, итог)
        }
        store.update(сущность.id, новая, Provenance(Channel.MANUAL, author, source = code))
        val дн = д.deepCopy<ObjectNode>().put("applied", true)
        return вид(store.update(запись.id, дн, Provenance(Channel.MANUAL, author)), author)
    }

    private fun промпт(project: String, запись: Entity, роли: List<String>): String {
        val д = запись.doc
        val цель = д.path("target").asText("").takeIf { it.isNotBlank() }?.let { store.byCode(Area.Project(project), it) }
        val шкала = when (д.path("scale").asText()) {
            "trl" -> "TRL — целое от 1 до 9"
            "score5" -> "балл — целое от 1 (очень мало) до 5 (очень много)"
            else -> "число в единицах «${д.path("unit").asText("")}»"
        }
        val прошлые = д.path("rounds").filter { it.has("median") }.joinToString("\n") { р ->
            "- раунд ${р.path("n").asInt()}: медиана ${р.path("median").asDouble()}, разброс ${р.path("q1").asDouble()}–${р.path("q3").asDouble()}; доводы: " +
                р.path("estimates").mapNotNull { it.path("comment").asText("").ifBlank { null } }.joinToString(" | ")
        }
        return """
Ты — группа экспертов космического проекта, у каждого своя линза. Это оценка методом Delphi: каждая роль
даёт СВОЮ оценку независимо от других и коротко объясняет её. Не придумывай фактов; если данных мало —
скажи это в доводе и оцени осторожно.

Что оцениваем: ${д.path("question").asText("")}
Шкала: $шкала
${цель?.let { "Запись ${it.code} (${it.kind}): ${mapper.writeValueAsString(it.doc)}" } ?: ""}
${if (прошлые.isNotBlank()) "Итоги прошлых раундов (без имён):\n$прошлые" else ""}

Роли и их линзы:
${роли.joinToString("\n") { "- $it — ${данные.path("lenses").path(it).path("name").asText(it)}: ${данные.path("lenses").path(it).path("lens").asText("")}" }}

Ответ: оценка каждой роли (role — ключ роли, value — по шкале, comment — довод одной-двумя фразами по-русски).
""".trimIndent()
    }

    private fun схема(): JsonNode = mapper.readTree(
        """
        {"type":"object","required":["estimates"],"properties":{"estimates":{"type":"array","items":{
          "type":"object","required":["role","value","comment"],"properties":{
            "role":{"type":"string"},"value":{"type":"number"},"comment":{"type":"string"}}}}}}
        """.trimIndent(),
    )

    private fun открыт(запись: Entity) {
        if (запись.doc.path("stage").asText() != "open") throw IllegalStateException("оценка ${запись.code} уже сошлась: раунды закрыты")
    }

    private fun запись(project: String, code: String): Entity =
        store.byCode(Area.Project(project), code)?.takeIf { it.kind == "delphi" }
            ?: throw IllegalArgumentException("оценки «$code» нет в проекте")

    override fun list(project: String, viewer: String): List<DelphiView> =
        store.list(Area.Project(project), "delphi").filter { it.status != "cancelled" }.sortedByDescending { it.code }.map { вид(it, viewer) }

    override fun view(project: String, code: String, viewer: String): DelphiView = вид(запись(project, code), viewer)

    private fun вид(з: Entity, смотрящий: String): DelphiView {
        val д = з.doc
        val стадия = д.path("stage").asText("open")
        val раунды = д.path("rounds").map { р ->
            val оценки = р.path("estimates").toList()
            val закрыт = р.has("median")
            DelphiRound(
                n = р.path("n").asInt(),
                count = оценки.size,
                aiCount = оценки.count { it.path("ai").asBoolean(false) },
                closed = закрыт,
                median = if (закрыт) р.path("median").asDouble() else null,
                q1 = if (закрыт) р.path("q1").asDouble() else null,
                q3 = if (закрыт) р.path("q3").asDouble() else null,
                // Без имён: значения по возрастанию, доводы — по алфавиту.
                values = if (закрыт) оценки.map { it.path("value").asDouble() }.sorted() else emptyList(),
                comments = if (закрыт) оценки.mapNotNull { it.path("comment").asText("").ifBlank { null } }.sorted() else emptyList(),
            )
        }
        val текущий = раунды.lastOrNull()
        val мой = if (стадия == "open") {
            д.path("rounds").lastOrNull()?.path("estimates")?.firstOrNull { it.path("participant").asText() == смотрящий }?.path("value")?.asDouble()
        } else null
        val итог = д.path("result").takeIf { it.isNumber }?.asDouble()
        val цель = д.path("target").asText("").ifBlank { null }
        val поле = д.path("field").asText("").ifBlank { null }
        val применён = д.path("applied").asBoolean(false)
        val дальше = when {
            стадия == "closed" && цель != null && !применён -> "сошлось: итог ${число(итог)} — перенесите его в поле «$поле» записи $цель"
            стадия == "closed" -> "сошлось: итог ${число(итог)}" + (if (применён) ", перенесён в $цель" else "")
            текущий == null -> ""
            текущий.count < МИНИМУМ -> "раунд ${текущий.n}: оценок ${текущий.count} из $МИНИМУМ — поручите оценку специалистам (каждый видит только свой ответ) или спросите роли ИИ"
            else -> "раунд ${текущий.n}: оценок ${текущий.count} — можно закрыть раунд: сервер посчитает медиану и разброс"
        }
        return DelphiView(
            code = з.code,
            question = д.path("question").asText(""),
            scale = д.path("scale").asText(""),
            unit = д.path("unit").asText("").ifBlank { null },
            target = цель,
            field = поле,
            stage = стадия,
            rounds = раунды,
            result = итог,
            applied = применён,
            mine = мой,
            next = дальше,
        )
    }

    private fun число(x: Double?): String = when {
        x == null -> "—"
        x % 1.0 == 0.0 -> x.toLong().toString()
        else -> "%.2f".format(java.util.Locale.ROOT, x).trimEnd('0').trimEnd('.')
    }
}
