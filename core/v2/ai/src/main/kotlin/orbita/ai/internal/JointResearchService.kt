// Совместное исследование (КАРТА-МАРШРУТА, пункт 6; ЗАДАНИЕ-СОВМЕСТНОЕ-ИССЛЕДОВАНИЕ).
//
// Исследование полноты отдавало промпт одному внешнему исполнителю и ждало
// один результат. Совместное — метод подготовки темы foresight
// (`docs/prep-relay.md`): на те же вопросы отвечают несколько исполнителей
// разных компаний — ассистенты в чате, Deep Research, специалисты, а теперь и
// модели, которых система спрашивает сама через OpenRouter. Их расхождения —
// повестка руководителю, а не шум одного ответа.
//
//   • вопрос покрыт, когда утверждения со ссылкой на источник пришли от ДВУХ
//     разных компаний; две компании сказали «не найдено» — открытые
//     источники вопрос не закрывают, он идёт специалисту;
//   • сигнал «хватит» считает сервер: покрыто ≥ 80 % вопросов и последний
//     ответ дал < 15 % утверждений со ссылкой (база перестала расти) либо
//     покрыто всё. Решает человек;
//   • каждый ответ — материал ранга «сомнительный» со связью `output_of` на
//     задачу: разбор на факты и подтверждение источников идут общим путём,
//     второго пути в поле знаний здесь нет. Первый ответ становится
//     результатом цикла задачи — прежний контур исследования не меняется.
//
// Ответ, принесённый человеком, разбирается по контракту промпта (разделы
// `## Q-N`, маркеры `[N]`, раздел «Источники») с поправкой на привычки
// ассистентов, известные по foresight: `(Source N)`, `[^N^]`, сноски.
package orbita.ai.internal

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import orbita.ai.api.AiService
import orbita.ai.api.AnswerCoverage
import orbita.ai.api.JointAnswer
import orbita.ai.api.JointResearch
import orbita.ai.api.JointView
import orbita.ai.api.QuestionCover
import orbita.kernel.api.Area
import orbita.kernel.api.Channel
import orbita.kernel.api.Entity
import orbita.kernel.api.EntityStore
import orbita.kernel.api.LinkRegistry
import orbita.kernel.api.Provenance
import orbita.knowledge.api.Authority
import orbita.knowledge.api.Intake
import orbita.knowledge.api.Research
import orbita.knowledge.api.ResearchClass
import orbita.knowledge.api.ResearchTrigger
import java.time.OffsetDateTime

