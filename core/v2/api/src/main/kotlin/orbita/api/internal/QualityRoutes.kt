// Проверка качества шага через маршруты (ЗАДАНИЕ-ПРОВЕРКА-КАЧЕСТВА-ШАГА).
//
// Домена здесь нет: правила и проход ролей — служба проверки, состояние сцен —
// движок. Маршрут отдаёт вердикты сцен, которые уже начаты, и запускает
// проход ролей по просьбе человека: это живой вызов, он идёт через бюджет.
package orbita.api.internal

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import orbita.ai.api.Quality
import orbita.ai.api.QualityView
import orbita.api.api.Actor
import orbita.process.api.ProcessEngine
import orbita.process.api.SceneState

class QualityRoutes(
    private val quality: Quality,
    private val engine: ProcessEngine,
    private val mapper: ObjectMapper,
) {

    fun handle(method: String, path: String, query: Map<String, String>, body: String?, actor: Actor?): V2Router.Ответ? =
        when {
            method == "GET" && path == "/v2/quality" -> перечень(проект(query))
            method == "POST" && path == "/v2/quality/lens" -> {
                val п = проект(query)
                val сцена = query["scene"]?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("укажите scene")
                val кто = actor?.name ?: mapper.readTree(body ?: "{}").path("author").asText("")
                    .ifBlank { throw IllegalArgumentException("укажите author — кто запускает проверку") }
                V2Router.Ответ(200, вид(quality.runLenses(п, сцена, кто), заголовок(п, сцена)))
            }
            else -> null
        }

    /** Вердикты начатых сцен: закрытая сцена ещё не начата, проверять в ней нечего. */
    private fun перечень(проект: String): V2Router.Ответ {
        val фаза = engine.view(проект)
        val массив = mapper.createArrayNode()
        quality.scenes().forEach { ключ ->
            val сцена = фаза.scenes.firstOrNull { it.key == ключ } ?: return@forEach
            if (сцена.state == SceneState.LOCKED) return@forEach
            массив.add(вид(quality.view(проект, ключ), сцена.title))
        }
        return V2Router.Ответ(200, mapper.createObjectNode().put("project", проект).set<JsonNode>("scenes", массив))
    }

    private fun заголовок(проект: String, сцена: String): String =
        engine.view(проект).scenes.firstOrNull { it.key == сцена }?.title ?: ""

    private fun вид(в: QualityView, заголовок: String): ObjectNode {
        val узел = mapper.createObjectNode()
        узел.put("scene", в.scene).put("scene_title", заголовок).put("verdict", в.verdict)
        узел.put(
            "words",
            when (в.verdict) {
                "rework" -> "доработать: держит ${в.findings.count { it.severity == "blocking" }}"
                "enough" -> "достаточно" + (в.findings.count { it.severity == "advice" }.takeIf { it > 0 }?.let { " · советов $it" } ?: "")
                else -> "проверять пока нечего"
            },
        )
        узел.put("lens_check", в.lensCheck ?: "").put("lens_at", в.lensAt ?: "").put("lens_stale", в.lensStale)
        узел.putArray("lenses").also { а -> в.lenses.forEach { а.add(it) } }
        val находки = узел.putArray("findings")
        в.findings.sortedBy { if (it.severity == "blocking") 0 else 1 }.forEach { н ->
            val у = находки.addObject().put("kind", н.kind).put("severity", н.severity).put("text", н.text).put("source", н.source)
            н.target?.let { у.put("target", it) }
            н.lens?.let { у.put("lens", it) }
            н.question?.let { у.put("question", it) }
        }
        return узел
    }

    private fun проект(query: Map<String, String>): String =
        query["project"]?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("укажите project")
}
