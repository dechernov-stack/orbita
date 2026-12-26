// Диспут на решениях (КАРТА-МАРШРУТА, пункт 7; ЗАДАНИЕ-ДИСПУТ-И-DELPHI).
//
// Решение на шагах 7, A4–A6 было записью с обоснованием, которое человек
// пишет сам. Диспут — метод живого диспута foresight без комнаты, за
// несколько минут:
//
//   1. позиции: роли-линзы (данные `quality.json`) выбирают вариант и ставят
//      уверенность 0–100 на одной шкале — один живой вызов;
//   2. ведущий без модели: слово двум самым далёким ставкам — уверенным
//      сторонникам разных вариантов; если все за один вариант, критик берёт
//      другую сторону (согласие без возражения — не проверка);
//   3. возражения и сводка секретаря — второй вызов, по возможности моделью
//      другой компании: рекомендация, особое мнение, будущие сигналы (что
//      изменит решение) и причины отклонить остальные варианты;
//   4. руководитель отвечает «да» или «нет, потому что…». У выбора базового
//      варианта ответ заводит базовую концепцию с отклонёнными и причинами —
//      ворота сцены 7 и A6 читают её как обычно.
//
// Оба вызова — через службу вызовов: бюджет, журнал со стоимостью и кэш.
package orbita.ai.internal

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import orbita.ai.api.AiService
import orbita.ai.api.DisputeOption
import orbita.ai.api.DisputePosition
import orbita.ai.api.DisputeView
import orbita.ai.api.Disputes
import orbita.kernel.api.Area
import orbita.kernel.api.Channel
import orbita.kernel.api.Entity
import orbita.kernel.api.EntityStore
import orbita.kernel.api.Provenance
import java.time.OffsetDateTime

