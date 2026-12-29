// Ведущий собирает профиль новой миссии (КОНЦЕПЦИЯ-ВЕДУЩИЙ-И-ПРОФИЛИ-МИССИЙ §3.4,
// этап Э4).
//
// Миссии, которой в библиотеке нет (виртуальный полигон лунохода, группировка
// мониторинга ОКП), профиль составляет ведущий из замысла, сторон, нужд и
// целей проекта, по образцу профилей библиотеки: что это за миссия, оси
// вариантов, анализы рода миссии, бюджеты, роли экспертизы, аналоги. Машина
// проверяет каждую часть (единица оси из справочника, точка из шаблонов фаз,
// у аналога есть источник), РП принимает части галками — и проект сразу идёт
// по своему профилю: оси вариантов, условия анализов, роли экспертизы. Кода
// под новую миссию не пишут.
//
// Каркасы миссии — состав, работы, стыки и архитектура (участники, функции,
// обмены, цепочки) — ложатся полками проекта. Стыки держатся за узлы каркаса
// состава, функции распределены на его узлы, обмены идут по стыкам каркаса:
// машина отбивает ссылки мимо каркасов.
//
// Набор моделей (Э4в) — модели этой миссии: инженерный вопрос, входы, выходы,
// точка, к которой нужен ответ. Обязательные модели профиль называет в
// `mandatory_models` — их требует условие A6. Расчёта у новой миссии на стенде
// нет: модель строится или считается заменителем, «расчёт есть» машина отбивает.
//
// В библиотеку профиль проекта попадает только поставкой по решению
// владельца (правило ТЗ §6.3): выгрузка отдаёт его в формате полки.
package orbita.api.internal

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode
import orbita.ai.api.AiService
import orbita.ai.api.ProviderUnavailable
import orbita.kernel.api.Area
import orbita.kernel.api.Channel
import orbita.kernel.api.Entity
import orbita.kernel.api.EntityStore
import orbita.kernel.api.Provenance
import orbita.kernel.api.projectMissionClass

