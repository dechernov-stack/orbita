// Цены моделей — данные, не код (ЗАДАНИЕ-СЛЕДУЮЩИЙ-ШАГ-И-БЮДЖЕТ, Б1).
//
// Два источника, оба вне репозитория: перечень моделей OpenRouter (у каждой
// цена за токен входа и выхода — провайдер ведёт её сам) и окружение стенда
// `ORBITA_AI_PRICES` — для прямого канала и как поправка поверх OpenRouter.
// Чисел в коде нет: модель без цены — «цена не задана», а не ноль.
package orbita.ai.internal

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/** Цена модели в долларах за миллион токенов. */
data class Price(val inPerMtok: Double, val outPerMtok: Double) {
    fun usd(tokensIn: Int, tokensOut: Int): Double = (tokensIn * inPerMtok + tokensOut * outPerMtok) / 1_000_000.0
}

fun interface Prices {
    /** Все известные цены: модель → цена. */
    fun all(): Map<String, Price>

    fun of(model: String): Price? = all()[model]

    /** Самая дорогая известная цена — для модели без цены: лучше переоценить, чем пропустить. */
    fun ceiling(): Price? = all().values.maxByOrNull { it.inPerMtok + it.outPerMtok }

    companion object {
        /**
         * `ORBITA_AI_PRICES` — JSON: `{"модель": [вход, выход]}` в долларах за
         * миллион токенов. Пусто или битое — цен нет (и это видно в бюджете).
         */
        fun fromJson(mapper: ObjectMapper, json: String?): Prices {
            val цены = runCatching {
                val узел = mapper.readTree(json?.takeIf { it.isNotBlank() } ?: "{}")
                узел.fields().asSequence().mapNotNull { (модель, пара) ->
                    val вход = пара.path(0).takeIf { it.isNumber }?.asDouble()
                    val выход = пара.path(1).takeIf { it.isNumber }?.asDouble()
                    if (вход == null || выход == null) null else модель to Price(вход, выход)
                }.toMap()
            }.getOrDefault(emptyMap())
            return Prices { цены }
        }

        /** Сначала явные цены стенда, затем остальные источники по порядку. */
        fun layered(vararg слои: Prices): Prices = Prices {
            слои.reversed().fold(emptyMap()) { итог, слой -> итог + слой.all() }
        }
    }
}

/**
 * Цены из перечня моделей OpenRouter (`GET /models`): `pricing.prompt` и
 * `pricing.completion` — доллары за ОДИН токен строкой. Перечень читается
 * лениво и держится несколько часов; провайдер недоступен — цен из него нет,
 * прежний перечень остаётся в силе.
 */
class OpenRouterPrices(
    private val mapper: ObjectMapper,
    private val url: String,
    private val ttl: Duration = Duration.ofHours(6),
    private val читать: (() -> String)? = null,
    private val client: HttpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build(),
) : Prices {
    @Volatile private var цены: Map<String, Price> = emptyMap()
    @Volatile private var когда: Long = 0

    override fun all(): Map<String, Price> {
        val сейчас = System.currentTimeMillis()
        if (цены.isEmpty() || сейчас - когда > ttl.toMillis()) {
            runCatching { разобрать(mapper.readTree(загрузить())) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let {
                цены = it
                когда = сейчас
            }
        }
        return цены
    }

    private fun загрузить(): String {
        читать?.let { return it() }
        val запрос = HttpRequest.newBuilder(URI.create(url.trimEnd('/') + "/models"))
            .timeout(Duration.ofSeconds(20)).GET().build()
        return client.send(запрос, HttpResponse.BodyHandlers.ofString()).body()
    }

    internal fun разобрать(ответ: JsonNode): Map<String, Price> =
        ответ.path("data").mapNotNull { м ->
            val вход = м.path("pricing").path("prompt").asText("").toDoubleOrNull()
            val выход = м.path("pricing").path("completion").asText("").toDoubleOrNull()
            val имя = м.path("id").asText("")
            if (имя.isBlank() || вход == null || выход == null) null
            else имя to Price(вход * 1_000_000.0, выход * 1_000_000.0)
        }.toMap()
}
