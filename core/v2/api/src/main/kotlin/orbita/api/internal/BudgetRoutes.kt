// Бюджет живых вызовов проекта (ЗАДАНИЕ-СЛЕДУЮЩИЙ-ШАГ-И-БЮДЖЕТ, часть Б).
//
// Домена здесь нет: лимит, расход, остаток, предупреждение и оценку считает
// служба бюджета, маршрут только отдаёт их и принимает решение о лимите.
// Поднимает лимит руководитель проекта (роль `lead`): решение пишется
// строкой истории с причиной.
package orbita.api.internal

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import orbita.ai.api.Budget
import orbita.ai.api.BudgetState
import orbita.ai.api.Estimate
import orbita.api.api.Actor

class BudgetRoutes(
    private val budget: Budget,
    private val mapper: ObjectMapper,
    /** Поставщик моделей стенда — словом для экрана: openrouter · anthropic. */
    private val provider: String = "",
) {

    fun handle(method: String, path: String, query: Map<String, String>, body: String?, actor: Actor?): V2Router.Ответ? =
        when {
            method == "GET" && path == "/v2/ai/budget" -> V2Router.Ответ(200, вид(budget.state(проект(query))))
            method == "GET" && path == "/v2/ai/budget/estimate" -> {
                val п = проект(query)
                val вид = query["kind"]?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("укажите kind — вид вызова")
                val знаков = query["chars"]?.toIntOrNull() ?: throw IllegalArgumentException("укажите chars — длину промпта в знаках")
                V2Router.Ответ(200, оценка(budget.estimate(п, вид, знаков, query["max_tokens"]?.toIntOrNull(), query["model"])))
            }
            method == "POST" && path == "/v2/ai/budget/limit" -> лимит(проект(query), body, actor)
            else -> null
        }

    private fun лимит(проект: String, body: String?, actor: Actor?): V2Router.Ответ {
        if (actor != null && "lead" !in actor.roles) {
            return V2Router.Ответ(
                403,
                mapper.createObjectNode()
                    .put("error", "лимит вызовов поднимает руководитель проекта")
                    .put("what_to_do", "попросите руководителя проекта изменить лимит"),
            )
        }
        val тело = mapper.readTree(body ?: "{}")
        val сумма = тело.path("limit_usd").takeIf { it.isNumber }?.asDouble()
            ?: throw IllegalArgumentException("укажите limit_usd — новый лимит в долларах")
        val кто = actor?.name ?: тело.path("author").asText("").ifBlank { throw IllegalArgumentException("укажите author — кто решил") }
        return V2Router.Ответ(200, вид(budget.setLimit(проект, сумма, тело.path("reason").asText(""), кто)))
    }

    private fun вид(с: BudgetState): ObjectNode {
        val узел = mapper.createObjectNode()
        узел.put("project", с.project)
        узел.put("limit_usd", с.limitUsd).put("spent_usd", с.spentUsd).put("left_usd", с.leftUsd)
        узел.put("percent", Math.round(с.share * 100).toInt())
        узел.put("warning", с.warning)
        узел.put("until", с.until)
        узел.put("unpriced", с.unpriced)
        узел.put("confirm_above_usd", с.confirmAboveUsd)
        // Строка для экрана — словами сервера: клиент денег не считает.
        узел.put(
            "words",
            "вызовы ИИ: ${деньги(с.spentUsd)} из ${деньги(с.limitUsd)} до ${с.until}, осталось ${деньги(с.leftUsd)}" +
                (if (с.unpriced > 0) " · без цены ${с.unpriced}" else ""),
        )
        узел.put("provider", provider)
        узел.put("default_model", с.defaultModel)
        узел.putObject("models_by_kind").also { м -> с.modelsByKind.forEach { (к, в) -> м.put(к, в) } }
        узел.putObject("by_kind").also { м -> с.byKind.forEach { (к, в) -> м.put(к, в) } }
        val история = узел.putArray("history")
        с.history.forEach { и ->
            история.addObject().put("at", и.at).put("by", и.by).put("to_usd", и.toUsd).put("reason", и.reason)
                .also { у -> и.fromUsd?.let { у.put("from_usd", it) } }
        }
        return узел
    }

    private fun оценка(о: Estimate): JsonNode = mapper.createObjectNode()
        .put("model", о.model).put("tokens_in", о.tokensIn).put("tokens_out", о.tokensOut)
        .put("price_source", о.priceSource)
        .also { у -> if (о.usd == null) у.putNull("usd") else у.put("usd", о.usd) }
        .put("words", о.usd?.let { "≈ ${деньги(it)}" } ?: "цена модели не известна")

    private fun проект(query: Map<String, String>): String =
        query["project"]?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("укажите project")

    companion object {
        fun деньги(x: Double): String = "%.2f $".format(java.util.Locale.ROOT, x)

        /** Отказ бюджета телом ответа: слова, оценка и состояние — экран показывает, решает человек. */
        fun отказ(mapper: ObjectMapper, слова: String, о: Estimate, с: BudgetState, подтвердить: Boolean): ObjectNode {
            val узел = mapper.createObjectNode()
            узел.put("error", слова)
            узел.put("budget_confirm", подтвердить)
            узел.put("estimate_usd", о.usd ?: 0.0).put("model", о.model)
            узел.put("spent_usd", с.spentUsd).put("limit_usd", с.limitUsd).put("left_usd", с.leftUsd)
            узел.put(
                "what_to_do",
                if (подтвердить) "повторите запрос с budget_confirmed=1, если вызов нужен"
                else "поднимите лимит (руководитель проекта) или работайте пакетом",
            )
            return узел
        }
    }
}