class DisputeService(
    private val store: EntityStore,
    private val service: AiService?,
    /** Модели исследования стенда: сводку по возможности пишет другая компания. */
    private val models: List<String> = emptyList(),
    private val mapper: ObjectMapper = ObjectMapper(),
    private val данные: JsonNode = SceneQuality.читатьДанные(mapper),
) : Disputes {

    companion object {
        const val KIND_POSITIONS = "dispute_positions"
        const val KIND_SYNTHESIS = "dispute_synthesis"
        const val ПОТОЛОК_ОТВЕТА = 4000
        val ВИДЫ = setOf("variant", "measure", "claims", "free")

        /** Ведущий: кому слово. Чистая функция — правило проверяется без модели. */
        internal fun ведущий(позиции: List<DisputePosition>, варианты: List<DisputeOption>): Triple<String, List<String>, String?> {
            val выбранные = позиции.map { it.option }.toSet()
            if (выбранные.size <= 1) {
                val единый = выбранные.firstOrNull()
                val другой = варианты.firstOrNull { it.key != единый }?.key
                val сильнейший = позиции.maxByOrNull { it.confidence }?.role
                return Triple("critic", listOfNotNull(сильнейший, "critic").distinct(), другой)
            }
            var лучшая: Pair<DisputePosition, DisputePosition>? = null
            for (i in позиции.indices) for (j in i + 1 until позиции.size) {
                val а = позиции[i]
                val б = позиции[j]
                if (а.option == б.option) continue
                val вес = а.confidence + б.confidence
                if (лучшая == null || вес > лучшая.first.confidence + лучшая.second.confidence) лучшая = а to б
            }
            return Triple("farthest", listOf(лучшая!!.first.role, лучшая.second.role), null)
        }
    }

    // ——— заведение ————————————————————————————————————————————————————

    override fun open(
        project: String, subject: String, type: String, options: List<DisputeOption>,
        scene: String?, source: String?, author: String,
    ): DisputeView {
        require(subject.isNotBlank()) { "назовите предмет диспута: что решаем" }
        require(type in ВИДЫ) { "вид диспута — один из: ${ВИДЫ.joinToString(", ")}" }
        require(author.isNotBlank()) { "укажите author — кто заводит диспут" }
        val варианты = options.filter { it.text.isNotBlank() }
        require(варианты.size >= 2) { "вариантов меньше двух: спорить не о чем" }
        require(варианты.map { it.key }.toSet().size == варианты.size) { "ключи вариантов повторяются" }
        val документ = mapper.createObjectNode()
        документ.put("subject", subject.trim()).put("type", type).put("stage", "awaiting_run").put("author", author)
        scene?.takeIf { it.isNotBlank() }?.let { документ.put("scene", it) }
        source?.takeIf { it.isNotBlank() }?.let { документ.put("source", it) }
        val массив = документ.putArray("options")
        варианты.forEach { в -> массив.addObject().put("key", в.key).put("text", в.text.trim()).also { у -> в.ref?.let { у.put("ref", it) } } }
        val область = Area.Project(project)
        val занято = store.list(область, "dispute").mapNotNull { Regex("^DS-(\\d+)$").find(it.code)?.groupValues?.get(1)?.toIntOrNull() }
        val запись = store.create(
            "DS-%04d".format((занято.maxOrNull() ?: 0) + 1), "dispute", область, scene, документ,
            Provenance(Channel.MANUAL, author),
        )
        return вид(запись)
    }

    private fun живые(project: String, kind: String): List<Entity> =
        store.list(Area.Project(project), kind).filter { it.status != "cancelled" }.sortedBy { it.code }

    private fun варианты(project: String): List<Entity> {
        val все = живые(project, "constellation_variant")
        val рабочие = все.filter { it.doc.path("working").asBoolean(false) }
        return рабочие.ifEmpty { все }
    }

    override fun variantRefusal(project: String): String? {
        val в = варианты(project)
        if (в.size < 2) return "вариантов построения ${в.size}: для диспута нужно не меньше двух"
        живые(project, "baseline_concept").lastOrNull()?.let { return "базовый вариант уже выбран: ${it.code}" }
        живые(project, "dispute").firstOrNull {
            it.doc.path("type").asText() == "variant" && it.doc.path("stage").asText() in setOf("awaiting_run", "awaiting_verdict")
        }?.let { return "диспут ${it.code} о базовом варианте уже идёт" }
        return null
    }

    override fun fromVariants(project: String, author: String): DisputeView {
        variantRefusal(project)?.let { throw IllegalStateException(it) }
        val варианты = варианты(project).mapIndexed { i, в ->
            DisputeOption(('A' + i).toString(), "${в.code} «${в.doc.path("name").asText(в.code)}»", в.code)
        }
        return open(project, "Базовый вариант построения (сцена 7, AoA)", "variant", варианты, "7", null, author)
    }

    override fun fromJoint(project: String, task: String, question: Int, author: String): DisputeView {
        val область = Area.Project(project)
        val ответы = store.list(область, "research_answer").filter { it.doc.path("task").asText("") == task }.sortedBy { it.code }
        val поКомпаниям = ответы.groupBy { it.doc.path("company").asText("").lowercase() }.mapValues { it.value.last() }
        val разделы = поКомпаниям.mapNotNull { (компания, о) ->
            val текст = store.byCode(область, о.doc.path("material").asText(""))?.doc?.path("text")?.asText("").orEmpty()
            JointResearchService.раздел(текст, question)?.takeIf { it.isNotBlank() }?.let { компания to it }
        }
        require(разделы.size >= 2) { "на Q-$question ответили меньше двух компаний: сверять нечего" }
        val варианты = разделы.mapIndexed { i, (компания, текст) ->
            DisputeOption(('A' + i).toString(), "$компания: ${текст.take(1500)}")
        } + DisputeOption("both", "утверждения совместимы: расхождение в условиях, сроках или формулировке")
        return open(project, "Сверка ответов на Q-$question задачи $task: какое утверждение принять", "claims", варианты, null, "$task Q-$question", author)
    }

    // ——— прогон ———————————————————————————————————————————————————————

    override fun run(project: String, code: String, author: String): DisputeView {
        val служба = service ?: throw IllegalStateException("живая модель не подключена: диспут вести некому — проверьте ORBITA_AI_KEY")
        val запись = запись(project, code)
        val стадия = запись.doc.path("stage").asText()
        if (стадия !in setOf("awaiting_run", "awaiting_verdict")) throw IllegalStateException("диспут $code уже решён: прогонять заново нечего")
        val в = вид(запись)
        val роли = роли(в.type)
        val имена = роли.associateWith { данные.path("lenses").path(it).path("name").asText(it) }
        val контекст = контекст(project, в)

        // 1. Позиции.
        val промптПозиций = промптПозиций(в, контекст, роли)
        val ответ1 = служба.ask(project, KIND_POSITIONS, промптПозиций, maxTokens = ПОТОЛОК_ОТВЕТА, schema = схемаПозиций())
        val ключи = в.options.map { it.key }.toSet()
        val позиции = runCatching { mapper.readTree(ответ1.text) }.getOrNull()?.path("positions")?.mapNotNull { п ->
            val роль = п.path("role").asText("")
            val вариант = п.path("option").asText("")
            if (роль !in роли || вариант !in ключи) return@mapNotNull null
            DisputePosition(роль, имена[роль] ?: роль, вариант, п.path("confidence").asInt(50).coerceIn(0, 100), п.path("arguments").asText("").trim())
        }?.distinctBy { it.role } ?: emptyList()
        if (позиции.size < 2) throw IllegalStateException("роли ответили не по схеме: позиций меньше двух, диспут не записан")

        // 2. Ведущий.
        val (режим, слово, сторона) = ведущий(позиции, в.options)

        // 3. Возражения и сводка — по возможности другой компанией.
        val первая = JointResearchService.компания(ответ1.model.ifBlank { "" })
        val другая = models.firstOrNull { JointResearchService.компания(it) != первая }
        val промптСводки = промптСводки(в, контекст, позиции, режим, слово, сторона)
        val ответ2 = служба.ask(project, KIND_SYNTHESIS, промптСводки, model = другая, maxTokens = ПОТОЛОК_ОТВЕТА, schema = схемаСводки())
        val с = runCatching { mapper.readTree(ответ2.text) }.getOrNull()
            ?: throw IllegalStateException("секретарь ответил не по схеме: диспут не записан")
        val рекомендация = с.path("recommendation").asText("")
        if (рекомендация !in ключи) throw IllegalStateException("секретарь рекомендовал вариант «$рекомендация», которого нет: диспут не записан")

        val документ = запись.doc.deepCopy<ObjectNode>()
        документ.put("stage", "awaiting_verdict")
        val массив = документ.putArray("positions")
        позиции.forEach { массив.addObject().put("role", it.role).put("option", it.option).put("confidence", it.confidence).put("arguments", it.arguments) }
        val в2 = документ.putObject("conductor").put("mode", режим)
        в2.putArray("roles").also { а -> слово.forEach { а.add(it) } }
        сторона?.let { в2.put("option", it) }
        val возражения = документ.putArray("rebuttal")
        с.path("rebuttal").forEach { р ->
            val текст = р.path("text").asText("").trim()
            if (текст.isNotBlank()) возражения.addObject().put("role", р.path("role").asText("")).put("text", текст)
        }
        val сводка = документ.putObject("synthesis")
        сводка.put("recommendation", рекомендация)
        сводка.put("confidence", с.path("confidence").asInt(50).coerceIn(0, 100))
        сводка.put("summary", с.path("summary").asText("").trim())
        с.path("dissent").asText("").trim().takeIf { it.isNotBlank() }?.let { сводка.put("dissent", it) }
        сводка.putArray("signals").also { а -> с.path("signals").forEach { s -> s.asText("").trim().takeIf { it.isNotBlank() }?.let { а.add(it) } } }
        val отклонено = сводка.putArray("rejected")
        val причины = с.path("rejected").associate { it.path("option").asText("") to it.path("reason").asText("").trim() }
        в.options.filter { it.key != рекомендация }.forEach { о ->
            val причина = причины[о.key]?.takeIf { it.isNotBlank() }
                ?: (позиции.filter { it.option == рекомендация }.maxByOrNull { it.confidence }?.arguments?.take(300)
                    ?.let { "уступает «${рекомендация}»: $it" } ?: "уступает рекомендованному варианту")
            отклонено.addObject().put("option", о.key).put("reason", причина)
        }
        документ.putArray("models").also { а -> listOf(ответ1.model, ответ2.model).filter { it.isNotBlank() }.forEach { а.add(it) } }
        return вид(store.update(запись.id, документ, Provenance(Channel.SERVICE, author)))
    }

    private fun роли(вид: String): List<String> =
        данные.path("disputes").path(вид).map { it.asText() }.ifEmpty { listOf("customer", "economics", "critic", "architect") }

    private fun контекст(project: String, в: DisputeView): String = buildString {
        val з = живые(project, "intent").lastOrNull { it.status == "accepted" || it.doc.path("accepted_by").asText("").isNotBlank() }
        appendLine("Замысел: для кого — ${з?.doc?.path("for_whom")?.asText("") ?: "—"}; что делает — ${з?.doc?.path("what")?.asText("") ?: "—"}; " +
            "где — ${з?.doc?.path("where")?.asText("") ?: "—"}; горизонт — ${з?.doc?.path("horizon")?.asText("") ?: "—"}.")
        val ограничения = живые(project, "constraint").take(20)
        if (ограничения.isNotEmpty()) {
            appendLine("Ограничения проекта:")
            ограничения.forEach { appendLine("- ${it.code}: ${it.doc.path("statement").asText("")}") }
        }
        if (в.type == "variant") {
            val метрики = живые(project, "metric")
            в.options.mapNotNull { о -> о.ref?.let { store.byCode(Area.Project(project), it) } }.forEach { вар ->
                appendLine("Вариант ${вар.code}: ${mapper.writeValueAsString(вар.doc)}")
                метрики.filter { вар.code in it.doc.toString() }.take(10).forEach { м ->
                    appendLine("  метрика ${м.code}: ${mapper.writeValueAsString(м.doc)}")
                }
            }
        }
    }

    private fun варианты(в: DisputeView): String = в.options.joinToString("\n") { "- ${it.key}: ${it.text}" }

    private fun промптПозиций(в: DisputeView, контекст: String, роли: List<String>): String = """
Ты — группа экспертов космического проекта, у каждого своя линза. Руководитель проекта решает вопрос, и
ему нужны позиции, а не общее мнение: каждая роль выбирает ОДИН вариант и ставит уверенность 0–100 на одной
шкале (50 — монетка, 90 — уверен, готов отвечать). Не придумывай фактов: опирайся на записи ниже, а где
данных нет — так и скажи в доводах.

Вопрос: ${в.subject}

Варианты (ключ: что это):
${варианты(в)}

$контекст
Роли и их линзы:
${роли.joinToString("\n") { "- $it — ${данные.path("lenses").path(it).path("name").asText(it)}: ${данные.path("lenses").path(it).path("lens").asText("")}" }}

Правила ответа: позиция каждой роли из списка; option — ключ варианта; arguments — два-три довода
по-русски, коротко, со ссылкой на код записи, если довод из неё.
""".trimIndent()

    private fun промптСводки(
        в: DisputeView, контекст: String, позиции: List<DisputePosition>, режим: String, слово: List<String>, сторона: String?,
    ): String {
        val задание = if (режим == "critic") {
            "Все роли выбрали один вариант. Критик обязан взять другую сторону — вариант «$сторона» — и привести " +
                "сильнейшие доводы за него; затем ${слово.first()} отвечает критику."
        } else {
            "Слово двум самым далёким ставкам: ${слово.joinToString(" и ")}. Каждая отвечает на сильнейший довод другой."
        }
        return """
Ты ведёшь диспут экспертов космического проекта и пишешь сводку руководителю проекта. Он ответит «да» или
«нет, потому что…», поэтому сводка — короткая и честная: что рекомендуется, насколько уверенно, кто против и
почему, и что в будущем изменит решение.

Вопрос: ${в.subject}

Варианты:
${варианты(в)}

$контекст
Позиции ролей (роль · вариант · уверенность · доводы):
${позиции.joinToString("\n") { "- ${it.role} · ${it.option} · ${it.confidence} · ${it.arguments}" }}

$задание

Правила ответа:
- rebuttal — реплики названных ролей (role — ключ роли), по две-три фразы;
- recommendation — ключ варианта; confidence 0–100 — уверенность группы после возражений;
- summary — обоснование решения для записи, три-пять фраз, со ссылками на коды записей;
- dissent — особое мнение: кто остался против и почему (пусто, если никто);
- signals — два-четыре будущих сигнала: какой факт или событие заставит пересмотреть решение;
- rejected — для каждого НЕ рекомендованного варианта причина отклонить его одной фразой;
- по-русски, без общих слов, фактов не придумывай.
""".trimIndent()
    }

    private fun схемаПозиций(): JsonNode = mapper.readTree(
        """
        {"type":"object","required":["positions"],"properties":{"positions":{"type":"array","items":{
          "type":"object","required":["role","option","confidence","arguments"],"properties":{
            "role":{"type":"string"},"option":{"type":"string"},
            "confidence":{"type":"integer","minimum":0,"maximum":100},"arguments":{"type":"string"}}}}}}
        """.trimIndent(),
    )

    private fun схемаСводки(): JsonNode = mapper.readTree(
        """
        {"type":"object","required":["rebuttal","recommendation","confidence","summary","signals","rejected"],"properties":{
          "rebuttal":{"type":"array","items":{"type":"object","required":["role","text"],"properties":{
            "role":{"type":"string"},"text":{"type":"string"}}}},
          "recommendation":{"type":"string"},
          "confidence":{"type":"integer","minimum":0,"maximum":100},
          "summary":{"type":"string"},
          "dissent":{"type":"string"},
          "signals":{"type":"array","items":{"type":"string"}},
          "rejected":{"type":"array","items":{"type":"object","required":["option","reason"],"properties":{
            "option":{"type":"string"},"reason":{"type":"string"}}}}}}
        """.trimIndent(),
    )

    // ——— ответ руководителя ————————————————————————————————————————————

    override fun decide(project: String, code: String, accept: Boolean, reason: String?, choice: String?, author: String): DisputeView {
        require(author.isNotBlank()) { "укажите author — кто решает" }
        val запись = запись(project, code)
        if (запись.doc.path("stage").asText() != "awaiting_verdict") {
            throw IllegalStateException(
                if (запись.doc.path("stage").asText() == "awaiting_run") "диспут $code ещё не прогнан: решать пока не по чему"
                else "диспут $code уже решён",
            )
        }
        val в = вид(запись)
        val причина = reason?.trim().orEmpty()
        if (!accept) require(причина.length >= 5) { "«нет» — только с причиной: «нет, потому что…»" }
        val выбор = if (accept) в.recommendation!! else choice?.trim()?.takeIf { it.isNotBlank() }
        выбор?.let { к -> require(в.options.any { it.key == к }) { "варианта «$к» в диспуте нет" } }

        val документ = запись.doc.deepCopy<ObjectNode>()
        документ.put("stage", if (accept) "accepted" else "rejected")
        документ.put("decided_by", author).put("decided_at", OffsetDateTime.now().toString())
        if (причина.isNotBlank()) документ.put("verdict_reason", причина)
        выбор?.let { документ.put("choice", it) }
        if (в.type == "variant" && выбор != null) {
            документ.put("decision", базоваяКонцепция(project, в, выбор, accept, причина, author))
        }
        return вид(store.update(запись.id, документ, Provenance(Channel.MANUAL, author)))
    }

    /** Базовая концепция из ответа: обоснование — сводка или причина руководителя; отклонённые — с причинами. */
    private fun базоваяКонцепция(project: String, в: DisputeView, выбор: String, принято: Boolean, причина: String, author: String): String {
        val область = Area.Project(project)
        val выбранный = в.options.first { it.key == выбор }
        val ref = выбранный.ref ?: throw IllegalStateException("у варианта «$выбор» нет записи варианта построения")
        val обоснование = buildString {
            append(if (принято) в.summary.orEmpty() else причина)
            if (!принято && в.recommendation != null) append(" Роли рекомендовали «${в.recommendation}»: ${в.summary.orEmpty()}")
            в.dissent?.takeIf { it.isNotBlank() }?.let { append(" Особое мнение: $it") }
            append(" (диспут ${в.code})")
        }.trim()
        val документ = mapper.createObjectNode()
        документ.put("variant", ref).put("rationale", обоснование)
        val отклонено = документ.putArray("rejected")
        в.options.filter { it.key != выбор }.forEach { о ->
            val почему = if (!принято && о.key == в.recommendation) "руководитель проекта: $причина" else в.rejected[о.key] ?: "уступает выбранному варианту"
            отклонено.addObject().put("variant", о.ref ?: о.key).put("reason", почему)
        }
        документ.putArray("descopes")
        документ.put("decided_by", author).put("at", OffsetDateTime.now().toString())
        val занято = store.list(область, "baseline_concept").mapNotNull { Regex("^BC-(\\d+)$").find(it.code)?.groupValues?.get(1)?.toIntOrNull() }
        return store.create(
            "BC-%d".format((занято.maxOrNull() ?: 0) + 1), "baseline_concept", область, "7", документ,
            Provenance(Channel.MANUAL, author, source = в.code),
        ).code
    }

    // ——— чтение ———————————————————————————————————————————————————————

    private fun запись(project: String, code: String): Entity =
        store.byCode(Area.Project(project), code)?.takeIf { it.kind == "dispute" }
            ?: throw IllegalArgumentException("диспута «$code» нет в проекте")

    override fun list(project: String): List<DisputeView> = живые(project, "dispute").reversed().map(::вид)

    override fun view(project: String, code: String): DisputeView = вид(запись(project, code))

    private fun вид(з: Entity): DisputeView {
        val д = з.doc
        val имя = { р: String -> данные.path("lenses").path(р).path("name").asText(р) }
        val с = д.path("synthesis")
        return DisputeView(
            code = з.code,
            subject = д.path("subject").asText(""),
            type = д.path("type").asText(""),
            scene = д.path("scene").asText("").ifBlank { null },
            source = д.path("source").asText("").ifBlank { null },
            options = д.path("options").map { DisputeOption(it.path("key").asText(), it.path("text").asText(), it.path("ref").asText("").ifBlank { null }) },
            stage = д.path("stage").asText("awaiting_run"),
            positions = д.path("positions").map {
                DisputePosition(it.path("role").asText(), имя(it.path("role").asText()), it.path("option").asText(), it.path("confidence").asInt(), it.path("arguments").asText(""))
            },
            conductorMode = д.path("conductor").path("mode").asText("").ifBlank { null },
            conductorRoles = д.path("conductor").path("roles").map { it.asText() },
            conductorOption = д.path("conductor").path("option").asText("").ifBlank { null },
            rebuttal = д.path("rebuttal").map { имя(it.path("role").asText()) to it.path("text").asText("") },
            recommendation = с.path("recommendation").asText("").ifBlank { null },
            confidence = с.path("confidence").takeIf { it.isNumber }?.asInt(),
            summary = с.path("summary").asText("").ifBlank { null },
            dissent = с.path("dissent").asText("").ifBlank { null },
            signals = с.path("signals").map { it.asText() },
            rejected = с.path("rejected").associate { it.path("option").asText() to it.path("reason").asText("") },
            models = д.path("models").map { it.asText() },
            choice = д.path("choice").asText("").ifBlank { null },
            verdictReason = д.path("verdict_reason").asText("").ifBlank { null },
            decision = д.path("decision").asText("").ifBlank { null },
            author = д.path("author").asText(""),
            decidedBy = д.path("decided_by").asText("").ifBlank { null },
            decidedAt = д.path("decided_at").asText("").ifBlank { null },
        )
    }
}
