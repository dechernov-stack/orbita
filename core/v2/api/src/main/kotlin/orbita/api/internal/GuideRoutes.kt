// Маршруты ведущего по методике (КОНЦЕПЦИЯ-ВЕДУЩИЙ-И-ПРОФИЛИ-МИССИЙ §3.3, Э3).
// Тонкий файл: контекст хода, вызов, ворота и принятие — в Guide.
package orbita.api.internal

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import orbita.api.api.Actor

class GuideRoutes(
    private val guide: Guide,
    private val mapper: ObjectMapper,
    /** Сборка профиля новой миссии (Э4); null — не включена. */
    private val profile: ProfileBuilder? = null,
) {
    private val профиль = Regex("/v2/guide/sessions/(GS-[0-9]+)/profile(/accept|/reject)?")
    private val сессия = Regex("/v2/guide/sessions/(GS-[0-9]+)")
    private val сказать = Regex("/v2/guide/sessions/(GS-[0-9]+)/say")
    private val принять = Regex("/v2/guide/sessions/(GS-[0-9]+)/accept")
    private val отклонить = Regex("/v2/guide/sessions/(GS-[0-9]+)/reject")

    fun handle(method: String, path: String, query: Map<String, String>, body: String?, actor: Actor?): V2Router.Ответ? {
        if (!path.startsWith("/v2/guide")) return null
        val проект = query["project"]?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("укажите ?project=<код проекта>")
        val тело = (mapper.readTree(body ?: "{}") as? ObjectNode) ?: mapper.createObjectNode()
        val кто = actor?.login ?: тело.path("author").asText("").trim()
        val ключи = тело.path("keys").mapNotNull { it.asText("").ifBlank { null } }
        профиль.matchEntire(path)?.takeIf { method == "POST" && profile != null }?.let { м ->
            val код = м.groupValues[1]
            return V2Router.Ответ(
                200,
                when (м.groupValues[2]) {
                    "/accept" -> profile!!.accept(проект, код, ключи, кто, тело.path("replace").asBoolean(false))
                    "/reject" -> profile!!.reject(проект, код, ключи, кто)
                    else -> profile!!.draft(проект, код, кто)
                },
            )
        }
        return when {
            method == "GET" && path == "/v2/guide/profile/export" && profile != null -> V2Router.Ответ(200, profile.export(проект))
            method == "GET" && path == "/v2/guide/sessions" -> V2Router.Ответ(200, guide.list(проект))
            method == "POST" && path == "/v2/guide/sessions" ->
                V2Router.Ответ(201, guide.start(проект, кто, тело.path("scene").asText("").ifBlank { null }))
            method == "POST" && сказать.matches(path) ->
                V2Router.Ответ(200, guide.say(проект, сказать.matchEntire(path)!!.groupValues[1], тело.path("text").asText(""), кто))
            method == "POST" && принять.matches(path) ->
                V2Router.Ответ(200, guide.accept(проект, принять.matchEntire(path)!!.groupValues[1], ключи, кто))
            method == "POST" && отклонить.matches(path) ->
                V2Router.Ответ(200, guide.reject(проект, отклонить.matchEntire(path)!!.groupValues[1], ключи, тело.path("reason").asText(""), кто))
            method == "GET" && сессия.matches(path) -> V2Router.Ответ(200, guide.view(проект, сессия.matchEntire(path)!!.groupValues[1]))
            else -> null
        }
    }
}
