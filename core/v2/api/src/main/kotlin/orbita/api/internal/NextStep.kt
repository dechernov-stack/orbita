// Следующий шаг руководителя проекта (ЦЕЛЬ-ВЕДЕНИЕ-ЗА-РУКУ, задание
// СЛЕДУЮЩИЙ-ШАГ-И-БЮДЖЕТ, часть А).
//
// Мостик отвечает на вопрос «что у меня» списком; здесь — на вопрос «что
// сейчас» ОДНИМ шагом. Шаг выбирают правила, без модели: мгновенно, бесплатно
// и одинаково при каждом обращении. Состояние сцен и точек считает движок,
// здесь только порядок, в котором его читать:
//
//   1. открытое замечание обзора — сцена возвращена, это решение РП;
//   2. первое невыполненное условие открытой сцены (сначала сцены, которые
//      держат ближайшую точку, потом по порядку шаблона); способ закрыть
//      условие — первый применимый из перечня данных: принять предложенное ·
//      прочитать документ · положить документ · исследование · вручную;
//   3. невыполненный собственный критерий ближайшей точки (без сцены-источника);
//   4. всё выполнено — провести точку.
//
// Слова шагов — данные (`next-steps.json`), не код: шаг без слов показывает
// заголовок условия из шаблона и способ «вручную».
package orbita.api.internal

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import orbita.kernel.api.Area
import orbita.kernel.api.Entity
import orbita.kernel.api.EntityStore
import orbita.knowledge.api.Intake
import orbita.process.api.ConditionView
import orbita.process.api.GateView
import orbita.process.api.PhaseView
import orbita.process.api.SceneState
import orbita.process.api.SceneView

