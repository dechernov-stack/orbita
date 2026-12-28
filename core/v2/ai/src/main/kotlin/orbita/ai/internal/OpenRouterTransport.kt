// Транспорт через OpenRouter (решение владельца 26.12: «подключаем OpenRouter
// и переключаем модели»).
//
// Один ключ — модели разных компаний: имя модели вида `anthropic/…`,
// `openai/…`, `google/…`. Это и переключение модели без нового транспорта, и
// опора будущего диспута «две компании на вопрос».
//
// Протокол совместим с OpenAI Chat Completions. Ответ читается ПОТОКОМ, как у
// прямого канала: долгий разбор документа на тихом соединении рвётся. Формат
// ответа держит вызов инструмента `orbita_result` со схемой (tool_choice
// обязателен) — тот же приём, что у прямого канала, поэтому разбор ответа у
// вызывающих не меняется. Стоимость вызова провайдер отдаёт в учёте ответа
// (`usage.cost`, запрошен `usage.include`): бюджет берёт её как есть.
package orbita.ai.internal

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode
import orbita.ai.api.Answer
import orbita.ai.api.ChannelNotConfigured
import orbita.ai.api.ProviderUnavailable
import orbita.ai.api.Tool
import orbita.ai.api.ToolHandler
import orbita.ai.api.ToolTransport
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

private fun env(имя: String): String? = System.getenv(имя)?.takeIf { it.isNotBlank() }

