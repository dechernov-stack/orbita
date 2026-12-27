// Служба вызовов: журнал и кэш по отпечатку.
//
// Правило владельца: один живой вызов на версию документа. Отсюда кэш не
// «оптимизация», а закон: повтор того же промпта в том же проекте
// возвращает записанный ответ и не звонит. Запись вызова живёт сущностью
// проекта — по журналу видно, за что заплачено и что пришло из кэша.
//
// Бюджет (ЗАДАНИЕ-СЛЕДУЮЩИЙ-ШАГ-И-БЮДЖЕТ, часть Б): эта служба — единственная
// дверь к транспорту. Живой вызов проходит пропуск бюджета ДО сети, у записи
// журнала — стоимость и её источник; модель берётся по виду вызова, если
// виду она назначена. Сторож обхода — BudgetDoorTest.
package orbita.ai.internal

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import orbita.ai.api.Answer
import orbita.ai.api.AiService
import orbita.ai.api.CallRecord
import orbita.ai.api.Transport
import orbita.kernel.api.Area
import orbita.kernel.api.Channel
import orbita.kernel.api.EntityStore
import orbita.kernel.api.Provenance
import java.time.OffsetDateTime

class JournalService(
    private val store: EntityStore,
    private val transport: Transport,
    private val mapper: ObjectMapper = ObjectMapper(),
    /** Бюджет проекта; null — без лимита (тесты и стенд без бюджета). */
    private val budget: orbita.ai.api.Budget? = null,
) : AiService {

    override fun modelFor(kind: String): String? = budget?.modelFor(kind, null)

    override fun admit(project: String, kind: String, prompt: String, maxTokens: Int?) {
        if (cached(project, prompt) != null) return
        budget?.admit(project, kind, prompt.length, maxTokens, budget.modelFor(kind, null))
    }

    override fun ask(
        project: String,
        kind: String,
        prompt: String,
        model: String?,
        maxTokens: Int?,
        schema: JsonNode?,
    ): Answer {
        // Схема — часть ключа кэша: тот же промпт с новой схемой ответа —
        // другой вызов (живой отбой 13.10: схема потребовала requirement_classes,
        // кэш по одному промпту отдал старый ответ без поля).
        val ключ = if (schema != null)
            prompt + "\n[схема ответа: " + orbita.kernel.api.Fingerprints.prompt(schema.toString()) + "]"
        else prompt
        cached(project, ключ)?.let { ответ ->
            // Кэш-попадание — тоже событие журнала: иначе рядом с прогоном,
            // взявшим ответ из кэша, в журнале пусто и событие «потеряно».
            record(project, kind, ключ, ответ)
            return ответ
        }
        val модель = budget?.modelFor(kind, model) ?: model
        budget?.admit(project, kind, ключ.length, maxTokens, модель)
        val ответ = askDetached(prompt, модель, maxTokens, schema)
        record(project, kind, ключ, ответ)
        return ответ
    }

    override fun askWithTools(
        project: String,
        kind: String,
        prompt: String,
        tools: List<orbita.ai.api.Tool>,
        handler: orbita.ai.api.ToolHandler,
        model: String?,
        maxTokens: Int?,
        schema: JsonNode?,
    ): Answer {
        val инструментальный = transport as? orbita.ai.api.ToolTransport
        if (инструментальный == null || tools.isEmpty()) return ask(project, kind, prompt, model, maxTokens, schema)
        // Отпечаток — промпт с именами инструментов: тот же промпт без них — другой вызов.
        val ключ = prompt + "\n[инструменты: " + tools.joinToString(" · ") { it.name } + "]"
        cached(project, ключ)?.let { ответ ->
            record(project, kind, ключ, ответ)
            return ответ
        }
        val модель = budget?.modelFor(kind, model) ?: model
        budget?.admit(project, kind, ключ.length, maxTokens, модель)
        val ответ = замер { инструментальный.askWithTools(prompt, модель, maxTokens, schema, tools, handler) }
        record(project, kind, ключ, ответ)
        return ответ
    }

    override fun cached(project: String, prompt: String): Answer? {
        val отпечаток = отпечатокПромпта(prompt)
        val записанный = store.list(Area.Project(project), "ai_call")
            .firstOrNull { it.doc.path("fingerprint").asText() == отпечаток } ?: return null
        return Answer(
            text = записанный.doc.path("response").asText(""),
            model = записанный.doc.path("model").asText(""),
            tokensIn = записанный.doc.path("tokens_in").takeIf { it.isNumber }?.asInt(),
            tokensOut = записанный.doc.path("tokens_out").takeIf { it.isNumber }?.asInt(),
            cached = true,
            seconds = записанный.doc.path("seconds").takeIf { it.isNumber }?.asDouble(),
        )
    }

    /** Только сеть: ни чтения, ни записи базы — годится для фонового потока. */
    override fun askDetached(prompt: String, model: String?, maxTokens: Int?, schema: JsonNode?): Answer =
        замер { transport.ask(prompt, model, maxTokens, schema) }

    /** Секунды живого вызова — в ответ: журнал пишет их рядом с токенами. */
    private fun замер(вызов: () -> Answer): Answer {
        val начало = System.nanoTime()
        val ответ = вызов()
        return ответ.copy(seconds = Math.round((System.nanoTime() - начало) / 1e7) / 100.0)
    }

    override fun record(project: String, kind: String, prompt: String, answer: Answer) {
        val отпечаток = отпечатокПромпта(prompt)
        val документ = mapper.createObjectNode()
        документ.put("kind", kind)
        документ.put("model", answer.model)
        документ.put("fingerprint", отпечаток)
        документ.put("prompt_chars", prompt.length)
        документ.put("response", answer.text)
        answer.tokensIn?.let { документ.put("tokens_in", it) }
        answer.tokensOut?.let { документ.put("tokens_out", it) }
        answer.seconds?.let { документ.put("seconds", it) }
        документ.put("cached", answer.cached)
        val (стоимость, источник) = budget?.cost(answer)
            ?: (if (answer.cached) 0.0 to "provider" else answer.costUsd?.let { it to "provider" } ?: (null to "prices"))
        стоимость?.let { документ.put("cost_usd", it); документ.put("cost_source", источник) }
        документ.put("at", OffsetDateTime.now().toString())
        val занято = store.list(Area.Project(project), "ai_call").mapNotNull {
            Regex("^AI-(\\d+)$").find(it.code)?.groupValues?.get(1)?.toIntOrNull()
        }
        store.create(
            "AI-%04d".format((занято.maxOrNull() ?: 0) + 1), "ai_call", Area.Project(project), null,
            документ, Provenance(Channel.SERVICE, "служба", fingerprint = отпечаток),
        )
    }

    override fun journal(project: String): List<CallRecord> =
        store.list(Area.Project(project), "ai_call").map {
            CallRecord(
                kind = it.doc.path("kind").asText(""),
                model = it.doc.path("model").asText(""),
                fingerprint = it.doc.path("fingerprint").asText(""),
                tokensIn = it.doc.path("tokens_in").takeIf { т -> т.isNumber }?.asInt(),
                tokensOut = it.doc.path("tokens_out").takeIf { т -> т.isNumber }?.asInt(),
                at = it.doc.path("at").asText(""),
                cached = it.doc.path("cached").asBoolean(false),
                seconds = it.doc.path("seconds").takeIf { т -> т.isNumber }?.asDouble(),
                costUsd = it.doc.path("cost_usd").takeIf { т -> т.isNumber }?.asDouble(),
            )
        }

    /** Отпечаток промпта — общий с записью связного текста (`orbita.kernel.api.Fingerprints`). */
    private fun отпечатокПромпта(prompt: String): String = orbita.kernel.api.Fingerprints.prompt(prompt)
}
