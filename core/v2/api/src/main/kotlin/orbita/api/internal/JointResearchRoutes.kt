// Совместное исследование через маршруты (ЗАДАНИЕ-СОВМЕСТНОЕ-ИССЛЕДОВАНИЕ).
//
// Домена здесь нет: покрытие, сигнал «хватит» и разбор ответа — служба
// совместного исследования; цикл задачи — исследование полноты. Адреса стоят
// в цепочке ДО маршрутов исследования: «RT-0001/answers» иначе прочлось бы
// как шаг цикла. Ворота флага проекта — те же, что у исследования полноты.
package orbita.api.internal

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import orbita.ai.api.JointResearch
import orbita.ai.api.JointView
import orbita.api.api.Actor
import orbita.kernel.api.EntityStore
import orbita.kernel.api.KnowledgeFlag

class JointResearchRoutes(
    private val store: EntityStore,
    private val joint: JointResearch,
    private val mapper: ObjectMapper,
) {
    private val состояние = Regex("/v2/research/(RT-[0-9]+)/joint")
    private val промпт = Regex("/v2/research/(RT-[0-9]+)/joint/prompt\\.md")
    private val ответ = Regex("/v2/research/(RT-[0-9]+)/answers")
    private val спросить = Regex("/v2/research/(RT-[0-9]+)/answers/run")

    fun handle(method: String, path: String, query: Map<String, String>, body: String?, actor: Actor?): V2Router.Ответ? {
        val наш = path == "/v2/research/from-quality" || состояние.matches(path) || промпт.matches(path) ||
            ответ.matches(path) || спросить.matches(path)
        if (!наш) return null
        val проект = query["project"]?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("укажите ?project=<код проекта>")
        if (!KnowledgeFlag.on(store, проект)) {
            return V2Router.Ответ(
                409,
                mapper.createObjectNode()
                    .put("error", "поле знаний v2 на этом проекте выключено: исследование здесь не ведётся"),
            )
        }
        val тело = (mapper.readTree(body ?: "{}") as? ObjectNode) ?: mapper.createObjectNode()
        val автор = actor?.name ?: тело.path("author").asText("").trim()
        return try {
            when {
                method == "POST" && path == "/v2/research/from-quality" -> {
                    require(автор.isNotBlank()) { "укажите author — кто заводит исследование" }
                    val код = joint.fromQuality(
                        проект, тело.path("scene").asText(""),
                        тело.path("questions").map { it.asText() }.ifEmpty { listOf(тело.path("question").asText("")) },
                        автор,
                    )
                    V2Router.Ответ(201, mapper.createObjectNode().put("task", код))
                }
                method == "GET" && промпт.matches(path) -> V2Router.Ответ(
                    200, mapper.createObjectNode(),
                    binary = joint.prompt(проект, промпт.matchEntire(path)!!.groupValues[1]).toByteArray(),
                    contentType = "text/markdown; charset=utf-8",
                    fileName = "СОВМЕСТНОЕ-ИССЛЕДОВАНИЕ-${промпт.matchEntire(path)!!.groupValues[1]}.md",
                )
                method == "GET" && состояние.matches(path) ->
                    V2Router.Ответ(200, вид(joint.view(проект, состояние.matchEntire(path)!!.groupValues[1])))
                method == "POST" && спросить.matches(path) -> {
                    require(автор.isNotBlank()) { "укажите author — кто спрашивает модель" }
                    V2Router.Ответ(201, вид(joint.run(проект, спросить.matchEntire(path)!!.groupValues[1], тело.path("model").asText(""), автор)))
                }
                method == "POST" && ответ.matches(path) -> {
                    require(автор.isNotBlank()) { "укажите author — кто принёс ответ" }
                    V2Router.Ответ(
                        201,
                        вид(
                            joint.carried(
                                проект, ответ.matchEntire(path)!!.groupValues[1],
                                тело.path("executor").asText("").trim(), тело.path("company").asText("").trim(),
                                тело.path("text").asText(""), автор,
                            ),
                        ),
                    )
                }
                else -> null
            }
        } catch (e: IllegalStateException) {
            V2Router.Ответ(409, mapper.createObjectNode().put("error", e.message ?: "в этом состоянии так нельзя"))
        }
    }

    private fun вид(в: JointView): ObjectNode {
        val узел = mapper.createObjectNode()
        узел.put("task", в.task)
        узел.put("covered_percent", Math.round(в.coveredShare * 100).toInt())
        if (в.lastGrowth == null) узел.putNull("last_growth_percent") else узел.put("last_growth_percent", Math.round(в.lastGrowth!! * 100).toInt())
        узел.put("enough", в.enough).put("signal", в.signal)
        узел.putArray("next").also { а -> в.next.forEach { а.add(it) } }
        узел.putArray("models").also { а -> в.models.forEach { а.add(it) } }
        val вопросы = узел.putArray("questions")
        в.questions.forEach { в ->
            вопросы.addObject().put("q", в.index).put("text", в.text).put("covered", в.covered)
                .also { у ->
                    у.putArray("companies").also { а -> в.companies.forEach { а.add(it) } }
                    у.putArray("not_found_by").also { а -> в.notFoundBy.forEach { а.add(it) } }
                }
        }
        val ответы = узел.putArray("answers")
        в.answers.forEach { о ->
            val у = ответы.addObject().put("code", о.code).put("executor", о.executor).put("company", о.company)
                .put("mode", о.mode).put("material", о.material).put("sourced_total", о.sourcedTotal).put("at", о.at)
            о.model?.let { у.put("model", it) }
            у.putArray("coverage").also { а ->
                о.coverage.forEach { п -> а.addObject().put("q", п.q).put("claims", п.claims).put("sourced", п.sourced).put("not_found", п.notFound) }
            }
        }
        return узел
    }
}