class JointResearchService(
    private val store: EntityStore,
    private val links: LinkRegistry?,
    private val research: Research,
    private val intake: Intake,
    private val service: AiService?,
    /** Модели, которых система может спросить сама: `ORBITA_AI_RESEARCH_MODELS`. */
    private val models: List<String> = emptyList(),
    private val mapper: ObjectMapper = ObjectMapper(),
) : JointResearch {

    companion object {
        const val KIND = "research_joint"
        const val ПОТОЛОК_ОТВЕТА = 12000
        const val ПОКРЫТО = 0.8
        const val ПРИРОСТ = 0.15

        /** Ведущий класс сцены — тот же, с которого исследование полноты начинает вопросы. */
        private val КЛАСС_СЦЕНЫ = mapOf(
            "3" to ResearchClass.STAKEHOLDER, "4" to ResearchClass.PROGRAM, "5" to ResearchClass.NORM,
            "7" to ResearchClass.ANALOG, "12" to ResearchClass.ANALOG,
        )

        /** Компания по имени модели OpenRouter: «anthropic/модель:online» → «anthropic». */
        fun компания(модель: String): String = модель.substringBefore('/').substringBefore(':').trim().ifBlank { модель }

        private val ЗАГОЛОВОК_ВОПРОСА = Regex("""(?m)^\s{0,3}(?:#{1,4}\s*|\*\*\s*)(?:Q|В|Вопрос)\s*[-–—.]?\s*(\d+)\b.*$""")
        private val ЗАГОЛОВОК_ИСТОЧНИКОВ = Regex("""(?miu)^\s{0,3}(?:#{1,4}\s*|\*\*\s*)?(?:источники|sources|references|参考资料)\s*:?\**\s*$""")
        private val МАРКЕР = Regex("""\[\^?(\d+)\^?]|\((?:Source|Источник)\s*(\d+)\)""")
        private val СНОСКА = Regex("""(?m)^\s*(?:\[\^?(\d+)\^?]:?|(\d+)[.)])\s+(\S.*)$""")
        private val НЕ_НАЙДЕНО = Regex("""(?iu)не найдено|не нашл|нет данных в открытых|not found|no (?:public )?(?:data|information) found""")

        /** Раздел ответа о вопросе `номер` — без заголовка, сносок и раздела «Источники»; null — раздела нет. */
        fun раздел(текст: String, номер: Int): String? {
            val тело = текст.substring(0, ЗАГОЛОВОК_ИСТОЧНИКОВ.find(текст)?.range?.first ?: текст.length)
            val заголовки = ЗАГОЛОВОК_ВОПРОСА.findAll(тело).toList()
            val i = заголовки.indexOfFirst { it.groupValues[1].toIntOrNull() == номер }
            if (i < 0) return null
            return тело.substring(заголовки[i].range.last + 1, заголовки.getOrNull(i + 1)?.range?.first ?: тело.length)
                // Сноски «[^N^]: адрес» внутри текста (Kimi) — источники, а не утверждения.
                .lines().filterNot { Regex("""^\s*\[\^?\d+\^?]:\s*\S""").containsMatchIn(it) }.joinToString("\n").trim()
        }
    }

    // ——— промпт ——————————————————————————————————————————————————————

    override fun prompt(project: String, task: String): String {
        val вопросы = research.task(project, task).questions
        return research.prompt(project, task) + "\n\n" + контракт(вопросы)
    }

    private fun контракт(вопросы: List<String>): String = buildString {
        appendLine("## Формат ответа (обязателен: по нему ответ сводится с ответами других исполнителей)")
        appendLine()
        appendLine("Отвечай отдельным разделом на каждый вопрос, заголовок раздела — его номер:")
        вопросы.forEachIndexed { i, в -> appendLine("- `## Q-${i + 1}` — $в") }
        appendLine()
        appendLine("Внутри раздела — утверждения списком, одно утверждение — одна строка. После каждого")
        appendLine("утверждения — маркер источника `[N]`. Не нашёл ничего по вопросу — напиши в его разделе")
        appendLine("«не найдено» и ничего не придумывай. В конце — раздел `## Источники`: строка `[N] адрес — что это`.")
    }

    // ——— ответы ——————————————————————————————————————————————————————

    override fun carried(project: String, task: String, executor: String, company: String, text: String, author: String): JointView {
        require(executor.isNotBlank()) { "назовите исполнителя: кто отвечал (ассистент, модель, специалист)" }
        require(company.isNotBlank()) { "назовите компанию исполнителя: покрытие считается по двум разным компаниям" }
        require(text.isNotBlank()) { "ответ пуст: принимать нечего" }
        val вопросов = research.task(project, task).questions.size
        val покрытие = разобрать(text, вопросов)
        принять(project, task, executor, company, "carried", null, text, покрытие, author)
        return view(project, task)
    }

    override fun run(project: String, task: String, model: String, author: String): JointView {
        val служба = service ?: throw IllegalStateException("живая модель не подключена: спросить модель нечем — проверьте ORBITA_AI_KEY")
        require(model.isNotBlank()) { "назовите модель: «компания/модель»" }
        require(models.isEmpty() || model in models) {
            "модели «$model» нет среди моделей исследования стенда: ${models.joinToString(", ")}"
        }
        val вопросы = research.task(project, task).questions
        val промпт = research.prompt(project, task) + "\n\n" + контрактСхемой(вопросы.size)
        val ответ = служба.ask(project, KIND, промпт, model = model, maxTokens = ПОТОЛОК_ОТВЕТА, schema = схема())
        val узел = runCatching { mapper.readTree(ответ.text) }.getOrNull()
            ?: throw IllegalStateException("модель ответила не по схеме: ответ не принят")
        val (текст, покрытие) = изСхемы(узел, вопросы)
        принять(project, task, model, компания(model), "live", ответ.model.ifBlank { model }, текст, покрытие, author)
        return view(project, task)
    }

    /**
     * Ответ ложится материалом: первый — результатом цикла задачи (прежний
     * контур: «запущено» → «получено»), следующие — материалами со связью
     * `output_of` на ту же задачу. Разбор на факты — общим путём загрузки.
     */
    private fun принять(
        project: String, task: String, executor: String, company: String, mode: String, model: String?,
        текст: String, покрытие: List<AnswerCoverage>, author: String,
    ): Entity {
        val область = Area.Project(project)
        val имя = "Исследование $task — $executor"
        var задача = research.task(project, task)
        if (задача.status == "formulated") задача = research.launch(project, task, author, "совместное исследование: $executor")
        val материал = if (задача.status == "launched" && задача.resultMaterial.isNullOrBlank()) {
            research.result(project, task, имя, текст, author).resultMaterial
                ?: error("результат принят без материала")
        } else {
            val код = intake.putMaterial(project, имя, "analysis", текст, author, rank = Authority.DOUBTFUL)
            val карточка = store.byCode(область, код)
            val запись = store.byCode(область, task)
            if (карточка != null && запись != null) {
                links?.link(
                    "output_of", карточка.id, запись.id, Provenance(Channel.MANUAL, author),
                    rationale = "ответ исполнителя «$executor» совместного исследования $task",
                )
            }
            код
        }
        val документ = mapper.createObjectNode()
        документ.put("task", task).put("executor", executor).put("company", company).put("mode", mode)
        model?.let { документ.put("model", it) }
        документ.put("material", материал)
        val массив = документ.putArray("coverage")
        покрытие.forEach { п ->
            массив.addObject().put("q", п.q).put("claims", п.claims).put("sourced", п.sourced).put("not_found", п.notFound)
        }
        документ.put("sourced_total", покрытие.sumOf { it.sourced })
        документ.put("author", author).put("at", OffsetDateTime.now().toString())
        val занято = store.list(область, "research_answer").mapNotNull { Regex("^RA-(\\d+)$").find(it.code)?.groupValues?.get(1)?.toIntOrNull() }
        return store.create(
            "RA-%04d".format((занято.maxOrNull() ?: 0) + 1), "research_answer", область, null, документ,
            Provenance(if (mode == "live") Channel.SERVICE else Channel.MANUAL, author, source = материал),
        )
    }

    // ——— разбор принесённого ответа ———————————————————————————————————

    /** Текст ответа → покрытие по вопросам. Раздел без номера вопроса в счёт не идёт. */
    internal fun разобрать(текст: String, вопросов: Int): List<AnswerCoverage> {
        val конецТела = ЗАГОЛОВОК_ИСТОЧНИКОВ.find(текст)?.range?.first ?: текст.length
        val источники = СНОСКА.findAll(текст.substring(конецТела)).mapNotNull { м ->
            (м.groupValues[1].ifBlank { м.groupValues[2] }).toIntOrNull()
        }.toSet() +
            // Сноски «[^N^]: адрес» бывают и внутри текста (Kimi).
            Regex("""(?m)^\s*\[\^(\d+)\^?]:\s*\S""").findAll(текст).mapNotNull { it.groupValues[1].toIntOrNull() }
        val тело = текст.substring(0, конецТела)
        val заголовки = ЗАГОЛОВОК_ВОПРОСА.findAll(тело).toList()
        val поВопросам = mutableMapOf<Int, AnswerCoverage>()
        заголовки.forEachIndexed { i, з ->
            val номер = з.groupValues[1].toIntOrNull() ?: return@forEachIndexed
            if (номер !in 1..вопросов) return@forEachIndexed
            val раздел = тело.substring(з.range.last + 1, заголовки.getOrNull(i + 1)?.range?.first ?: тело.length)
            val утверждения = раздел.lines().map { it.trim().removePrefix("-").removePrefix("*").removePrefix("•").trim() }
                .filter { it.length >= 12 && !НЕ_НАЙДЕНО.containsMatchIn(it) }
            val соСсылкой = утверждения.count { у ->
                МАРКЕР.findAll(у).any { м -> (м.groupValues[1].ifBlank { м.groupValues[2] }).toIntOrNull()?.let { it in источники } == true } ||
                    Regex("""https?://\S+""").containsMatchIn(у)
            }
            val было = поВопросам[номер]
            поВопросам[номер] = AnswerCoverage(
                номер,
                (было?.claims ?: 0) + утверждения.size,
                (было?.sourced ?: 0) + соСсылкой,
                (было?.notFound ?: false) || (соСсылкой == 0 && НЕ_НАЙДЕНО.containsMatchIn(раздел)),
            )
        }
        return (1..вопросов).map { поВопросам[it] ?: AnswerCoverage(it, 0, 0, false) }
    }

    // ——— живой вызов —————————————————————————————————————————————————

    private fun контрактСхемой(вопросов: Int): String =
        "## Формат ответа\n\nОтветь объектом по схеме: на каждый вопрос (q — номер от 1 до $вопросов) — утверждения, " +
            "у каждого адреса источников. Не нашёл — not_found=true и пустой список утверждений; ничего не придумывай. " +
            "Утверждение без источника пиши, только если оно — общеизвестный факт, и оставь у него пустой список источников."

    private fun схема(): JsonNode = mapper.readTree(
        """
        {"type":"object","required":["answers"],"properties":{"answers":{"type":"array","items":{
          "type":"object","required":["q","claims","not_found"],"properties":{
            "q":{"type":"integer"},
            "not_found":{"type":"boolean"},
            "claims":{"type":"array","items":{"type":"object","required":["text","sources"],"properties":{
              "text":{"type":"string"},"sources":{"type":"array","items":{"type":"string"}}}}}}}}}}
        """.trimIndent(),
    )

    /** Ответ по схеме → текст материала в формате контракта и покрытие. */
    private fun изСхемы(узел: JsonNode, вопросы: List<String>): Pair<String, List<AnswerCoverage>> {
        val источники = linkedMapOf<String, Int>()
        val поВопросам = mutableMapOf<Int, AnswerCoverage>()
        val текст = StringBuilder()
        val ответы = узел.path("answers").associateBy { it.path("q").asInt(0) }
        вопросы.forEachIndexed { i, вопрос ->
            val номер = i + 1
            val ответ = ответы[номер]
            текст.appendLine("## Q-$номер").appendLine().appendLine("_${вопрос}_").appendLine()
            val утверждения = ответ?.path("claims")?.toList().orEmpty().filter { it.path("text").asText("").isNotBlank() }
            var соСсылкой = 0
            утверждения.forEach { у ->
                val номера = у.path("sources").map { it.asText("").trim() }.filter { it.isNotBlank() }
                    .map { адрес -> источники.getOrPut(адрес) { источники.size + 1 } }
                if (номера.isNotEmpty()) соСсылкой += 1
                текст.appendLine("- ${у.path("text").asText().trim()}" + номера.joinToString("") { " [$it]" })
            }
            val неНайдено = ответ?.path("not_found")?.asBoolean(false) == true || утверждения.isEmpty()
            if (неНайдено && утверждения.isEmpty()) текст.appendLine("не найдено")
            текст.appendLine()
            поВопросам[номер] = AnswerCoverage(номер, утверждения.size, соСсылкой, неНайдено && соСсылкой == 0)
        }
        текст.appendLine("## Источники").appendLine()
        источники.forEach { (адрес, н) -> текст.appendLine("[$н] $адрес") }
        return текст.toString() to вопросы.indices.map { поВопросам[it + 1]!! }
    }

    // ——— состояние и сигнал ——————————————————————————————————————————

    override fun view(project: String, task: String): JointView {
        val задача = research.task(project, task)
        val ответы = store.list(Area.Project(project), "research_answer")
            .filter { it.doc.path("task").asText("") == task }.sortedBy { it.code }.map(::ответ)
        val вопросы = задача.questions.mapIndexed { i, текст ->
            val номер = i + 1
            val с = ответы.filter { о -> о.coverage.any { it.q == номер && it.sourced > 0 } }.map { it.company }.distinct()
            val нет = ответы.filter { о -> о.coverage.any { it.q == номер && it.notFound } }.map { it.company }.distinct()
            QuestionCover(номер, текст, с, нет, с.size >= 2)
        }
        val доля = if (вопросы.isEmpty()) 0.0 else вопросы.count { it.covered }.toDouble() / вопросы.size
        val всего = ответы.sumOf { it.sourcedTotal }
        val прирост = ответы.lastOrNull()?.let { if (всего == 0) 1.0 else it.sourcedTotal.toDouble() / всего }
        val хватит = ответы.size >= 2 && доля >= ПОКРЫТО && (доля >= 1.0 || (прирост ?: 1.0) < ПРИРОСТ)
        val процент = Math.round(доля * 100)
        val сигнал = when {
            ответы.isEmpty() -> "ответов нет: спросите две компании — систему или ассистентов в чате"
            хватит -> "хватит: покрыто $процент % вопросов двумя компаниями" +
                (прирост?.let { if (доля < 1.0) ", последний ответ дал ${Math.round(it * 100)} % утверждений со ссылкой" else "" } ?: "") +
                " — можно разбирать и принимать"
            доля < ПОКРЫТО -> "ещё: покрыто двумя компаниями $процент % вопросов, нужно не меньше ${Math.round(ПОКРЫТО * 100)} %"
            else -> "ещё один круг: покрыто $процент %, но последний ответ дал ${Math.round((прирост ?: 0.0) * 100)} % утверждений — база ещё растёт"
        }
        val дальше = mutableListOf<String>()
        val кСпециалисту = вопросы.filter { !it.covered && it.notFoundBy.size >= 2 }
        if (кСпециалисту.isNotEmpty()) {
            дальше += "открытые источники не закрывают " + кСпециалисту.joinToString(", ") { "Q-${it.index}" } +
                ": две компании ответили «не найдено» — это вопрос специалисту, а не следующему ассистенту"
        }
        val непокрытые = вопросы.filter { !it.covered && it !in кСпециалисту }
        if (непокрытые.isNotEmpty() && !хватит) {
            val ответившие = ответы.map { it.company }.toSet()
            val свежие = models.filter { компания(it) !in ответившие }
            дальше += "спросите ещё одну компанию о " + непокрытые.joinToString(", ") { "Q-${it.index}" } +
                (if (свежие.isNotEmpty()) ": например, ${свежие.first()}" else "")
        }
        if (ответы.isNotEmpty()) {
            дальше += "разберите ответы на факты (общий путь загрузки) и подтвердите источники — до этого всё принесённое «сомнительно»"
        }
        return JointView(task, вопросы, ответы, доля, прирост, хватит, сигнал, дальше, models)
    }

    private fun ответ(з: Entity): JointAnswer = JointAnswer(
        code = з.code,
        executor = з.doc.path("executor").asText(""),
        company = з.doc.path("company").asText("").lowercase(),
        mode = з.doc.path("mode").asText(""),
        model = з.doc.path("model").asText("").ifBlank { null },
        material = з.doc.path("material").asText(""),
        coverage = з.doc.path("coverage").map {
            AnswerCoverage(it.path("q").asInt(), it.path("claims").asInt(), it.path("sourced").asInt(), it.path("not_found").asBoolean(false))
        },
        sourcedTotal = з.doc.path("sourced_total").asInt(0),
        at = з.doc.path("at").asText(""),
    )

    // ——— из проверки качества ————————————————————————————————————————

    override fun fromQuality(project: String, scene: String, questions: List<String>, author: String): String {
        val класс = КЛАСС_СЦЕНЫ[scene] ?: throw IllegalArgumentException(
            "исследование заводится со сцен ${КЛАСС_СЦЕНЫ.keys.joinToString(", ")}: вопрос сцены $scene задайте в одной из них",
        )
        val вопросы = questions.map { it.trim() }.filter { it.isNotBlank() }
        require(вопросы.isNotEmpty()) { "вопроса нет: исследовать нечего" }
        return research.formulate(
            project, ResearchTrigger.Scene(scene), author,
            вопросы.map { в -> if (ResearchClass.entries.any { в.startsWith(it.word + ":") }) в else "${класс.word}: $в" },
        ).id
    }
}
