// Маршруты помощников на шагах (ЗАДАНИЕ-ПОМОЩНИКИ-НА-ШАГАХ, пункт 3 карты).
// Тонкий файл: срез, вызов, ворота и принятие — в StepHelpers.
package orbita.api.internal

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import orbita.api.api.Actor

class HelperRoutes(
    private val helpers: StepHelpers,
    private val mapper: ObjectMapper,
) {
    private val позвать = Regex("/v2/helpers/([a-z_]+)/run")
    private val прогон = Regex("/v2/helpers/runs/(HR-[0-9]+)")
    private val принять = Regex("/v2/helpers/runs/(HR-[0-9]+)/accept")
    private val отклонить = Regex("/v2/helpers/runs/(HR-[0-9]+)/reject")

    fun handle(method: String, path: String, query: Map<String, String>, body: String?, actor: Actor?): V2Router.Ответ? {
        if (!path.startsWith("/v2/helpers")) return null
        val проект = query["project"]?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("укажите ?project=<код проекта>")
        val тело = (mapper.readTree(body ?: "{}") as? ObjectNode) ?: mapper.createObjectNode()
        val кто = actor?.login ?: тело.path("author").asText("").trim()
        val ключи = тело.path("keys").mapNotNull { it.asText("").ifBlank { null } }
        return when {
            method == "GET" && path == "/v2/helpers" -> V2Router.Ответ(200, helpers.list(проект, query["scene"]?.ifBlank { null }))
            method == "POST" && позвать.matches(path) -> V2Router.Ответ(
                201,
                helpers.run(проект, позвать.matchEntire(path)!!.groupValues[1], тело.path("scene").asText("").ifBlank { query["scene"].orEmpty() }, кто),
            )
            method == "POST" && принять.matches(path) ->
                V2Router.Ответ(200, helpers.accept(проект, принять.matchEntire(path)!!.groupValues[1], ключи, кто))
            method == "POST" && отклонить.matches(path) ->
                V2Router.Ответ(200, helpers.reject(проект, отклонить.matchEntire(path)!!.groupValues[1], ключи, тело.path("reason").asText(""), кто))
            method == "GET" && прогон.matches(path) -> V2Router.Ответ(200, helpers.view(проект, прогон.matchEntire(path)!!.groupValues[1]))
            else -> null
        }
    }
}
