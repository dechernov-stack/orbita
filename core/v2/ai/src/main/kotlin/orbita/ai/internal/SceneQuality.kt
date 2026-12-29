// Проверка качества шага (ЦЕЛЬ-ВЕДЕНИЕ-ЗА-РУКУ, п. 4; КАРТА-МАРШРУТА, пункт 4
// порядка работ; ЗАДАНИЕ-ПРОВЕРКА-КАЧЕСТВА-ШАГА).
//
// Ворота сцены считают наличие: «не меньше трёх сторон». Проверка отвечает
// на другой вопрос — хорошо ли то, что есть, — за руководителя проекта, кто
// бы ни сделал работу: он сам, специалист или ИИ. Две части с одним
// контрактом находки:
//
//   • правила сцены — без модели, мгновенно и бесплатно: полнота (нет
//     заказчика, показатель без единицы), основания (значение без источника —
//     допущение), противоречия (цель позже горизонта замысла);
//   • роли-линзы — один живой вызов на сцену (метод foresight: у каждой роли
//     своя линза, они ищут пробелы и другие точки зрения). Вызов идёт через
//     службу вызовов: бюджет, журнал и кэш — то же содержимое повторно не
//     оплачивается.
//
// Вердикт: «доработать», если есть хоть одна держащая находка. Держать может
// правило; линза держит только противоречием — мнение роли остаётся советом.
// Ожидания сцен и линзы — данные `quality.json`.
package orbita.ai.internal

import orbita.kernel.api.сокращённо
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import orbita.ai.api.AiService
import orbita.ai.api.Quality
import orbita.ai.api.QualityFinding
import orbita.ai.api.QualityView
import orbita.ai.api.Sourcing
import orbita.kernel.api.Area
import orbita.kernel.api.Channel
import orbita.kernel.api.Entity
import orbita.kernel.api.EntityStore
import orbita.kernel.api.Fingerprints
import orbita.kernel.api.LinkRegistry
import orbita.kernel.api.Provenance
import java.time.LocalDate
import java.time.OffsetDateTime

