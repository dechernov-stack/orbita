// Ненастроенный канал (репетиция 28.12, Н1): нет ключа или модели — это
// состояние стенда, а не минуты. Обёртка с повторами отдаёт его с первой
// попытки, перегрузку по-прежнему повторяет; признак «канал настроен»
// читается из окружения стенда.
package orbita.ai

import com.fasterxml.jackson.databind.ObjectMapper
import orbita.ai.api.AiFactory
import orbita.ai.api.Answer
import orbita.ai.api.ChannelNotConfigured
import orbita.ai.api.ProviderUnavailable
import orbita.ai.api.ToolHandler
import orbita.ai.internal.HttpTransport
import orbita.ai.internal.OpenRouterTransport
import orbita.ai.internal.RetryingTransport
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChannelConfigTest {

    @Test
    fun `нет ключа — отказ с первой попытки, без пауз`() {
        val паузы = mutableListOf<Long>()
        val канал = RetryingTransport(OpenRouterTransport(ObjectMapper(), key = null, defaultModel = "м"), спать = { паузы += it })
        val отказ = assertFailsWith<ChannelNotConfigured> { канал.ask("вопрос", null, null, null) }
        assertTrue(отказ.message!!.contains("ORBITA_AI_KEY"), отказ.message)
        assertTrue(паузы.isEmpty(), "ненастроенный канал не ждут: $паузы")
        assertFalse(отказ.message!!.contains("попыток"), "повторов не было")
    }

    @Test
    fun `разбор с инструментами без ключа — тоже с первой попытки`() {
        val паузы = mutableListOf<Long>()
        val канал = RetryingTransport(HttpTransport(ObjectMapper(), key = null), спать = { паузы += it })
        assertFailsWith<ChannelNotConfigured> {
            канал.askWithTools("вопрос", null, null, null, emptyList(), ToolHandler { _, _ -> ObjectMapper().createObjectNode() })
        }
        assertTrue(паузы.isEmpty(), "разбор документа не ждёт ненастроенный канал: $паузы")
    }

    @Test
    fun `перегрузка по-прежнему повторяется`() {
        var вызовов = 0
        val канал = RetryingTransport({ _, _, _, _ ->
            вызовов++
            if (вызовов < 3) throw ProviderUnavailable("провайдер перегружен (529)")
            Answer("ок", "м", 1, 1)
        }, спать = {})
        assertEquals("ок", канал.ask("вопрос", null, null, null).text)
        assertEquals(3, вызовов)
    }

    @Test
    fun `канал настроен — ключ есть, у OpenRouter названа модель`() {
        fun env(vararg пары: Pair<String, String>) = { имя: String -> mapOf(*пары)[имя] }
        assertFalse(AiFactory.configured(env()), "пустой стенд")
        assertTrue(AiFactory.configured(env("ORBITA_AI_KEY" to "к")), "прямой канал: модель по умолчанию есть")
        assertFalse(AiFactory.configured(env("ORBITA_AI_KEY" to "к", "ORBITA_AI_PROVIDER" to "openrouter")), "OpenRouter без модели")
        assertTrue(AiFactory.configured(env("ORBITA_AI_KEY" to "к", "ORBITA_AI_PROVIDER" to "openrouter", "ORBITA_AI_MODEL" to "a/b")))
        assertFalse(AiFactory.configured(env("ORBITA_AI_KEY" to " ")), "пробел — не ключ")
    }
}
