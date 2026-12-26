// Транспорт OpenRouter: поток SSE в формате OpenAI собирается в ответ —
// аргументы инструмента-итога кусками, учёт с суммой в долларах; ошибка в
// потоке — отказ; цикл инструментов отдаёт результаты сообщениями `tool`.
package orbita.ai

import com.fasterxml.jackson.databind.ObjectMapper
import orbita.ai.api.ProviderUnavailable
import orbita.ai.api.Tool
import orbita.ai.api.ToolHandler
import orbita.ai.internal.OpenRouterPrices
import orbita.ai.internal.OpenRouterTransport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class OpenRouterTest {
    private val mapper = ObjectMapper()

    private fun поток(vararg куски: String) = куски.joinToString("\n\n") { "data: $it" } + "\n\ndata: [DONE]\n"

    @Test
    fun `итог по схеме собирается из кусков аргументов, стоимость — из учёта`() {
        val тела = mutableListOf<String>()
        val т = OpenRouterTransport(mapper, key = "ключ", defaultModel = "anthropic/модель", отправка = { тело ->
            тела += тело
            ": OPENROUTER PROCESSING\n\n" + поток(
                """{"model":"anthropic/модель","choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"orbita_result","arguments":"{\"a\":"}}]}}]}""",
                """{"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"1}"}}]},"finish_reason":"tool_calls"}]}""",
                """{"choices":[],"usage":{"prompt_tokens":120,"completion_tokens":8,"cost":0.0031}}""",
            )
        })
        val ответ = т.ask("промпт", null, 500, mapper.readTree("""{"type":"object"}"""))
        assertEquals("""{"a":1}""", ответ.text)
        assertEquals(120, ответ.tokensIn); assertEquals(8, ответ.tokensOut)
        assertEquals(0.0031, ответ.costUsd)
        val тело = mapper.readTree(тела.single())
        assertEquals("anthropic/модель", тело.path("model").asText())
        assertTrue(тело.path("usage").path("include").asBoolean(), "учёт с суммой запрошен")
        assertEquals("orbita_result", тело.path("tool_choice").path("function").path("name").asText())
        assertEquals(500, тело.path("max_tokens").asInt())
    }

    @Test
    fun `ошибка в потоке — отказ провайдера, обрыв по потолку — названная ошибка`() {
        val ошибка = OpenRouterTransport(mapper, key = "ключ", defaultModel = "м", отправка = { поток("""{"error":{"message":"перегрузка"}}""") })
        assertFailsWith<ProviderUnavailable> { ошибка.ask("п", null, null, null) }
        val обрыв = OpenRouterTransport(mapper, key = "ключ", defaultModel = "м", отправка = {
            поток("""{"choices":[{"delta":{"content":"{\"a\":"},"finish_reason":"length"}]}""")
        })
        val e = assertFailsWith<IllegalStateException> { обрыв.ask("п", null, null, null) }
        assertTrue(e.message!!.contains("потолка"))
    }

    @Test
    fun `без ключа или без модели — канал не настроен, а не пустой ответ`() {
        assertFailsWith<ProviderUnavailable> { OpenRouterTransport(mapper, key = null, defaultModel = "м").ask("п", null, null, null) }
        val e = assertFailsWith<ProviderUnavailable> { OpenRouterTransport(mapper, key = "к", defaultModel = null).ask("п", null, null, null) }
        assertTrue(e.message!!.contains("ORBITA_AI_MODEL"))
    }

    @Test
    fun `цикл инструментов — вызов знания, результат сообщением tool, затем итог, стоимость суммируется`() {
        val тела = mutableListOf<String>()
        val т = OpenRouterTransport(mapper, key = "ключ", defaultModel = "м", отправка = { тело ->
            тела += тело
            if (тела.size == 1) поток(
                """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"k1","function":{"name":"term","arguments":"{\"q\":\"КА\"}"}}]},"finish_reason":"tool_calls"}]}""",
                """{"choices":[],"usage":{"prompt_tokens":10,"completion_tokens":2,"cost":0.01}}""",
            ) else поток(
                """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"k2","function":{"name":"orbita_result","arguments":"{\"ok\":true}"}}]},"finish_reason":"tool_calls"}]}""",
                """{"choices":[],"usage":{"prompt_tokens":20,"completion_tokens":3,"cost":0.02}}""",
            )
        })
        val инструмент = Tool("term", "термин", mapper.readTree("""{"type":"object"}"""))
        val ответ = т.askWithTools("п", null, null, mapper.readTree("""{"type":"object"}"""), listOf(инструмент),
            ToolHandler { _, вход -> mapper.createObjectNode().put("нашёл", вход.path("q").asText()) })
        assertEquals("""{"ok":true}""", ответ.text)
        assertEquals(30, ответ.tokensIn)
        assertEquals(0.03, ответ.costUsd!!, 1e-9)
        val второй = mapper.readTree(тела[1]).path("messages")
        assertEquals("tool", второй.last().path("role").asText())
        assertEquals("k1", второй.last().path("tool_call_id").asText())
        assertTrue(второй.last().path("content").asText().contains("КА"))
    }

    @Test
    fun `цены из перечня моделей — доллары за токен переводятся в доллары за миллион`() {
        val цены = OpenRouterPrices(mapper, "http://не-используется", читать = {
            """{"data":[{"id":"anthropic/a","pricing":{"prompt":"0.000003","completion":"0.000015"}},{"id":"битая","pricing":{}}]}"""
        })
        val ц = цены.of("anthropic/a")!!
        assertEquals(3.0, ц.inPerMtok, 1e-9); assertEquals(15.0, ц.outPerMtok, 1e-9)
        assertEquals(null, цены.of("битая"))
    }
}