class ProfileBuilder(
    private val store: EntityStore,
    private val service: AiService?,
    private val mapper: ObjectMapper,
) {
    private class Отбито(причина: String) : RuntimeException(причина)

    /** Черновик профиля в разговоре: одна просьба — один вызов, части — галками. */
    fun draft(project: String, code: String, author: String): ObjectNode {
        require(author.isNotBlank()) { "укажите author" }
        val запись = сессия(project, code)
        val сервис = service ?: throw IllegalStateException("вызовы ИИ на стенде не включены: профиль новой миссии собирает ведущий — без модели его не собрать")
        val промпт = промпт(project)
        val ответ = try {
            сервис.ask(project, "guide_profile", промпт, maxTokens = 6000, schema = схема())
        } catch (e: ProviderUnavailable) {
            throw IllegalStateException("модель недоступна (${e.message}): профиль соберём, когда она ответит")
        }
        val у = runCatching { mapper.readTree(ответ.text) }.getOrNull() ?: throw IllegalStateException("ответ ведущего не разобрался как JSON")
        val части = mapper.createArrayNode()
        val отбито = mutableListOf<String>()
        fun часть(вид: String, значение: JsonNode, слова: String) {
            части.addObject().put("key", "p${части.size() + 1}").put("part", вид).put("words", слова)
                .put("assumptions", у.path("assumptions").asText("")).put("state", "pending").set<JsonNode>("value", значение)
        }
        у.path("context").asText("").trim().takeIf { it.isNotBlank() }?.let { часть("context", mapper.valueToTree(it), it.take(300)) }
        val единицы = store.list(Area.Library, "unit").map { it.code }.toSet()
        val точки = точкиШаблонов()
        val оси = mapper.createArrayNode()
        у.path("trade_space").forEach { о -> try { оси.add(ось(о, единицы)) } catch (e: Отбито) { отбито += "ось «${о.path("axis").asText("?")}»: ${e.message}" } }
        if (оси.size() > 0) часть("trade_space", оси, оси.joinToString("; ") { "${it.path("name").asText()} [${it.path("unit").asText()}]" })
        val анализы = mapper.createArrayNode()
        у.path("analyses").forEach { а -> try { анализы.add(анализ(а, точки)) } catch (e: Отбито) { отбито += "анализ «${а.path("name").asText("?")}»: ${e.message}" } }
        if (анализы.size() > 0) часть("analyses", анализы, анализы.joinToString("; ") { "${it.path("name").asText()} к ${it.path("gate").asText()}" })
        val бюджеты = mapper.createArrayNode()
        у.path("budgets").forEach { б -> try { бюджеты.add(бюджет(б, точки)) } catch (e: Отбито) { отбито += "бюджет «${б.path("kind").asText("?")}»: ${e.message}" } }
        if (бюджеты.size() > 0) часть("budgets", бюджеты, бюджеты.joinToString("; ") { "${it.path("kind").asText()} к ${it.path("gate").asText()}" })
        val роли = mapper.createArrayNode()
        у.path("expertise").forEach { р -> try { роли.add(роль(р)) } catch (e: Отбито) { отбито += "роль «${р.path("title").asText("?")}»: ${e.message}" } }
        if (роли.size() > 0) часть("expertise", роли, роли.joinToString("; ") { it.path("title").asText() })
        val аналоги = mapper.createArrayNode()
        у.path("references").forEach { а ->
            if (а.path("source").asText("").isBlank()) отбито += "аналог «${а.path("name").asText("?")}»: без источника — не принимается, выдумывать аналоги нельзя"
            else if (а.path("name").asText("").isBlank() || а.path("facts").asText("").isBlank()) отбито += "аналог без имени или ключевых чисел"
            else аналоги.addObject().put("name", а.path("name").asText()).put("facts", а.path("facts").asText()).put("source", а.path("source").asText())
                .also { н -> а.path("year").takeIf { it.isInt }?.let { н.put("year", it.asInt()) } }
        }
        if (аналоги.size() > 0) часть("references", аналоги, аналоги.joinToString("; ") { "${it.path("name").asText()} (${it.path("source").asText()})" })
        // Каркасы миссии: состав (PBS) и работы (WBS). Без них сцены 7 и 12
        // берут чужой каркас библиотеки — у полигона лунохода нет КА и РСС.
        val узлы = try { состав(у.path("composition")) } catch (e: Отбито) { отбито += "каркас состава: ${e.message}"; null }
        узлы?.takeIf { it.size() > 0 }?.let { н -> часть("composition", н, "${н.size()} узлов: " + н.take(6).joinToString(", ") { it.path("name").asText() } + if (н.size() > 6) "…" else "") }
        val коды = узлы?.map { it.path("code").asText() }?.toSet().orEmpty()
        val пакеты = try { работы(у.path("work"), коды) } catch (e: Отбито) { отбито += "каркас работ: ${e.message}"; null }
        пакеты?.takeIf { it.size() > 0 }?.let { р -> часть("work", р, "${р.size()} пакетов: " + р.take(6).joinToString(", ") { it.path("name").asText() } + if (р.size() > 6) "…" else "") }
        // Стыки и архитектура держатся за узлы каркаса состава: без него их не к чему привязать.
        val связи = if (у.path("interfaces").size() == 0) null else if (коды.isEmpty()) {
            отбито += "каркас стыков: нет каркаса состава — стыки не к чему привязать"; null
        } else try { стыки(у.path("interfaces"), коды) } catch (e: Отбито) { отбито += "каркас стыков: ${e.message}"; null }
        связи?.takeIf { it.size() > 0 }?.let { с -> часть("interfaces", с, "${с.size()} стыков: " + с.take(6).joinToString(", ") { "${it.path("name").asText()} (${it.path("a").asText()}–${it.path("b").asText()})" } + if (с.size() > 6) "…" else "") }
        val кодыСтыков = связи?.map { it.path("code").asText() }?.toSet().orEmpty()
        val арх = if (!у.path("architecture").isObject) null else if (коды.isEmpty()) {
            отбито += "каркас архитектуры: нет каркаса состава — функции не на что распределить"; null
        } else try { архитектура(у.path("architecture"), коды, кодыСтыков) } catch (e: Отбито) { отбито += "каркас архитектуры: ${e.message}"; null }
        арх?.let { а ->
            часть(
                "architecture", а,
                "участников ${а.path("actors").size()}, способностей ${а.path("capabilities").size()}, функций ${а.path("functions").size()}, " +
                    "обменов ${а.path("exchanges").size()}, цепочек ${а.path("chains").size()}",
            )
        }
        // Набор моделей: каждая модель — отдельно, как анализы; модель потока ждёт каркас стыков.
        val модели = mapper.createArrayNode()
        val кодыМоделей = mutableSetOf<String>()
        у.path("models").forEach { м ->
            try { модели.add(модель(м, точки, кодыСтыков.isNotEmpty(), кодыМоделей)) } catch (e: Отбито) {
                отбито += "модель «${м.path("name").asText("").ifBlank { м.path("code").asText("?") }}»: ${e.message}"
            }
        }
        if (модели.size() > 0) {
            val обязательные = модели.filter { it.path("mandatory").asBoolean(false) }
            часть(
                "models", модели,
                "${модели.size()} моделей: " + модели.take(6).joinToString(", ") { "${it.path("name").asText()} к ${it.path("gate").asText()}" } +
                    (if (модели.size() > 6) "…" else "") + "; обязательных ${обязательные.size}",
            )
        }

        val д = запись.doc.deepCopy<ObjectNode>()
        val черновик = д.putObject("profile_draft").put("name", у.path("name").asText("").ifBlank { "профиль проекта $project" })
        у.path("match").asText("").trim().takeIf { it.isNotBlank() }?.let { черновик.put("match", it) }
        черновик.put("note", "частей ${части.size()}" + (if (отбито.isNotEmpty()) ", машина отбила ${отбито.size}" else "") +
            (черновик.path("match").asText("").takeIf { it.isNotBlank() }?.let { "; ведущий считает, что подходит профиль библиотеки $it" } ?: ""))
        черновик.set<JsonNode>("parts", части)
        val оо = (д.path("refused") as? ArrayNode) ?: д.putArray("refused")
        отбито.forEach { оо.add("профиль: $it") }
        store.update(запись.id, д, Provenance(Channel.MANUAL, author))
        return вид(сессия(project, code))
    }

    /**
     * Принять отмеченные части: профиль проекта создаётся или дополняется, паспорт
     * проекта называет его классом. Класс библиотеки у проекта заменяется только
     * явным `replace` — это смена рода миссии, а не правка.
     */
    fun accept(project: String, code: String, keys: List<String>, author: String, replace: Boolean): ObjectNode {
        require(author.isNotBlank()) { "укажите author — кто принимает" }
        require(keys.isNotEmpty()) { "отметьте части профиля: keys" }
        val запись = сессия(project, code)
        val д = запись.doc.deepCopy<ObjectNode>()
        val черновик = д.path("profile_draft") as? ObjectNode ?: throw IllegalStateException("черновика профиля нет: попросите ведущего собрать его")
        val область = Area.Project(project)
        val паспорт = store.byCode(область, project)?.takeIf { it.kind == "project" } ?: store.list(область, "project").firstOrNull()
            ?: throw IllegalStateException("паспорта проекта нет")
        val сейчас = store.projectMissionClass(project)
        val свой = сейчас?.takeIf { it.area == область }
        if (сейчас != null && свой == null) check(replace) {
            "у проекта класс библиотеки ${сейчас.code}: заменить его профилем проекта — это смена рода миссии; подтвердите replace"
        }
        val профиль = (свой?.doc?.deepCopy<ObjectNode>() ?: mapper.createObjectNode().also { н ->
            н.put("code", "PF-$project").put("name", черновик.path("name").asText()).put("origin", project)
            н.putArray("recommended_shelves"); н.putArray("mandatory_models"); н.putArray("default_constraints")
        })
        // Стыки и архитектура ссылаются на узлы каркаса состава, обмены — на стыки:
        // без принятой опоры каркас ссылался бы в пустоту.
        fun принята(вид: String) = черновик.path("parts").any { ч ->
            ч.path("part").asText() == вид && (ч.path("state").asText() == "accepted" || ч.path("key").asText() in keys)
        }
        keys.forEach { ключ ->
            val ч = черновик.path("parts").firstOrNull { it.path("key").asText() == ключ } as? ObjectNode
                ?: throw NoSuchElementException("части «$ключ» в черновике нет")
            check(ч.path("state").asText() == "pending") { "часть «$ключ» уже решена" }
            when (val вид = ч.path("part").asText()) {
                "context" -> профиль.put("prompt_context", ч.path("value").asText())
                "composition" -> каркас(project, "pbs_template", "PBS-PF-$project", mapper.createObjectNode().set("nodes", ч.path("value")), профиль, author)
                "work" -> каркас(project, "wbs_template", "WBS-PF-$project", mapper.createObjectNode().set("packages", ч.path("value")), профиль, author)
                "interfaces" -> {
                    check(принята("composition")) { "стыки держатся за узлы каркаса состава: примите его вместе со стыками или раньше" }
                    каркас(project, "interface_template", "IFT-PF-$project", mapper.createObjectNode().set("interfaces", ч.path("value")), профиль, author)
                }
                "architecture" -> {
                    check(принята("composition")) { "функции распределены на узлы каркаса состава: примите его вместе с архитектурой или раньше" }
                    check(ч.path("value").path("exchanges").isEmpty || принята("interfaces")) { "обмены идут по стыкам каркаса: примите каркас стыков вместе с архитектурой или раньше" }
                    каркас(project, "architecture_template", "ARC-PF-$project", ч.path("value").deepCopy(), профиль, author)
                }
                "models" -> {
                    check(ч.path("value").none { it.path("interface_bound").asBoolean(false) } || принята("interfaces")) {
                        "модель потока привязывается к стыку каркаса: примите каркас стыков вместе с моделями или раньше"
                    }
                    val набор = mapper.createArrayNode()
                    val обязательные = mapper.createArrayNode()
                    ч.path("value").forEach { м ->
                        набор.add(м.deepCopy<ObjectNode>().apply { remove("mandatory") })
                        if (м.path("mandatory").asBoolean(false)) {
                            обязательные.addObject().put("model_code", м.path("code").asText()).put("gate", м.path("gate").asText())
                        }
                    }
                    каркас(project, "model_template", "MDL-PF-$project", mapper.createObjectNode().set("models", набор), профиль, author)
                    // Обязательные модели рода миссии — то, что требует условие A6 к точке.
                    профиль.set<JsonNode>("mandatory_models", обязательные)
                }
                else -> профиль.set<JsonNode>(вид, ч.path("value"))
            }
            ч.put("state", "accepted")
        }
        val код = if (свой != null) {
            store.update(свой.id, профиль, Provenance(Channel.MANUAL, author)); свой.code
        } else {
            store.create(профиль.path("code").asText(), "mission_class", область, null, профиль, Provenance(Channel.MANUAL, author)).code
        }
        if (паспорт.doc.path("mission_class").asText("") != код) {
            store.update(паспорт.id, паспорт.doc.deepCopy<ObjectNode>().put("mission_class", код), Provenance(Channel.MANUAL, author))
        }
        черновик.put("note", "принято в профиль проекта $код")
        store.update(запись.id, д, Provenance(Channel.MANUAL, author))
        return вид(сессия(project, code)).put("profile", код)
    }

    fun reject(project: String, code: String, keys: List<String>, author: String): ObjectNode {
        val запись = сессия(project, code)
        val д = запись.doc.deepCopy<ObjectNode>()
        keys.forEach { ключ ->
            val ч = д.path("profile_draft").path("parts").firstOrNull { it.path("key").asText() == ключ } as? ObjectNode
                ?: throw NoSuchElementException("части «$ключ» в черновике нет")
            check(ч.path("state").asText() == "pending") { "часть «$ключ» уже решена" }
            ч.put("state", "rejected")
        }
        store.update(запись.id, д, Provenance(Channel.MANUAL, author))
        return вид(сессия(project, code))
    }

    /** Профиль проекта в формате полки поставки — владельцу, чтобы положить в библиотеку. */
    fun export(project: String): ObjectNode {
        val класс = store.projectMissionClass(project)?.takeIf { it.area == Area.Project(project) }
            ?: throw NoSuchElementException("у проекта нет своего профиля: выгружать нечего")
        val у = класс.doc.deepCopy<ObjectNode>()
        у.remove("origin")
        val ответ = mapper.createObjectNode().put("kind", "mission_class")
        у.properties().forEach { (к, в) -> ответ.set<JsonNode>(к, в) }
        // Каркасы профиля едут вместе с классом: класс называет их в recommended_shelves.
        val каркасы = mapper.createArrayNode()
        orbita.kernel.api.КАРКАСЫ_ПРОФИЛЯ.sorted().forEach { вид ->
            store.list(Area.Project(project), вид).filter { it.status != "cancelled" }.forEach { к ->
                каркасы.addObject().put("kind", вид).put("code", к.code).also { н -> к.doc.properties().forEach { (поле, в) -> н.set<JsonNode>(поле, в) } }
            }
        }
        return mapper.createObjectNode().put("note", "полка библиотеки — только поставкой: положите файлы в полки-порождённые и загрузите load_shelves.py; коды класса и каркасов смените на коды библиотеки")
            .also { it.set<JsonNode>("shelf", ответ); it.set<JsonNode>("frames", каркасы) }
    }

    /** Каркас профиля проекта: запись в проекте, профиль называет её своей полкой. */
    private fun каркас(project: String, вид: String, код: String, д: ObjectNode, профиль: ObjectNode, author: String) {
        val область = Area.Project(project)
        val был = store.byCode(область, код)
        if (был != null) store.update(был.id, д, Provenance(Channel.MANUAL, author))
        else store.create(код, вид, область, null, д, Provenance(Channel.MANUAL, author))
        val полки = (профиль.path("recommended_shelves") as? ArrayNode) ?: профиль.putArray("recommended_shelves")
        if (полки.none { it.asText() == код }) полки.add(код)
    }

    // --- ворота частей ---------------------------------------------------------

    private val ВИДЫ_УЗЛА = setOf("system", "segment", "element", "subsystem", "assembly", "unit")

    /** Каркас состава: один корень-система, родители из каркаса, уровень 0–5, вид из перечня. */
    private fun состав(н: JsonNode): ArrayNode? {
        if (!н.isArray || н.isEmpty) return null
        val м = mapper.createArrayNode()
        val коды = mutableSetOf<String>()
        н.forEach { у ->
            val код = у.path("code").asText("").trim()
            if (код.isBlank() || !коды.add(код)) throw Отбито("код узла пуст или повторён: «$код»")
            val вид = у.path("kind").asText("")
            if (вид !in ВИДЫ_УЗЛА) throw Отбито("узел $код: вид «$вид» не из ${ВИДЫ_УЗЛА.joinToString(" · ")}")
            val уровень = у.path("level").asInt(-1)
            if (уровень !in 0..5) throw Отбито("узел $код: уровень 0–5")
            м.addObject().put("code", код).put("name", у.path("name").asText("").ifBlank { throw Отбито("узел $код без имени") })
                .put("level", уровень).put("kind", вид).put("default_take", у.path("default_take").asBoolean(true))
                .also { х -> у.path("parent").asText("").trim().ifBlank { null }?.let { х.put("parent", it) } }
        }
        м.forEach { у -> у.path("parent").asText("").takeIf { it.isNotBlank() && it !in коды }?.let { throw Отбито("у узла ${у.path("code").asText()} родитель «$it» не из каркаса") } }
        if (м.count { it.path("level").asInt() == 0 && it.path("kind").asText() == "system" } != 1) throw Отбито("нужен ровно один корень — система уровня 0")
        return м
    }

    /** Каркас работ: родители из каркаса, ссылки на узлы — из каркаса состава. */
    private fun работы(р: JsonNode, узлы: Set<String>): ArrayNode? {
        if (!р.isArray || р.isEmpty) return null
        val м = mapper.createArrayNode()
        val коды = mutableSetOf<String>()
        р.forEach { у ->
            val код = у.path("code").asText("").trim()
            if (код.isBlank() || !коды.add(код)) throw Отбито("код пакета пуст или повторён: «$код»")
            val ссылки = у.path("pbs_refs").map { it.asText() }
            val чужие = ссылки.filter { it !in узлы }
            if (чужие.isNotEmpty()) throw Отбито("пакет $код ссылается на узлы вне каркаса состава: ${чужие.joinToString(", ")}")
            м.addObject().put("code", код).put("name", у.path("name").asText("").ifBlank { throw Отбито("пакет $код без имени") })
                .put("cross_cutting", у.path("cross_cutting").asBoolean(ссылки.isEmpty())).put("default_take", у.path("default_take").asBoolean(true))
                .also { х ->
                    у.path("parent").asText("").trim().ifBlank { null }?.let { х.put("parent", it) }
                    if (ссылки.isNotEmpty()) х.putArray("pbs_refs").also { а -> ссылки.forEach { а.add(it) } }
                }
        }
        м.forEach { у -> у.path("parent").asText("").takeIf { it.isNotBlank() && it !in коды }?.let { throw Отбито("у пакета ${у.path("code").asText()} родитель «$it» не из каркаса") } }
        return м
    }

    private val ТИПЫ_СТЫКА = setOf("RF", "power", "data", "thermal", "mech", "env", "hmi", "org")

    /**
     * Каркас стыков: стык — ребро между двумя узлами каркаса состава. Внешний
     * стык (`external`) одной стороной смотрит наружу — она может быть вне
     * каркаса, другая всё равно в нём.
     */
    private fun стыки(н: JsonNode, узлы: Set<String>): ArrayNode? {
        if (!н.isArray || н.isEmpty) return null
        val м = mapper.createArrayNode()
        val коды = mutableSetOf<String>()
        н.forEach { с ->
            val код = с.path("code").asText("").trim()
            if (код.isBlank() || !коды.add(код)) throw Отбито("код стыка пуст или повторён: «$код»")
            val тип = с.path("type").asText("")
            if (тип !in ТИПЫ_СТЫКА) throw Отбито("стык $код: тип «$тип» не из ${ТИПЫ_СТЫКА.joinToString(" · ")}")
            val а = с.path("a").asText("").trim()
            val б = с.path("b").asText("").trim()
            val внешний = с.path("external").asBoolean(false)
            val мимо = listOf(а, б).filter { it !in узлы }
            if (а.isBlank() || б.isBlank()) throw Отбито("стык $код: нужны обе стороны a и b")
            if (мимо.size == 2 || (мимо.isNotEmpty() && !внешний)) {
                throw Отбито("стык $код: сторона ${мимо.joinToString(", ")} не из каркаса состава" + if (!внешний) " (внешний стык помечается external)" else "")
            }
            м.addObject().put("code", код).put("name", с.path("name").asText("").ifBlank { throw Отбито("стык $код без имени") })
                .put("type", тип).put("a", а).put("b", б)
                .put("direction", с.path("direction").asText("").trim().ifBlank { "двусторонняя" })
                .put("default_take", с.path("default_take").asBoolean(true))
                .also { х ->
                    х.putArray("requirement_classes").also { к -> с.path("requirement_classes").forEach { к.add(it.asText()) } }
                    с.path("standard").asText("").trim().ifBlank { null }?.let { х.put("standard", it) }
                    if (внешний) х.put("external", true)
                }
        }
        return м
    }

    /**
     * Каркас архитектуры по Arcadia: участники и способности (OA), функции,
     * обмены и цепочки (SA). Функция распределена на узел каркаса состава,
     * обмен связывает функции каркаса по стыку каркаса, шаг цепочки — функция
     * каркаса, способность ведёт к участнику или цели.
     */
    private fun архитектура(н: JsonNode, узлы: Set<String>, стыки: Set<String>): ObjectNode {
        val у = mapper.createObjectNode()
        fun коды(поле: String, что: String, свои: (JsonNode, String, ObjectNode) -> Unit): Set<String> {
            val м = у.putArray(поле)
            val все = mutableSetOf<String>()
            н.path(поле).forEach { э ->
                val код = э.path("code").asText("").trim()
                if (код.isBlank() || !все.add(код)) throw Отбито("код $что пуст или повторён: «$код»")
                val имя = э.path("name").asText("").trim().ifBlank { throw Отбито("$что $код без имени") }
                свои(э, код, м.addObject().put("code", код).put("name", имя))
            }
            return все
        }
        val участники = коды("actors", "участника") { э, код, х ->
            х.put("stakeholder_role", э.path("stakeholder_role").asText("").trim().ifBlank { throw Отбито("участник $код без роли стороны") })
        }
        коды("capabilities", "способности") { э, код, х ->
            val к = э.path("traced_to")
            val цели = if (к.isArray) к.map { it.asText() } else listOfNotNull(к.asText("").ifBlank { null })
            if (цели.isEmpty()) throw Отбито("способность $код ни к чему не ведёт: traced_to")
            х.putArray("traced_to").also { а -> цели.forEach { а.add(it) } }
        }
        коды("activities", "деятельности") { э, код, х ->
            val кто = э.path("actor").asText("").trim()
            if (кто !in участники) throw Отбито("деятельность $код: участник «$кто» не из каркаса")
            х.put("actor", кто)
        }
        val функции = коды("functions", "функции") { э, код, х ->
            val на = э.path("allocated_to").let { if (it.isArray) it.map { а -> а.asText() } else listOfNotNull(it.asText("").ifBlank { null }) }
            if (на.isEmpty()) throw Отбито("функция $код без носителя: функция без узла — не архитектура")
            на.filter { it !in узлы }.takeIf { it.isNotEmpty() }?.let { throw Отбито("функция $код распределена на узлы вне каркаса состава: ${it.joinToString(", ")}") }
            val слой = э.path("layer").asText("SA").ifBlank { "SA" }
            if (слой !in setOf("SA", "LA")) throw Отбито("функция $код: слой SA или LA")
            // Один носитель — кодом, как у полок поставки; несколько — перечнем.
            if (на.size == 1) х.put("allocated_to", на.single()) else х.putArray("allocated_to").also { а -> на.forEach { а.add(it) } }
            х.put("layer", слой).put("default_take", э.path("default_take").asBoolean(true))
        }
        if (функции.isEmpty()) throw Отбито("нет функций: архитектура без функций — это перечень участников")
        коды("exchanges", "обмена") { э, код, х ->
            val откуда = э.path("src").asText("").trim()
            val куда = э.path("dst").asText("").trim()
            listOf(откуда, куда).filter { it !in функции }.takeIf { it.isNotEmpty() }?.let { throw Отбито("обмен $код: функции ${it.joinToString(", ")} не из каркаса") }
            val стык = э.path("interface").asText("").trim()
            if (стык !in стыки) throw Отбито("обмен $код: стык «$стык» не из каркаса стыков")
            х.put("src", откуда).put("dst", куда).put("interface", стык)
        }
        коды("chains", "цепочки") { э, код, х ->
            val шаги = э.path("steps").map { it.asText().trim() }
            if (шаги.size < 2) throw Отбито("цепочка $код: меньше двух шагов — это функция, а не цепочка")
            шаги.filter { it !in функции }.takeIf { it.isNotEmpty() }?.let { throw Отбито("цепочка $код: шаги ${it.joinToString(", ")} не из функций каркаса") }
            х.putArray("steps").also { а -> шаги.forEach { а.add(it) } }
            э.path("capability").asText("").trim().ifBlank { null }?.let { х.put("capability", it) }
        }
        return у
    }

    private val ВИДЫ_РАСЧЁТА = setOf("proxy", "build")

    /**
     * Модель набора: ответ на инженерный вопрос к точке фазы. Входы и выходы —
     * словами (параметры узлов привязываются в проекте). Модель потока
     * (`interface_bound`) идёт по стыку — без каркаса стыков её не к чему привязать.
     */
    private fun модель(м: JsonNode, точки: Set<String>, естьСтыки: Boolean, коды: MutableSet<String>): ObjectNode {
        val код = м.path("code").asText("").trim()
        if (код.isBlank() || код in коды) throw Отбито("код модели пуст или повторён: «$код»")
        val имя = м.path("name").asText("").trim().ifBlank { throw Отбито("модель $код без имени") }
        val вопрос = м.path("question").asText("").trim().ifBlank { throw Отбито("модель $код без вопроса: модель — ответ на инженерный вопрос, а не файл") }
        fun перечень(поле: String) = м.path(поле).let { if (it.isArray) it.mapNotNull { в -> в.asText("").trim().ifBlank { null } } else listOfNotNull(it.asText("").trim().ifBlank { null }) }
        val входы = перечень("inputs")
        val выходы = перечень("outputs")
        if (входы.isEmpty()) throw Отбито("модель $код без входов: считать не из чего")
        if (выходы.isEmpty()) throw Отбито("модель $код без выходов: ответа не будет")
        val точка = м.path("gate").asText("").trim()
        if (точка !in точки) throw Отбито("модель $код: точка «$точка» не из шаблонов фаз: ${точки.joinToString(" · ")}")
        val расчёт = м.path("tool_status").asText("").trim().ifBlank { "build" }
        if (расчёт == "calc") throw Отбито("модель $код: «расчёт есть» говорит стенд, а не ведущий — у новой миссии модель строится (build) или заменитель (proxy)")
        if (расчёт !in ВИДЫ_РАСЧЁТА) throw Отбито("модель $код: tool_status «$расчёт» — build или proxy")
        val потока = м.path("interface_bound").asBoolean(false)
        if (потока && !естьСтыки) throw Отбито("модель $код — модель потока, а каркаса стыков нет: привязать её не к чему")
        коды += код
        return mapper.createObjectNode().put("code", код).put("name", имя).put("question", вопрос)
            .also { у -> у.putArray("inputs").also { а -> входы.forEach { а.add(it) } }; у.putArray("outputs").also { а -> выходы.forEach { а.add(it) } } }
            .put("gate", точка).put("tool_status", расчёт).put("interface_bound", потока)
            .put("mandatory", м.path("mandatory").asBoolean(false))
    }

    private val ключ = Regex("^[a-z][a-z0-9_]*$")

    private fun ось(о: JsonNode, единицы: Set<String>): ObjectNode {
        val к = о.path("axis").asText("").trim()
        if (!ключ.matches(к)) throw Отбито("ключ оси — латиницей snake_case")
        val имя = о.path("name").asText("").trim().ifBlank { throw Отбито("нет имени оси") }
        val ед = о.path("unit").asText("").trim()
        val значения = о.path("values").mapNotNull { it.asText("").trim().ifBlank { null } }
        if (значения.isEmpty() && ед !in единицы) throw Отбито("единица «$ед» не из справочника единиц: числовой оси нужна единица справочника")
        return mapper.createObjectNode().put("axis", к).put("name", имя).put("unit", ед.ifBlank { "1" })
            .also { у -> if (значения.isNotEmpty()) у.putArray("values").also { м -> значения.forEach { м.add(it) } } }
    }

    private fun анализ(а: JsonNode, точки: Set<String>): ObjectNode {
        val к = а.path("key").asText("").trim()
        if (!ключ.matches(к)) throw Отбито("ключ анализа — латиницей snake_case")
        val точка = а.path("gate").asText("").trim()
        if (точка !in точки) throw Отбито("точка «$точка» не из шаблонов фаз: ${точки.joinToString(" · ")}")
        return mapper.createObjectNode().put("key", к).put("name", а.path("name").asText("").ifBlank { к }).put("gate", точка)
            .put("note", а.path("note").asText(""))
    }

    /** Бюджет: стандартный вид — как есть; свой вид — только с ключами параметров свёртки (Э2б). */
    private fun бюджет(б: JsonNode, точки: Set<String>): ObjectNode {
        val вид = б.path("kind").asText("").trim()
        if (!ключ.matches(вид)) throw Отбито("вид бюджета — латиницей snake_case")
        val ключи = б.path("keys").mapNotNull { it.asText("").trim().ifBlank { null } }
        val стандартный = вид in ВИДЫ_БЮДЖЕТА
        if (!стандартный && ключи.isEmpty()) throw Отбито("свой вид бюджета без ключей параметров: сворачивать нечего")
        if (ключи.any { !ключ.matches(it) }) throw Отбито("ключи параметров — латиницей snake_case")
        val точка = б.path("gate").asText("").trim()
        if (точка !in точки) throw Отбито("точка «$точка» не из шаблонов фаз")
        return mapper.createObjectNode().put("kind", вид).put("gate", точка).also { у ->
            б.path("name").asText("").trim().ifBlank { null }?.let { у.put("name", it) }
            б.path("unit").asText("").trim().ifBlank { null }?.let { у.put("unit", it) }
            if (ключи.isNotEmpty()) у.putArray("keys").also { м -> ключи.forEach { м.add(it) } }
        }
    }

    private fun роль(р: JsonNode): ObjectNode {
        val к = р.path("role").asText("").trim()
        if (!ключ.matches(к)) throw Отбито("ключ роли — латиницей snake_case")
        val шкалы = р.path("scales").map { it.asText() }
        val чужие = шкалы - Expertise.КЛАССЫ.toSet()
        if (чужие.isNotEmpty()) throw Отбито("шкалы не из классов вопроса: ${чужие.joinToString(", ")}")
        return mapper.createObjectNode().put("role", к).put("title", р.path("title").asText("").ifBlank { к })
            .put("focus", р.path("focus").asText("").ifBlank { throw Отбито("нет фокуса роли") })
            .also { у -> у.putArray("scales").also { м -> шкалы.forEach { м.add(it) } } }
    }

    // --- промпт ----------------------------------------------------------------

    private fun промпт(project: String): String = buildString {
        val область = Area.Project(project)
        appendLine("Ты — ведущий по методике NASA. Проекту нужен ПРОФИЛЬ РОДА МИССИИ: что это за миссия и чем её варианты различаются.")
        appendLine("Если род миссии совпадает с профилем библиотеки — назови его код в поле match и всё равно предложи части.")
        appendLine("Правила: оси вариантов — то, чем варианты ЭТОЙ миссии реально различаются; у числовой оси — единица справочника; у оси-выбора — перечень значений.")
        appendLine("Анализы — обязательные для этого рода миссии (как оценка засорения у орбитальной группировки), с точкой фазы.")
        appendLine("Аналоги — только реальные, с источником; не уверен — не называй. Всё, что не из источника, назови в assumptions.")
        appendLine()
        appendLine("## Проект")
        store.list(область, "intent").firstOrNull()?.let { appendLine("замысел: для кого — ${it.doc.path("for_whom").asText()}; что — ${it.doc.path("what").asText()}; где — ${it.doc.path("where").asText()}; горизонт — ${it.doc.path("horizon").asText()}") }
        listOf("stakeholder", "need", "goal", "constraint").forEach { вид ->
            store.list(область, вид).filter { it.status != "cancelled" }.take(15).forEach { e ->
                appendLine("$вид ${e.code}: ${listOf("name", "statement", "text").firstNotNullOfOrNull { e.doc.path(it).asText("").ifBlank { null } } ?: ""}")
            }
        }
        appendLine()
        appendLine("## Профили библиотеки (образцы формы)")
        store.list(Area.Library, "mission_class").filter { it.status != "cancelled" }.forEach { к ->
            appendLine("${к.code} «${к.doc.path("name").asText()}»: оси ${к.doc.path("trade_space").joinToString(", ") { it.path("axis").asText() }}; " +
                "анализы ${к.doc.path("analyses").joinToString(", ") { it.path("key").asText() }}; роли ${к.doc.path("expertise").joinToString(", ") { it.path("role").asText() }}")
        }
        appendLine()
        appendLine("Точки фаз: ${точкиШаблонов().joinToString(" · ")}. Виды бюджета: ${ВИДЫ_БЮДЖЕТА.joinToString(" · ")}. Шкалы ролей: ${Expertise.КЛАССЫ.joinToString(" · ")}.")
        appendLine("Каркас состава (composition) — дерево узлов этой миссии: ровно одна система уровня 0, ниже сегменты, элементы, подсистемы (kind: system·segment·element·subsystem·assembly·unit).")
        appendLine("Каркас работ (work) — пакеты WBS: код, имя, родитель, pbs_refs — коды узлов состава, которые пакет делает; сквозной пакет (управление, СИ) — без pbs_refs.")
        appendLine("Каркас стыков (interfaces) — рёбра между узлами состава: a и b — коды узлов; тип ${ТИПЫ_СТЫКА.joinToString("·")}; стык наружу (к пользователю, внешней системе) — external: true, тогда одна сторона может быть вне состава.")
        appendLine("Каркас архитектуры (architecture) по Arcadia: actors [{code,name,stakeholder_role}], capabilities [{code,name,traced_to}], functions [{code,name,allocated_to — код узла состава,layer SA}], exchanges [{code,name,src,dst — коды функций,interface — код стыка}], chains [{code,name,steps — коды функций по порядку,capability}].")
        appendLine("Набор моделей (models) — модели этой миссии: каждая отвечает на инженерный вопрос к точке фазы. [{code,name,question,inputs — что нужно словами,outputs — что даёт словами,gate,tool_status — build (строится) или proxy (заменитель),interface_bound — модель потока по стыку,mandatory — без её ответа точку не пройти}]. Обязательными называй только те, без которых решение в точке не принять.")
        appendLine("Ответь JSON: name, match, context, trade_space [{axis,name,unit,values}], analyses [{key,name,gate,note}], budgets [{kind,gate,name,keys,unit}] (свой вид — с keys: ключами параметров узлов), expertise [{role,title,focus,scales}], references [{name,year,facts,source}], composition [{code,parent,name,level,kind}], work [{code,parent,name,pbs_refs,cross_cutting}], interfaces [{code,name,type,a,b,direction,external}], architecture {actors,capabilities,functions,exchanges,chains}, models [{code,name,question,inputs,outputs,gate,tool_status,interface_bound,mandatory}], assumptions.")
    }

    private fun схема(): JsonNode = mapper.readTree(
        """{"type":"object","properties":{"name":{"type":"string"},"match":{"type":"string"},"context":{"type":"string"},
            "trade_space":{"type":"array","items":{"type":"object"}},"analyses":{"type":"array","items":{"type":"object"}},
            "budgets":{"type":"array","items":{"type":"object"}},"expertise":{"type":"array","items":{"type":"object"}},
            "references":{"type":"array","items":{"type":"object"}},"composition":{"type":"array","items":{"type":"object"}},
            "work":{"type":"array","items":{"type":"object"}},"interfaces":{"type":"array","items":{"type":"object"}},
            "architecture":{"type":"object"},"models":{"type":"array","items":{"type":"object"}},"assumptions":{"type":"string"}},"required":["name","context","trade_space"]}""",
    )

    private fun точкиШаблонов(): Set<String> =
        store.list(Area.Library, "phase_template").flatMap { ш -> ш.doc.path("points").map { it.path("key").asText() } }.filter { it.isNotBlank() }.toSet()

    private fun сессия(project: String, code: String): Entity =
        store.byCode(Area.Project(project), code)?.takeIf { it.kind == "guide_session" }
            ?: throw NoSuchElementException("разговора с ведущим «$code» в проекте нет")

    private fun вид(e: Entity): ObjectNode = e.doc.deepCopy<ObjectNode>().put("code", e.code)

    companion object {
        val ВИДЫ_БЮДЖЕТА = orbita.models.api.BudgetKinds.STANDARD.map { it.kind }
    }
}
