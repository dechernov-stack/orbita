// Маршруты экспертизы (КОНЦЕПЦИЯ-ВЕДУЩИЙ-И-ПРОФИЛИ-МИССИЙ §3.5, Эк).
// Тонкий файл: запрос, карточка, перенос и исход — в Expertise.
package orbita.api.internal

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import orbita.api.api.Actor

class ExpertiseRoutes(
    private val expertise: Expertise,
    private val mapper: ObjectMapper,
) {
    private val запрос = Regex("/v2/expertise/(EX-[0-9]+)")
    private val действие = Regex("/v2/expertise/(EX-[0-9]+)/(send|refresh|apply|outcome)")

    fun handle(method: String, path: String, query: Map<String, String>, body: String?, actor: Actor?): V2Router.Ответ? {
        if (!path.startsWith("/v2/expertise")) return null
        val проект = query["project"]?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("укажите ?project=<код проекта>")
        val тело = (mapper.readTree(body ?: "{}") as? ObjectNode) ?: mapper.createObjectNode()
        val кто = actor?.login ?: тело.path("author").asText("").trim()
        return when {
            method == "GET" && path == "/v2/expertise" -> V2Router.Ответ(200, expertise.list(проект))
            method == "POST" && path == "/v2/expertise" -> V2Router.Ответ(201, expertise.create(проект, тело, кто))
            method == "POST" && действие.matches(path) -> {
                val (код, что) = действие.matchEntire(path)!!.destructured
                V2Router.Ответ(
                    200,
                    when (что) {
                        "send" -> expertise.send(проект, код, кто)
                        "refresh" -> expertise.refresh(проект, код, кто)
                        "apply" -> expertise.apply(проект, код, кто)
                        else -> expertise.outcome(проект, код, тело, кто)
                    },
                )
            }
            method == "GET" && запрос.matches(path) -> V2Router.Ответ(200, expertise.view(проект, запрос.matchEntire(path)!!.groupValues[1]))
            else -> null
        }
    }
}
