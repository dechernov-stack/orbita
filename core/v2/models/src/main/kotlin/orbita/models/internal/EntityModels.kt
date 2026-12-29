// Модели как сущности: запись модели, прогон со снимком входов, разрывы.
package orbita.models.internal

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import orbita.kernel.api.Area
import orbita.kernel.api.projectMissionClass
import orbita.kernel.api.projectShelves
import orbita.kernel.api.Channel
import orbita.kernel.api.Entity
import orbita.kernel.api.EntityStore
import orbita.kernel.api.Provenance
import orbita.models.api.ModelView
import orbita.models.api.Models
import orbita.models.api.RunOutput
import orbita.models.api.RunView
import orbita.models.api.Tool
import orbita.models.api.Verification
import java.time.OffsetDateTime

class EntityModels(
    private val store: EntityStore,
    private val mapper: ObjectMapper = ObjectMapper(),
) : Models {

    private val лестница = listOf("MCR", "SRR", "SDR", "PDR")

    private fun полка(project: String): Entity? =
        store.projectShelves(project, "model_template").maxByOrNull { it.version }

    override fun take(project: String, author: String): List<ModelView> {
        val область = Area.Project(project)
        // Профиль проекта (Э4) не берёт чужой набор библиотеки: свой набор
        // собирает ведущий частью «набор моделей».
        val шаблон = полка(project) ?: error(
            if (store.projectMissionClass(project)?.area == область) {
                "у профиля проекта нет набора моделей: попросите ведущего собрать его частью «набор моделей» и примите её"
            } else {
                "полки моделей нет: python3 tools/v2/gen_models_shelf.py и загрузчик полок"
            },
        )
        шаблон.doc.path("models").forEach { модель ->
            val код = модель.path("code").asText()
            if (store.byCode(область, код) != null) return@forEach
            val документ = mapper.createObjectNode()
            документ.put("template_code", код)
            документ.put("name", модель.path("name").asText())
            документ.put("question", модель.path("question").asText(""))
            документ.put("required_to", модель.path("gate").asText(модель.path("required_to").asText("")))
            документ.put("tool_status", модель.path("tool_status").asText("build"))
            документ.put("interface_bound", модель.path("interface_bound").asBoolean(false))
            документ.put("verification_status", "unverified")
            документ.putArray("inputs")
            // Статус говорит правду с первого дня: запись есть, ответа нет.
            store.create(
                код, "system_model", область, "10", документ,
                Provenance(Channel.SHELF, author, source = шаблон.code), status = "not_built",
            )
        }
        return list(project)
    }

    override fun verify(project: String, model: String, status: Verification, author: String, note: String): ModelView {
        val область = Area.Project(project)
        val запись = store.byCode(область, model) ?: throw NoSuchElementException("модели «$model» в проекте нет")
        require(запись.kind == "system_model") { "«$model» — не модель, а ${запись.kind}" }
        if (status != Verification.UNVERIFIED) {
            require(запись.doc.path("last_run").asText("").isNotBlank()) { "модель «$model» ещё не дала ответа: верифицировать нечего — сначала прогон" }
            require(note.isNotBlank()) { "верификация без основания не решение: скажите, с чем сверено" }
        }
        val документ = запись.doc.deepCopy<ObjectNode>()
            .put("verification_status", status.name.lowercase())
            .put("verification_note", note)
        store.update(запись.id, документ, Provenance(Channel.MANUAL, author))
        return вид(project, store.byId(запись.id) ?: запись)
    }

    override fun list(project: String): List<ModelView> =
        store.list(Area.Project(project), "system_model")
            .sortedBy { it.code }
            .map { вид(project, it) }

    private fun вид(project: String, модель: Entity): ModelView {
        val область = Area.Project(project)
        val прогон = модель.doc.path("last_run").asText("").ifBlank { null }
            ?.let { store.byId(it) }
        val входы = модель.doc.path("inputs").map { it.path("param_ref").asText() }
        val стык = модель.doc.path("interface_ref").asText("").ifBlank { null }
            ?.let { (store.byId(it) ?: store.byCode(область, it))?.code }
        return ModelView(
            code = модель.code,
            name = модель.doc.path("name").asText(модель.code),
            question = модель.doc.path("question").asText(""),
            requiredTo = модель.doc.path("required_to").asText(""),
            tool = Tool.of(модель.doc.path("tool_status").asText(null)),
            verification = runCatching {
                Verification.valueOf(модель.doc.path("verification_status").asText("unverified").uppercase())
            }.getOrDefault(Verification.UNVERIFIED),
            interfaceCode = стык,
            inputs = входы.mapNotNull { вход(область, it)?.code },
            lastRun = прогон?.let { прогонВид(project, it) },
            gaps = разрывыМодели(область, модель, прогон),
        )
    }

    private fun прогонВид(project: String, прогон: Entity): RunView {
        val снимок = прогон.doc.path("inputs_snapshot").fields().asSequence()
            .associate { (id, версия) -> id to версия.asInt() }
        // Вход, уехавший после прогона, делает ответ устаревшим — это надо
        // видеть, а не узнавать на обзоре.
        val устаревшие = снимок.mapNotNull { (id, была) ->
            val сущность = store.byId(id) ?: return@mapNotNull null
            if (сущность.version > была) "${сущность.code}: версия ${сущность.version} против $была" else null
        }
        return RunView(
            code = прогон.code,
            model = прогон.doc.path("model").asText(""),
            at = прогон.doc.path("at").asText(""),
            by = прогон.doc.path("by").asText(""),
            inputsSnapshot = снимок.mapKeys { (id, _) -> store.byId(id)?.code ?: id },
            outputs = выходыСловами(прогон.doc.path("outputs")),
            proxy = прогон.doc.path("proxy").asBoolean(false),
            staleInputs = устаревшие,
        )
    }

    private fun разрывыМодели(область: Area, модель: Entity, прогон: Entity?): List<String> {
        val разрывы = mutableListOf<String>()
        val входы = модель.doc.path("inputs").map { it.path("param_ref").asText() }
        входы.filter { вход(область, it) == null }.forEach {
            разрывы += "вход модели не задан: параметра «$it» нет — заполните анкету узла"
        }
        if (прогон == null) {
            разрывы += "модель не дала ответ: прогона не было"
        }
        if (модель.doc.path("interface_bound").asBoolean(false) &&
            модель.doc.path("interface_ref").asText("").isBlank()
        ) {
            разрывы += "модель потока не привязана к стыку: поток идёт по ребру состава, а не в воздухе"
        }
        return разрывы
    }

    override fun run(
        project: String,
        model: String,
        author: String,
        outputs: List<RunOutput>,
    ): RunView {
        val область = Area.Project(project)
        val запись = store.byCode(область, model)?.takeIf { it.kind == "system_model" }
            ?: error("модели «$model» нет в проекте: возьмите набор с полки")

        val входы = запись.doc.path("inputs").map { it.path("param_ref").asText() }
        val потерянные = входы.filter { вход(область, it) == null }
        require(потерянные.isEmpty()) {
            "вход модели не задан: ${потерянные.joinToString(", ")} — расчёт по пустому месту не делается"
        }
        // Истина: выходов ≥ 1, каждый — величина с единицей. Прогон без выхода
        // не ответ, и условие A6 его ответом не сочтёт — отказ сразу, словами.
        require(outputs.isNotEmpty()) { "прогон без выхода — не ответ: назовите выходы модели величинами с единицей" }
        outputs.forEach { в ->
            require(в.key.isNotBlank()) { "у выхода прогона нет имени" }
            require(в.unit.isNotBlank()) { "выход «${в.key}» без единицы: величины без единицы не бывает" }
        }

        val прокси = Tool.of(запись.doc.path("tool_status").asText(null)) == Tool.PROXY
        val документ = mapper.createObjectNode()
        документ.put("model", запись.id)
        документ.put("at", OffsetDateTime.now().toString())
        документ.put("by", author)
        документ.put("proxy", прокси)
        val снимок = документ.putObject("inputs_snapshot")
        входы.forEach { ссылка -> вход(область, ссылка)?.let { снимок.put(it.id, it.version) } }
        // Выходы — по истине `[{key*, measure*}]`; прокси помечен полем `proxy`
        // прогона, а не лишней строкой среди выходов.
        val выходы = документ.putArray("outputs")
        outputs.forEach { в -> выходы.addObject().put("key", в.key).putObject("measure").put("value", в.value).put("unit", в.unit) }

        val номер = store.list(область, "model_run").count { it.doc.path("model").asText() == запись.id } + 1
        val прогон = store.create(
            "RUN-${запись.code}-$номер", "model_run", область, "10", документ,
            Provenance(Channel.SERVICE, author, source = запись.code),
        )
        // Статус записи модели — по её модели состояний в истине
        // (`not_built|proxy|calc`): ответ прокси — proxy, расчёт — calc.
        store.update(
            запись.id,
            запись.doc.deepCopy<ObjectNode>().put("last_run", прогон.id),
            Provenance(Channel.SERVICE, author),
            status = if (прокси) "proxy" else "calc",
        )
        return прогонВид(project, прогон)
    }

    override fun budget(project: String, kind: String, gate: String) =
        Budgets(store, полка(project)).свёртка(project, kind, gate)

    /**
     * Вход модели — параметр узла ссылкой: записью (id) либо кодом «УЗЕЛ.ключ» —
     * так вход привязывает строка долга карточки узла (27.09). Прогон по коду
     * отказывал «вход модели не задан» при живом параметре.
     */
    private fun вход(область: Area, ссылка: String): Entity? = store.byId(ссылка) ?: store.byCode(область, ссылка)

    /**
     * Выходы прогона словами: «ключ → 78 кг». Прогоны до 27.09 писали выходы
     * объектом «ключ → текст» — они читаются как были.
     */
    private fun выходыСловами(выходы: com.fasterxml.jackson.databind.JsonNode): Map<String, String> = when {
        выходы.isArray -> выходы.associate { в ->
            val мера = в.path("measure")
            в.path("key").asText() to listOf(мера.path("value").asText(""), мера.path("unit").asText("")).filter { it.isNotBlank() }.joinToString(" ")
        }
        выходы.isObject -> выходы.fields().asSequence().associate { (к, з) -> к to з.asText() }
        else -> emptyMap()
    }

    override fun gaps(project: String, gate: String): List<String> {
        val предел = лестница.indexOf(gate.uppercase()).let { if (it < 0) лестница.lastIndex else it }
        return list(project)
            .filter { лестница.indexOf(it.requiredTo).let { i -> i in 0..предел } }
            .flatMap { модель -> модель.gaps.map { "${модель.code} «${модель.name}»: $it" } }
    }
}
