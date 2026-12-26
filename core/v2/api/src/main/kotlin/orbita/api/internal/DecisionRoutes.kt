// Диспут и Delphi через маршруты (ЗАДАНИЕ-ДИСПУТ-И-DELPHI).
//
// Домена здесь нет: ведущий, сводка, медиана и разброс — службы диспута и
// Delphi. Ответ на диспут и перенос итога Delphi в запись — решения
// руководителя проекта (роль `lead`); оценивать может любой участник.
package orbita.api.internal

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import orbita.ai.api.Delphi
import orbita.ai.api.DelphiView
import orbita.ai.api.DisputeOption
import orbita.ai.api.DisputeView
import orbita.ai.api.Disputes
import orbita.api.api.Actor

class DecisionRoutes(
    private val disputes: Disputes,
    private val delphi: Delphi,
    private val mapper: ObjectMapper,
) {
    private val диспут = Regex("/v2/disputes/(DS-[0-9]+)")
    private val прогон = Regex("/v2/disputes/(DS-[0-9]+)/run")
    private val ответ = Regex("/v2/disputes/(DS-[0-9]+)/decide")
    private val оценка = Regex("/v2/delphi/(DL-[0-9]+)")
    private val шагОценки = Regex("/v2/delphi/(DL-[0-9]+)/(estimate|lenses|close|apply)")

    fun handle(method: String, path: String, query: Map<String, String>, body: String?, actor: Actor?): V2Router.Ответ? {
        if (!path.startsWith("/v2/disputes") && !path.startsWith("/v2/delphi")) return null
        val проект = query["project"]?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("укажите ?project=<код проекта>")
        val тело = (mapper.readTree(body ?: "{}") as? ObjectNode) ?: mapper.createObjectNode()
        val автор = actor?.name ?: тело.path("author").asText("").trim().ifBlank { query["author"].orEmpty().trim() }
        fun нуженАвтор(что: String) = require(автор.isNotBlank()) { "укажите author — $что" }
        fun толькоРП(что: String): V2Router.Ответ? =
            if (actor != null && "lead" !in actor.roles) {
                V2Router.Ответ(403, mapper.createObjectNode().put("error", "$что — решение руководителя проекта (роль lead)"))
            } else null

        return try {
            when {
                method == "GET" && path == "/v2/disputes" -> {
                    val узел = mapper.createObjectNode()
                    val отказ = disputes.variantRefusal(проект)
                    узел.put("variant_available", отказ == null)
                    отказ?.let { узел.put("variant_refusal", it) }
                    узел.putArray("disputes").also { а -> disputes.list(проект).forEach { а.add(диспут(it)) } }
                    V2Router.Ответ(200, узел)
                }
                method == "POST" && path == "/v2/disputes" -> {
                    нуженАвтор("кто заводит диспут")
                    val варианты = тело.path("options").mapIndexed { i, о ->
                        if (о.isTextual) DisputeOption(('A' + i).toString(), о.asText())
                        else DisputeOption(о.path("key").asText(('A' + i).toString()), о.path("text").asText(""), о.path("ref").asText("").ifBlank { null })
                    }
                    V2Router.Ответ(
                        201,
                        диспут(
                            disputes.open(
                                проект, тело.path("subject").asText(""), тело.path("type").asText("free"), варианты,
                                тело.path("scene").asText("").ifBlank { null }, тело.path("source").asText("").ifBlank { null }, автор,
                            ),
                        ),
                    )
                }
                method == "POST" && path == "/v2/disputes/from-variants" -> {
                    нуженАвтор("кто заводит диспут")
                    V2Router.Ответ(201, диспут(disputes.fromVariants(проект, автор)))
                }
                method == "POST" && path == "/v2/disputes/from-joint" -> {
                    нуженАвтор("кто заводит сверку")
                    V2Router.Ответ(
                        201,
                        диспут(disputes.fromJoint(проект, тело.path("task").asText(""), тело.path("q").asInt(0), автор)),
                    )
                }
                method == "POST" && прогон.matches(path) -> {
                    нуженАвтор("кто запускает диспут")
                    V2Router.Ответ(200, диспут(disputes.run(проект, прогон.matchEntire(path)!!.groupValues[1], автор)))
                }
                method == "POST" && ответ.matches(path) -> {
                    толькоРП("ответ на диспут")?.let { return it }
                    нуженАвтор("кто решает")
                    V2Router.Ответ(
                        200,
                        диспут(
                            disputes.decide(
                                проект, ответ.matchEntire(path)!!.groupValues[1], тело.path("accept").asBoolean(false),
                                тело.path("reason").asText("").ifBlank { null }, тело.path("choice").asText("").ifBlank { null }, автор,
                            ),
                        ),
                    )
                }
                method == "GET" && диспут.matches(path) ->
                    V2Router.Ответ(200, диспут(disputes.view(проект, диспут.matchEntire(path)!!.groupValues[1])))

                method == "GET" && path == "/v2/delphi" -> {
                    val узел = mapper.createObjectNode()
                    узел.putArray("delphi").also { а -> delphi.list(проект, автор).forEach { а.add(оценка(it)) } }
                    V2Router.Ответ(200, узел)
                }
                method == "POST" && path == "/v2/delphi" -> {
                    нуженАвтор("кто заводит оценку")
                    V2Router.Ответ(
                        201,
                        оценка(
                            delphi.open(
                                проект, тело.path("question").asText(""), тело.path("scale").asText(""),
                                тело.path("unit").asText("").ifBlank { null }, тело.path("target").asText("").ifBlank { null },
                                тело.path("field").asText("").ifBlank { null }, автор,
                            ),
                        ),
                    )
                }
                method == "POST" && шагОценки.matches(path) -> {
                    val (код, шаг) = шагОценки.matchEntire(path)!!.destructured
                    when (шаг) {
                        "estimate" -> {
                            нуженАвтор("кто оценивает")
                            val значение = тело.path("value")
                            require(значение.isNumber || (значение.isTextual && значение.asText().replace(',', '.').toDoubleOrNull() != null)) { "оценка — число" }
                            val число = if (значение.isNumber) значение.asDouble() else значение.asText().replace(',', '.').toDouble()
                            V2Router.Ответ(200, оценка(delphi.estimate(проект, код, автор, число, тело.path("comment").asText("").ifBlank { null })))
                        }
                        "lenses" -> {
                            нуженАвтор("кто спрашивает роли")
                            V2Router.Ответ(200, оценка(delphi.lenses(проект, код, автор)))
                        }
                        "close" -> {
                            толькоРП("закрыть раунд")?.let { return it }
                            нуженАвтор("кто закрывает раунд")
                            V2Router.Ответ(200, оценка(delphi.close(проект, код, автор)))
                        }
                        else -> {
                            толькоРП("перенести итог в запись")?.let { return it }
                            нуженАвтор("кто переносит итог")
                            V2Router.Ответ(200, оценка(delphi.apply(проект, код, автор)))
                        }
                    }
                }
                method == "GET" && оценка.matches(path) ->
                    V2Router.Ответ(200, оценка(delphi.view(проект, оценка.matchEntire(path)!!.groupValues[1], автор)))
                else -> null
            }
        } catch (e: IllegalStateException) {
            V2Router.Ответ(409, mapper.createObjectNode().put("error", e.message ?: "в этом состоянии так нельзя"))
        }
    }

    private fun диспут(в: DisputeView): ObjectNode {
        val у = mapper.createObjectNode()
        у.put("code", в.code).put("subject", в.subject).put("type", в.type).put("stage", в.stage).put("author", в.author)
        в.scene?.let { у.put("scene", it) }
        в.source?.let { у.put("source", it) }
        у.putArray("options").also { а -> в.options.forEach { о -> а.addObject().put("key", о.key).put("text", о.text).also { х -> о.ref?.let { х.put("ref", it) } } } }
        у.putArray("positions").also { а ->
            в.positions.forEach { п -> а.addObject().put("role", п.role).put("role_name", п.roleName).put("option", п.option).put("confidence", п.confidence).put("arguments", п.arguments) }
        }
        в.conductorMode?.let { режим ->
            val в2 = у.putObject("conductor").put("mode", режим)
            в2.putArray("roles").also { а -> в.conductorRoles.forEach { а.add(it) } }
            в.conductorOption?.let { в2.put("option", it) }
            в2.put(
                "words",
                if (режим == "critic") "все роли за один вариант: критик взял сторону «${в.conductorOption}»"
                else "слово двум самым далёким ставкам: ${в.conductorRoles.joinToString(" и ")}",
            )
        }
        у.putArray("rebuttal").also { а -> в.rebuttal.forEach { (роль, текст) -> а.addObject().put("role", роль).put("text", текст) } }
        в.recommendation?.let { р ->
            val с = у.putObject("synthesis")
            с.put("recommendation", р)
            в.confidence?.let { с.put("confidence", it) }
            с.put("summary", в.summary ?: "")
            в.dissent?.let { с.put("dissent", it) }
            с.putArray("signals").also { а -> в.signals.forEach { а.add(it) } }
            с.putArray("rejected").also { а -> в.rejected.forEach { (к, п) -> а.addObject().put("option", к).put("reason", п) } }
        }
        у.putArray("models").also { а -> в.models.forEach { а.add(it) } }
        в.choice?.let { у.put("choice", it) }
        в.verdictReason?.let { у.put("verdict_reason", it) }
        в.decision?.let { у.put("decision", it) }
        в.decidedBy?.let { у.put("decided_by", it) }
        в.decidedAt?.let { у.put("decided_at", it) }
        у.put(
            "words",
            when (в.stage) {
                "awaiting_run" -> "ждёт прогона: роли займут позиции, ведущий даст слово, секретарь сведёт"
                "awaiting_verdict" -> "ждёт вашего ответа: роли советуют «${в.recommendation}»" + (в.confidence?.let { ", уверенность $it из 100" } ?: "")
                "accepted" -> "принято: «${в.choice}»" + (в.decision?.let { " — запись $it" } ?: "")
                else -> "не принято: ${в.verdictReason ?: ""}" + (в.choice?.let { " — выбран «$it»" } ?: "") + (в.decision?.let { ", запись $it" } ?: "")
            },
        )
        return у
    }

    private fun оценка(в: DelphiView): ObjectNode {
        val у = mapper.createObjectNode()
        у.put("code", в.code).put("question", в.question).put("scale", в.scale).put("stage", в.stage).put("applied", в.applied).put("next", в.next)
        в.unit?.let { у.put("unit", it) }
        в.target?.let { у.put("target", it) }
        в.field?.let { у.put("field", it) }
        if (в.result == null) у.putNull("result") else у.put("result", в.result!!)
        if (в.mine == null) у.putNull("mine") else у.put("mine", в.mine!!)
        у.putArray("rounds").also { а ->
            в.rounds.forEach { р ->
                val х = а.addObject().put("n", р.n).put("count", р.count).put("ai_count", р.aiCount).put("closed", р.closed)
                р.median?.let { х.put("median", it) }
                р.q1?.let { х.put("q1", it) }
                р.q3?.let { х.put("q3", it) }
                х.putArray("values").also { в2 -> р.values.forEach { в2.add(it) } }
                х.putArray("comments").also { в2 -> р.comments.forEach { в2.add(it) } }
            }
        }
        return у
    }
}