class NextStep(
    private val store: EntityStore,
    private val mapper: ObjectMapper,
    /** Приём знаний: предложения сцены из плана и отпечаток прочитанного. Нет — этих способов нет. */
    private val intake: Intake? = null,
    private val слова: JsonNode = читатьСлова(mapper),
    /** Проверка качества: держащая находка пройденной сцены — шаг раньше следующего условия. */
    private val quality: orbita.ai.api.Quality? = null,
) {

    /** Способ закрыть условие, уже проверенный на данных проекта. */
    private data class Способ(val вид: String, val текст: String, val куда: ObjectNode)

    fun of(проект: String, фаза: PhaseView, точка: GateView?, дней: Int?, поручения: List<Entity>): ObjectNode {
        val область = Area.Project(проект)

        // 1. Замечание обзора возвращает сцену: пока оно открыто, точку не пройти.
        store.list(область, "finding").firstOrNull { it.status == "open" }?.let { замечание ->
            val сцена = замечание.doc.path("returns_to_scene").asText("")
            val с = фаза.scenes.firstOrNull { it.key == сцена }
            val текст = подставить(способ("finding").path("do").asText(""), mapOf("text" to замечание.doc.path("text").asText("")))
            return шаг(
                правило = "finding",
                почему = "открыто замечание обзора ${замечание.code}: пока оно не закрыто, сцена $сцена возвращена в работу",
                сцена = с, условие = null,
                что = текст,
                зачем = "замечание держит точку" + (точка?.let { " «${it.title}»" } ?: ""),
                итог = "замечание закрыто, сцена снова пройдена",
                основной = Способ("finding", текст, куда("work", сцена, замечание.code)),
                запасные = emptyList(), точка = точка, дней = дней, поручения = поручения,
            )
        }

        // 1б. Пройденная сцена, которую проверка качества держит: ворота её
        // пропустили (наличие есть), а правило сцены нашло то, что сломает
        // следующие шаги, — показатель без единицы, нет заказчика.
        quality?.let { к ->
            for (сцена in фаза.scenes.filter { it.state == SceneState.DONE && it.key in к.scenes() }.sortedBy { it.order }) {
                val находка = runCatching { к.rules(проект, сцена.key) }.getOrDefault(emptyList())
                    .firstOrNull { it.severity == "blocking" } ?: continue
                val текст = "Доработайте сцену «${сцена.title}»: ${находка.text}"
                return шаг(
                    правило = "quality",
                    почему = "проверка качества держит пройденную сцену ${сцена.key}: ворота считают наличие, а правило сцены нашло ошибку",
                    сцена = сцена, условие = null,
                    что = текст,
                    зачем = "следующие шаги выводятся из этой сцены и унаследуют ошибку",
                    итог = "сцена без держащих находок",
                    основной = Способ("quality", текст, куда("work", сцена.key, находка.target)),
                    запасные = emptyList(), точка = точка, дней = дней, поручения = поручения,
                )
            }
        }

        // 2. Открытые сцены: сначала те, что держат ближайшую точку.
        val открытые = фаза.scenes.filter { it.state == SceneState.OPEN && it.exit.any { у -> !у.passed } }
            .sortedWith(compareBy({ if (точка != null && it.gate == точка.key) 0 else 1 }, { it.order }))
        for (сцена in открытые) {
            val условие = сцена.exit.first { !it.passed }
            return шагУсловия(проект, сцена, условие, точка, дней, поручения)
        }

        // 3. Собственные критерии точки — те, что не даёт ни одна сцена.
        if (точка != null) {
            точка.criteria.firstOrNull { !it.passed && it.blocking && it.sourceScene.isNullOrBlank() }?.let { критерий ->
                return шагУсловия(проект, null, критерий, точка, дней, поручения)
            }
            // 4. Точку ничего не держит — её проводят.
            if (точка.blocking.isEmpty()) {
                val текст = подставить(способ("gate").path("do").asText(""), mapOf("gate" to точка.title))
                return шаг(
                    правило = "gate",
                    почему = "все сцены и критерии точки «${точка.title}» выполнены",
                    сцена = null, условие = null,
                    что = текст,
                    зачем = "решение на точке открывает следующую часть фазы",
                    итог = "записанное решение точки",
                    основной = Способ("gate", текст, куда("points", null, точка.key)),
                    запасные = emptyList(), точка = точка, дней = дней, поручения = поручения,
                )
            }
        }

        // Ничего не открыто, а точку держат закрытые сцены: первая из них скажет, чего ждёт.
        val ждущая = фаза.scenes.firstOrNull { it.state != SceneState.DONE }
        val текст = ждущая?.blockers?.firstOrNull() ?: "Шагов нет: фаза пройдена"
        return шаг(
            правило = "none",
            почему = if (ждущая == null) "все сцены фазы пройдены" else "открытых сцен нет; сцена ${ждущая.key} ждёт входа",
            сцена = ждущая, условие = null,
            что = текст, зачем = "", итог = "",
            основной = Способ("manual", текст, куда("work", ждущая?.key, null)),
            запасные = emptyList(), точка = точка, дней = дней, поручения = поручения,
        )
    }

    private fun шагУсловия(
        проект: String,
        сцена: SceneView?,
        условие: ConditionView,
        точка: GateView?,
        дней: Int?,
        поручения: List<Entity>,
    ): ObjectNode {
        val данные = слова.path("checks").path(условие.check)
        val существительное = данные.path("noun").asText(условие.title)
        val ручной = данные.path("manual").asText("").ifBlank { условие.title.replaceFirstChar { it.uppercase() } }
        val виды = данные.path("kinds").map { it.asText() }
        val перечень = данные.path("ways").map { it.asText() }.ifEmpty { listOf("manual") }
        val ключСцены = сцена?.key ?: условие.sourceScene

        val способы = перечень.mapNotNull { вид ->
            when (вид) {
                "proposals" -> предложения(проект, ключСцены, виды)?.let { (n, запуск) ->
                    Способ(вид, подставить(способ(вид).path("do").asText(""), mapOf("noun" to существительное, "n" to n.toString())),
                        куда("knowledge", ключСцены, запуск))
                }
                "read" -> непрочитанный(проект)?.let { м ->
                    Способ(вид, подставить(способ(вид).path("do").asText(""),
                        mapOf("noun" to существительное, "material" to м.doc.path("title").asText(м.code))),
                        куда("knowledge", ключСцены, м.code))
                }
                "material" -> if (store.list(Area.Project(проект), "material").isEmpty())
                    Способ(вид, подставить(способ(вид).path("do").asText(""), mapOf("noun" to существительное)),
                        куда("knowledge", ключСцены, null)) else null
                "research" -> if (ключСцены != null)
                    Способ(вид, подставить(способ(вид).path("do").asText(""), mapOf("noun" to существительное)),
                        куда("work", ключСцены, null)) else null
                "manual" -> Способ(вид, ручной, куда(if (сцена == null && точка != null) "points" else "work", ключСцены, if (сцена == null) точка?.key else null))
                else -> null
            }
        }.ifEmpty { listOf(Способ("manual", ручной, куда("work", ключСцены, null))) }

        val где = сцена?.let { "сцены ${it.key} «${it.title}»" } ?: "точки «${точка?.title}»"
        val держит = точка != null && (сцена == null || сцена.gate == точка.key)
        return шаг(
            правило = if (сцена == null) "gate_criterion" else "scene_condition",
            почему = "первое невыполненное условие $где: «${условие.title}»" +
                (if (держит) "; оно держит ближайшую точку «${точка!!.title}»" else ""),
            сцена = сцена, условие = условие,
            что = способы.first().текст,
            зачем = данные.path("why").asText(""),
            итог = данные.path("result").asText(""),
            основной = способы.first(),
            запасные = способы.drop(1).take(2),
            точка = точка, дней = дней, поручения = поручения,
        )
    }

    /**
     * Непринятые предложения по видам условия: карточки постановки (чтение и
     * синтез) и действия плана, адресованные сцене. Ноль — способа нет.
     */
    private fun предложения(проект: String, сцена: String?, виды: List<String>): Pair<Int, String?>? {
        if (виды.isEmpty()) return null
        val область = Area.Project(проект)
        val карточки = store.list(область, "proposal").filter { к ->
            к.status == "pending" && к.doc.path("items").any { и ->
                и.path("class").asText("") in виды && и.path("decision").asText("pending") == "pending"
            }
        }
        val коды = карточки.map { it.code }.toSet()
        val запуск = store.list(область, "synthesis_run")
            .filter { з -> з.doc.path("proposals").any { it.asText("") in коды } }
            .maxByOrNull { it.code }?.code
        val плана = сцена?.let { с ->
            runCatching { intake?.suggestions(проект, с)?.actions?.count { it.targetKind in виды } ?: 0 }.getOrDefault(0)
        } ?: 0
        val всего = карточки.size + плана
        return if (всего > 0) всего to запуск else null
    }

    /**
     * Документ проекта, который ещё не читали в постановку: запуска с его
     * отпечатком нет. Без приёма знаний отпечатка не узнать — способа нет.
     */
    private fun непрочитанный(проект: String): Entity? {
        val приём = intake ?: return null
        val область = Area.Project(проект)
        val прочитано = store.list(область, "synthesis_run").mapNotNull { it.provenance.fingerprint }.toSet()
        return store.list(область, "material").sortedBy { it.code }.firstOrNull { м ->
            runCatching { приём.fingerprint(проект, м.code) }.getOrNull()?.let { it !in прочитано } ?: false
        }
    }

    private fun шаг(
        правило: String,
        почему: String,
        сцена: SceneView?,
        условие: ConditionView?,
        что: String,
        зачем: String,
        итог: String,
        основной: Способ,
        запасные: List<Способ>,
        точка: GateView?,
        дней: Int?,
        поручения: List<Entity>,
    ): ObjectNode {
        val узел = mapper.createObjectNode()
        узел.put("rule", правило)
        узел.put("why_this", почему)
        узел.put("scene", сцена?.key ?: "")
        узел.put("scene_title", сцена?.title ?: "")
        узел.put("check", условие?.check ?: "")
        узел.put("do", что)
        // «Зачем» дописывается сроком точки: это решение сервера, клиент дат не сравнивает.
        val срок = when {
            точка == null || (сцена != null && сцена.gate != null && сцена.gate != точка.key) -> ""
            дней == null -> "держит «${точка.title}»"
            дней < 0 -> "держит «${точка.title}», срок прошёл ${-дней} дн. назад"
            else -> "держит «${точка.title}» через $дней дн."
        }
        узел.put("why", listOf(зачем, срок).filter { it.isNotBlank() }.joinToString("; "))
        условие?.why?.takeIf { it.isNotBlank() }?.let { узел.put("now", it) }
        узел.put("result", итог)
        val роль = сцена?.role ?: точка?.role ?: ""
        val кто = узел.putObject("who")
        кто.put("role", роль)
        кто.put("role_title", слова.path("roles").path(роль).asText(роль))
        сцена?.let { с ->
            поручения.firstOrNull { п -> п.status != "done" && п.doc.path("target").path("ref").asText("") == с.key }
                ?.let { кто.put("assignee", it.doc.path("assignee").asText("")) }
        }
        узел.set<JsonNode>("action", действие(основной))
        val ещё = узел.putArray("also")
        запасные.forEach { ещё.add(действие(it).put("do", it.текст)) }
        return узел
    }

    private fun действие(с: Способ): ObjectNode = mapper.createObjectNode()
        .put("way", с.вид)
        .put("label", способ(с.вид).path("label").asText(с.вид))
        .also { it.set<JsonNode>("where", с.куда) }

    private fun куда(раздел: String, сцена: String?, код: String?): ObjectNode {
        val узел = mapper.createObjectNode().put("section", раздел)
        сцена?.takeIf { it.isNotBlank() }?.let { узел.put("scene", it) }
        код?.takeIf { it.isNotBlank() }?.let { узел.put("code", it) }
        return узел
    }

    private fun способ(вид: String): JsonNode = слова.path("ways").path(вид)

    companion object {
        private val МЕТКА = Regex("\\{([a-z_]+)}")

        fun читатьСлова(mapper: ObjectMapper): JsonNode =
            NextStep::class.java.getResourceAsStream("/orbita/api/next-steps.json")?.use { mapper.readTree(it) }
                ?: error("next-steps.json resource is missing")

        /** Подстановка `{имя}`; неизвестная метка остаётся как есть — её видно и сторожу, и глазу. */
        fun подставить(шаблон: String, значения: Map<String, String>): String =
            МЕТКА.replace(шаблон) { м -> значения[м.groupValues[1]] ?: м.value }
    }
}