class SceneQuality(
    private val store: EntityStore,
    private val links: LinkRegistry?,
    private val service: AiService?,
    private val mapper: ObjectMapper = ObjectMapper(),
    private val today: () -> LocalDate = { LocalDate.now() },
    private val данные: JsonNode = читатьДанные(mapper),
) : Quality {

    companion object {
        const val KIND = "quality_lens"
        const val ПОТОЛОК_ОТВЕТА = 4000
        private val ГОД = Regex("""\b(20\d{2}|21\d{2})\b""")

        fun читатьДанные(mapper: ObjectMapper): JsonNode =
            SceneQuality::class.java.getResourceAsStream("/orbita/ai/quality.json")?.use { mapper.readTree(it) }
                ?: error("quality.json resource is missing")

        private val РОЛИ = mapOf(
            "customer" to "заказчик", "regulator" to "регулятор", "operator" to "оператор",
            "consumer" to "потребитель", "supplier" to "поставщик", "partner" to "партнёр", "established" to "учреждаемый",
        )
    }

    override fun scenes(): List<String> = данные.path("scenes").fieldNames().asSequence().toList()

    // ——— правила ———————————————————————————————————————————————————————

    override fun rules(project: String, scene: String): List<QualityFinding> = when (scene) {
        "2" -> замысел(project)
        "3" -> стороны(project)
        "4" -> цели(project)
        else -> emptyList()
    }

    private fun живые(project: String, kind: String): List<Entity> =
        store.list(Area.Project(project), kind).filter { it.status != "cancelled" }.sortedBy { it.code }

    private fun принятыйЗамысел(project: String): Entity? =
        живые(project, "intent").lastOrNull { it.status == "accepted" || it.doc.path("accepted_by").asText("").isNotBlank() }

    private fun замысел(project: String): List<QualityFinding> {
        val з = принятыйЗамысел(project) ?: return emptyList()
        val итог = mutableListOf<QualityFinding>()
        val поля = mapOf("for_whom" to "для кого", "what" to "что делает", "where" to "где", "horizon" to "горизонт")
        поля.forEach { (поле, слово) ->
            if (з.doc.path(поле).asText("").trim().length < 3) {
                итог += находка("completeness", "blocking", "в замысле пусто поле «$слово»", з.code)
            }
        }
        if (з.doc.path("horizon").asText("").isNotBlank() && ГОД.find(з.doc.path("horizon").asText("")) == null) {
            итог += находка("completeness", "blocking", "горизонт замысла не назван годом: цели и требования выводят срок из него", з.code)
        }
        if (!естьОснование(з)) {
            итог += находка("basis", "advice", "замысел не ссылается на документ: это допущение руководителя, а не факт", з.code)
        }
        return итог
    }

    private fun стороны(project: String): List<QualityFinding> {
        val стороны = живые(project, "stakeholder")
        if (стороны.isEmpty()) return emptyList()
        val сцена = данные.path("scenes").path("3")
        val роли = стороны.map { it.doc.path("role").asText("") }.toSet()
        val итог = mutableListOf<QualityFinding>()
        сцена.path("required_roles").map { it.asText() }.filter { it !in роли }.forEach { р ->
            итог += находка("completeness", "blocking", "среди сторон нет роли «${РОЛИ[р] ?: р}»: требования некому заказать")
        }
        val ожидаемые = сцена.path("expected_roles").map { it.asText() }.filter { it !in роли }
        if (ожидаемые.isNotEmpty()) {
            итог += находка(
                "completeness", "advice",
                "у миссий этого класса обычно есть ещё: " + ожидаемые.joinToString(", ") { РОЛИ[it] ?: it } +
                    " — проверьте, не забыты ли они",
            )
        }
        стороны.filter { it.doc.path("interest").size() == 0 }.takeIf { it.isNotEmpty() }?.let { без ->
            итог += находка("completeness", "advice", "у сторон не записан интерес: " + имена(без), без.first().code)
        }
        val нужды = живые(project, "need")
        (стороны + нужды).filter { !естьОснование(it) }.takeIf { it.isNotEmpty() }?.let { без ->
            итог += находка("basis", "advice", "без источника (допущения): " + имена(без), без.first().code)
        }
        return итог
    }

    private fun цели(project: String): List<QualityFinding> {
        val цели = живые(project, "goal")
        if (цели.isEmpty()) return emptyList()
        val итог = mutableListOf<QualityFinding>()
        val горизонт = принятыйЗамысел(project)?.doc?.path("horizon")?.asText("")?.let { ГОД.find(it)?.value?.toIntOrNull() }
        val год = today().year
        цели.forEach { ц ->
            val мера = ц.doc.path("measure")
            val число = мера.path("value").isNumber || мера.path("min").isNumber || мера.path("max").isNumber
            if (!число || мера.path("unit").asText("").isBlank()) {
                итог += находка("completeness", "blocking", "у цели «${имя(ц)}» показатель без числа или единицы: проверить её нечем", ц.code)
            }
            val срок = ц.doc.path("year").takeIf { it.isNumber }?.asInt()
            if (срок != null && срок < год) {
                итог += находка("contradiction", "blocking", "срок цели «${имя(ц)}» — $срок, он уже прошёл", ц.code)
            }
            if (срок != null && горизонт != null && срок > горизонт) {
                итог += находка("contradiction", "advice", "цель «${имя(ц)}» к $срок — позже горизонта замысла ($горизонт)", ц.code)
            }
        }
        цели.filter { !естьОснование(it) }.takeIf { it.isNotEmpty() }?.let { без ->
            итог += находка("basis", "advice", "цели без источника (допущения): " + имена(без), без.first().code)
        }
        return итог
    }

    /**
     * Источник есть: то же правило, что у реестра источников и замера
     * (`Sourcing`) — связь с фактом, якорь документа, факт у интереса стороны,
     * абзац материала или подтверждённое слово специалиста. Объявленное
     * допущение основанием не считается: оно честно, но не факт.
     */
    private fun естьОснование(с: Entity): Boolean {
        val проект = (с.area as? Area.Project)?.id ?: return Sourcing.implicit(links, с)
        return Sourcing.grounded(Sourcing.state(links, с, Sourcing.records(store, проект)[с.code]))
    }

    private fun имя(с: Entity): String =
        с.doc.path("name").asText("").ifBlank { с.doc.path("statement").asText("").сокращённо() }.ifBlank { с.code }

    private fun имена(список: List<Entity>): String =
        список.take(5).joinToString(", ") { "«${имя(it)}»" } + if (список.size > 5) " и ещё ${список.size - 5}" else ""

    private fun находка(вид: String, тяжесть: String, текст: String, цель: String? = null) =
        QualityFinding(вид, тяжесть, текст, "rules", цель)

    // ——— вердикт ——————————————————————————————————————————————————————

    override fun view(project: String, scene: String): QualityView {
        val правила = rules(project, scene)
        val содержимое = содержимое(project, scene)
        val последний = store.list(Area.Project(project), "quality_check")
            .filter { it.doc.path("scene").asText("") == scene }.maxByOrNull { it.code }
        val линзы = последний?.doc?.path("findings")?.filter { it.path("source").asText() == "lens" }?.map { н ->
            QualityFinding(
                н.path("kind").asText(), н.path("severity").asText(), н.path("text").asText(), "lens",
                н.path("target").asText("").ifBlank { null }, н.path("lens").asText("").ifBlank { null },
                н.path("question").asText("").ifBlank { null },
            )
        }.orEmpty()
        val устарел = последний != null && последний.doc.path("content_fingerprint").asText("") != отпечаток(содержимое)
        val все = правила + if (устарел) emptyList() else линзы
        return QualityView(
            scene = scene,
            verdict = when {
                содержимое.isEmpty() -> "none"
                все.any { it.severity == "blocking" } -> "rework"
                else -> "enough"
            },
            findings = все,
            lensCheck = последний?.code,
            lensAt = последний?.doc?.path("checked_at")?.asText(""),
            lensStale = устарел,
            lenses = линзыСцены(scene).map { it.second },
        )
    }

    // ——— роли-линзы ———————————————————————————————————————————————————

    override fun runLenses(project: String, scene: String, by: String): QualityView {
        val служба = service ?: throw IllegalStateException("живая модель не подключена: роли запускать нечем — проверьте ORBITA_AI_KEY")
        val содержимое = содержимое(project, scene)
        require(содержимое.isNotEmpty()) { "в сцене $scene ещё нечего проверять" }
        val промпт = промпт(project, scene, содержимое)
        val ответ = служба.ask(project, KIND, промпт, maxTokens = ПОТОЛОК_ОТВЕТА, schema = схема())
        val известные = линзыСцены(scene).map { it.first }.toSet()
        val находки = runCatching { mapper.readTree(ответ.text) }.getOrNull()?.path("findings")?.mapNotNull { н ->
            val текст = н.path("text").asText("").trim()
            if (текст.isBlank()) return@mapNotNull null
            val вид = н.path("kind").asText("other_view").takeIf { it in setOf("completeness", "basis", "contradiction", "other_view", "maturity") } ?: "other_view"
            // Мнение роли остаётся советом; держит только противоречие.
            val тяжесть = if (вид == "contradiction" && н.path("severity").asText() == "blocking") "blocking" else "advice"
            QualityFinding(
                вид, тяжесть, текст, "lens",
                н.path("target").asText("").ifBlank { null },
                н.path("lens").asText("").takeIf { it in известные },
                н.path("question").asText("").ifBlank { null },
            )
        } ?: throw IllegalStateException("роли ответили не по схеме: проверка не записана")

        val правила = rules(project, scene)
        val документ = mapper.createObjectNode()
        документ.put("scene", scene)
        документ.put("verdict", if ((правила + находки).any { it.severity == "blocking" }) "rework" else "enough")
        val массив = документ.putArray("findings")
        (правила + находки).forEach { н ->
            val у = массив.addObject().put("kind", н.kind).put("severity", н.severity).put("text", н.text).put("source", н.source)
            н.target?.let { у.put("target", it) }
            н.lens?.let { у.put("lens", it) }
            н.question?.let { у.put("question", it) }
        }
        документ.put("content_fingerprint", отпечаток(содержимое))
        документ.put("ai_call", "fp:" + Fingerprints.prompt(промпт))
        документ.put("checked_by", by)
        документ.put("checked_at", OffsetDateTime.now().toString())
        val область = Area.Project(project)
        val занято = store.list(область, "quality_check").mapNotNull { Regex("^QC-(\\d+)$").find(it.code)?.groupValues?.get(1)?.toIntOrNull() }
        store.create(
            "QC-%04d".format((занято.maxOrNull() ?: 0) + 1), "quality_check", область, scene,
            документ, Provenance(Channel.SERVICE, by, fingerprint = Fingerprints.prompt(промпт)),
        )
        return view(project, scene)
    }

    private fun линзыСцены(scene: String): List<Pair<String, String>> =
        данные.path("scenes").path(scene).path("lenses").map { it.asText() }.map { к ->
            к to данные.path("lenses").path(к).path("name").asText(к)
        }

    /** Содержимое сцены — сущности её видов; по нему отпечаток и промпт. */
    private fun содержимое(project: String, scene: String): List<Entity> {
        val виды = данные.path("scenes").path(scene).path("kinds").map { it.asText() }
        return виды.flatMap { вид ->
            if (вид == "intent") listOfNotNull(принятыйЗамысел(project)) else живые(project, вид)
        }
    }

    private fun отпечаток(содержимое: List<Entity>): String =
        Fingerprints.prompt(содержимое.joinToString("|") { "${it.code}:${it.version}" })

    private fun промпт(project: String, scene: String, содержимое: List<Entity>): String {
        val з = принятыйЗамысел(project)
        val ограничения = живые(project, "constraint").joinToString("\n") {
            "- ${it.doc.path("code").asText(it.code)}: ${it.doc.path("statement").asText("")}"
        }.ifBlank { "- (не заведены)" }
        val линзы = линзыСцены(scene).joinToString("\n") { (к, имя) ->
            "- $к — $имя: ${данные.path("lenses").path(к).path("lens").asText("")}"
        }
        val записи = содержимое.joinToString("\n") { с ->
            val д = с.doc.deepCopy<com.fasterxml.jackson.databind.node.ObjectNode>()
            listOf("anchors", "accepted_by", "accepted_at").forEach { д.remove(it) }
            "- ${с.code} (${с.kind}): ${mapper.writeValueAsString(д)}"
        }
        return """
Ты — группа экспертов по космическим проектам, у каждого своя линза. Проверь результат шага проекта
и найди, чего не хватает, где другая точка зрения и где противоречие. Ты не переписываешь работу и
не придумываешь факты: каждая находка — о том, что есть или чего нет в записях ниже.

Замысел проекта: для кого — ${з?.doc?.path("for_whom")?.asText("") ?: "—"}; что делает — ${з?.doc?.path("what")?.asText("") ?: "—"};
где — ${з?.doc?.path("where")?.asText("") ?: "—"}; горизонт — ${з?.doc?.path("horizon")?.asText("") ?: "—"}.

Ограничения проекта (рамки, которые нарушать нельзя):
$ограничения

Шаг: сцена $scene. Записи шага:
$записи

Роли и их линзы:
$линзы

Правила ответа:
- каждая роль — не больше трёх находок, только существенные; нечего сказать — молчит;
- kind: completeness (чего не хватает), other_view (иная точка зрения), contradiction (противоречит
  ограничению, замыслу или другой записи), maturity (зависит от незрелой технологии), basis (утверждение
  без опоры);
- severity blocking — только для contradiction, которое делает шаг неверным; остальное — advice;
- target — код записи, о которой находка, если она об одной записи;
- question — вопрос для исследования, если находку закрывает поиск фактов, а не решение руководителя;
- пиши по-русски, коротко, без общих слов.
""".trimIndent()
    }

    private fun схема(): JsonNode = mapper.readTree(
        """
        {"type":"object","required":["findings"],"properties":{"findings":{"type":"array","items":{
          "type":"object","required":["lens","kind","severity","text"],"properties":{
            "lens":{"type":"string"},
            "kind":{"type":"string","enum":["completeness","basis","contradiction","other_view","maturity"]},
            "severity":{"type":"string","enum":["blocking","advice"]},
            "text":{"type":"string"},
            "target":{"type":"string"},
            "question":{"type":"string"}}}}}}
        """.trimIndent(),
    )
}