class OpenRouterTransport(
    private val mapper: ObjectMapper = ObjectMapper(),
    private val key: String? = env("ORBITA_AI_KEY"),
    private val base: String = (env("ORBITA_AI_URL") ?: DEFAULT_URL).trimEnd('/'),
    /** Модель по умолчанию — обязательна: имена моделей OpenRouter меняются, угадывать их в коде нельзя. */
    private val defaultModel: String? = env("ORBITA_AI_MODEL"),
    private val maxTokens: Int = env("ORBITA_AI_MAX_TOKENS")?.toIntOrNull() ?: 16000,
    private val client: HttpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build(),
    /** Отправка тела и получение потока SSE — подменяется в тестах. */
    private val отправка: ((String) -> String)? = null,
) : ToolTransport {

    companion object {
        const val DEFAULT_URL = "https://openrouter.ai/api/v1"
        private const val ИНСТРУМЕНТ = "orbita_result"
        private const val ПОТОЛОК_ХОДОВ = 16
    }

    val model: String get() = defaultModel.orEmpty()

    override fun ask(prompt: String, model: String?, maxTokens: Int?, schema: JsonNode?): Answer {
        val ключ = ключ()
        val модель = модель(model)
        val сообщения = mapper.createArrayNode()
        сообщения.addObject().put("role", "user").put("content", prompt)
        val тело = тело(модель, maxTokens, сообщения)
        if (schema != null) {
            инструменты(тело, schema, emptyList())
            тело.putObject("tool_choice").put("type", "function").putObject("function").put("name", ИНСТРУМЕНТ)
        }
        val ход = собрать(отправить(ключ, тело), модель)
        if (ход.finish == "length") обрыв(ход.tokensOut)
        val итог = ход.calls.firstOrNull { it.name == ИНСТРУМЕНТ }?.arguments ?: ход.text
        if (итог.isBlank()) throw ProviderUnavailable("провайдер вернул пустой ответ")
        return Answer(итог, ход.model, ход.tokensIn, ход.tokensOut, costUsd = ход.cost)
    }

    override fun askWithTools(
        prompt: String,
        model: String?,
        maxTokens: Int?,
        schema: JsonNode?,
        tools: List<Tool>,
        handler: ToolHandler,
    ): Answer {
        val ключ = ключ()
        val модель = модель(model)
        val сообщения = mapper.createArrayNode()
        сообщения.addObject().put("role", "user").put("content", prompt)
        var вход = 0
        var выход = 0
        var стоимость: Double? = null
        var имя = модель
        repeat(ПОТОЛОК_ХОДОВ) {
            val тело = тело(модель, maxTokens, сообщения)
            инструменты(тело, schema, tools)
            // Каждый ход модель обязана позвать инструмент: знание либо итог.
            тело.put("tool_choice", "required")
            val ход = собрать(отправить(ключ, тело), модель)
            имя = ход.model
            вход += ход.tokensIn ?: 0
            выход += ход.tokensOut ?: 0
            ход.cost?.let { стоимость = (стоимость ?: 0.0) + it }
            if (ход.finish == "length") обрыв(выход)
            ход.calls.firstOrNull { it.name == ИНСТРУМЕНТ }?.let { return Answer(it.arguments, имя, вход, выход, costUsd = стоимость) }
            if (ход.calls.isEmpty()) {
                if (ход.text.isBlank()) throw ProviderUnavailable("провайдер вернул пустой ответ")
                return Answer(ход.text, имя, вход, выход, costUsd = стоимость)
            }
            // Ход модели — в историю; результаты инструментов — сообщениями `tool`.
            val ассистент = сообщения.addObject().put("role", "assistant")
            if (ход.text.isNotBlank()) ассистент.put("content", ход.text) else ассистент.putNull("content")
            val вызовы = ассистент.putArray("tool_calls")
            ход.calls.forEach { в ->
                вызовы.addObject().put("id", в.id).put("type", "function")
                    .putObject("function").put("name", в.name).put("arguments", в.arguments.ifBlank { "{}" })
            }
            ход.calls.forEach { в ->
                val аргументы = runCatching { mapper.readTree(в.arguments.ifBlank { "{}" }) }.getOrDefault(mapper.createObjectNode())
                val результат = runCatching { handler.call(в.name, аргументы) }
                    .getOrElse { mapper.createObjectNode().put("error", "инструмент «${в.name}» отказал: ${it.message}") }
                сообщения.addObject().put("role", "tool").put("tool_call_id", в.id)
                    .put("content", mapper.writeValueAsString(результат))
            }
        }
        throw IllegalStateException("модель не отдала ответ за $ПОТОЛОК_ХОДОВ ходов с инструментами")
    }

    private fun модель(явная: String?): String = явная?.takeIf { it.isNotBlank() } ?: defaultModel
        ?: throw ChannelNotConfigured("канал OpenRouter не настроен: нет ORBITA_AI_MODEL — назовите модель по умолчанию, например «компания/модель»")

    private fun ключ(): String = key?.takeIf { it.isNotBlank() }
        ?: throw ChannelNotConfigured(
            "канал OpenRouter не настроен: нет ORBITA_AI_KEY. Живые вызовы недоступны — работайте пакетом либо задайте ключ",
        )

    private fun тело(модель: String, потолок: Int?, сообщения: ArrayNode): ObjectNode {
        val тело = mapper.createObjectNode()
        тело.put("model", модель)
        тело.put("max_tokens", потолок ?: maxTokens)
        тело.put("stream", true)
        тело.set<JsonNode>("messages", сообщения.deepCopy())
        // Учёт с суммой в долларах — последним куском потока.
        тело.putObject("usage").put("include", true)
        return тело
    }

    private fun инструменты(тело: ObjectNode, schema: JsonNode?, tools: List<Tool>) {
        val набор = тело.putArray("tools")
        if (schema != null) {
            набор.addObject().put("type", "function").putObject("function")
                .put("name", ИНСТРУМЕНТ)
                .put("description", "Вернуть ИТОГОВЫЙ результат строго по схеме — один раз, когда всё собрано")
                .set<JsonNode>("parameters", schema)
        }
        tools.forEach { и ->
            набор.addObject().put("type", "function").putObject("function")
                .put("name", и.name).put("description", и.description).set<JsonNode>("parameters", и.inputSchema)
        }
    }

    private fun обрыв(токенов: Int?): Nothing = throw IllegalStateException(
        "ответ оборван бюджетом: модель дошла до потолка в ${токенов ?: "?"} токенов. " +
            "Поднимите ORBITA_AI_MAX_TOKENS либо разбирайте документ по частям",
    )

    private fun отправить(ключ: String, тело: JsonNode): String {
        отправка?.let { return it(mapper.writeValueAsString(тело)) }
        val запрос = HttpRequest.newBuilder(URI.create("$base/chat/completions"))
            .header("content-type", "application/json")
            .header("authorization", "Bearer $ключ")
            .header("x-title", "Orbita")
            .timeout(Duration.ofMinutes(15))
            .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(тело)))
            .build()
        val ответ = try {
            client.send(запрос, HttpResponse.BodyHandlers.ofString())
        } catch (e: Exception) {
            throw ProviderUnavailable("провайдер прервал поток: ${e.message}")
        }
        if (ответ.statusCode() == 429 || ответ.statusCode() >= 500) {
            throw ProviderUnavailable("провайдер перегружен (${ответ.statusCode()})")
        }
        if (ответ.statusCode() == 402) {
            throw IllegalStateException("OpenRouter отказал (402): на счёте ключа нет средств — пополните его")
        }
        if (ответ.statusCode() != 200) {
            throw IllegalStateException("провайдер отказал (${ответ.statusCode()}): " + ответ.body().take(400))
        }
        return ответ.body()
    }

    internal data class Вызов(val id: String, val name: String, val arguments: String)

    internal data class Ход(
        val text: String,
        val calls: List<Вызов>,
        val model: String,
        val tokensIn: Int?,
        val tokensOut: Int?,
        val cost: Double?,
        val finish: String,
    )

    /**
     * Поток SSE → ход: текст, вызовы инструментов (их аргументы приходят
     * кусками по индексу), учёт и причина остановки. Строки-комментарии
     * `: OPENROUTER PROCESSING` держат соединение и пропускаются. Ошибка в
     * потоке — отказ провайдера, а не пустой ответ.
     */
    internal fun собрать(поток: String, модель: String): Ход {
        val текст = StringBuilder()
        val вызовы = sortedMapOf<Int, Triple<StringBuilder, StringBuilder, StringBuilder>>()
        var имя = модель
        var вход: Int? = null
        var выход: Int? = null
        var стоимость: Double? = null
        var причина = ""
        поток.lineSequence().forEach { строка ->
            if (!строка.startsWith("data:")) return@forEach
            val данные = строка.removePrefix("data:").trim()
            if (данные.isEmpty() || данные == "[DONE]") return@forEach
            val узел = runCatching { mapper.readTree(данные) }.getOrNull() ?: return@forEach
            if (узел.has("error")) {
                throw ProviderUnavailable("провайдер прервал поток: " + узел.path("error").path("message").asText(узел.path("error").toString()))
            }
            узел.path("model").asText("").takeIf { it.isNotBlank() }?.let { имя = it }
            узел.path("usage").takeIf { it.isObject }?.let { у ->
                у.path("prompt_tokens").takeIf { it.isNumber }?.let { вход = it.asInt() }
                у.path("completion_tokens").takeIf { it.isNumber }?.let { выход = it.asInt() }
                у.path("cost").takeIf { it.isNumber }?.let { стоимость = it.asDouble() }
            }
            узел.path("choices").forEach { выбор ->
                val дельта = выбор.path("delta")
                дельта.path("content").takeIf { it.isTextual }?.let { текст.append(it.asText()) }
                дельта.path("tool_calls").forEach { в ->
                    val номер = в.path("index").asInt(вызовы.size)
                    val (id, имяВызова, аргументы) = вызовы.getOrPut(номер) { Triple(StringBuilder(), StringBuilder(), StringBuilder()) }
                    в.path("id").asText("").takeIf { it.isNotBlank() }?.let { id.setLength(0); id.append(it) }
                    в.path("function").path("name").asText("").takeIf { it.isNotBlank() }?.let { имяВызова.setLength(0); имяВызова.append(it) }
                    в.path("function").path("arguments").takeIf { it.isTextual }?.let { аргументы.append(it.asText()) }
                }
                выбор.path("finish_reason").asText("").takeIf { it.isNotBlank() && it != "null" }?.let { причина = it }
            }
        }
        return Ход(
            текст.toString(),
            вызовы.values.map { (id, имяВызова, аргументы) -> Вызов(id.toString(), имяВызова.toString(), аргументы.toString()) },
            имя, вход, выход, стоимость, причина,
        )
    }
}
