// Бюджет живых вызовов проекта (ЦЕЛЬ-ВЕДЕНИЕ-ЗА-РУКУ, решение владельца
// 26.12: 50 $ на проект до KDP-B; ЗАДАНИЕ-СЛЕДУЮЩИЙ-ШАГ-И-БЮДЖЕТ, часть Б).
//
// Израсходовано — сумма `cost_usd` журнала `ai_call` проекта без кэша. У
// записи старше этой доработки стоимости нет: она считается по токенам и
// ценам на лету и помечается «пересчитано» — журнал задним числом не
// переписывается. Вызов без цены и без токенов в сумму не входит, но
// считается строкой `unpriced`: человек видит, что сумма неполная.
//
// Пропуск вызова — до сети: оценка (промпт → токены входа, потолок ответа →
// токены выхода, × цена модели) против остатка. После 80 % лимита дорогой
// вызов идёт только с согласия руководителя в этом же запросе.
package orbita.ai.internal

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import orbita.ai.api.Answer
import orbita.ai.api.Budget
import orbita.ai.api.BudgetConfirmationNeeded
import orbita.ai.api.BudgetConsent
import orbita.ai.api.BudgetRefused
import orbita.ai.api.BudgetState
import orbita.ai.api.Estimate
import orbita.ai.api.LimitChange
import orbita.kernel.api.Area
import orbita.kernel.api.Channel
import orbita.kernel.api.EntityStore
import orbita.kernel.api.Provenance
import java.time.OffsetDateTime
import kotlin.math.ceil

/** Настройки бюджета и моделей — окружением стенда, с умолчаниями решения владельца. */
data class BudgetConfig(
    val defaultLimitUsd: Double = 50.0,
    val until: String = "KDP-B",
    val warnShare: Double = 0.8,
    val confirmAboveUsd: Double = 1.0,
    /** Потолок ответа, если вызов его не назвал: тот же, что у транспорта. */
    val defaultMaxTokens: Int = 16000,
    /** Модель транспорта по умолчанию — для оценки вызова без явной модели. */
    val defaultModel: String = "",
    /** Модели по видам вызова: `ORBITA_AI_MODELS="read_document=anthropic/…;synthesis=openai/…"`. */
    val modelsByKind: Map<String, String> = emptyMap(),
    /** Знаков промпта на токен — с запасом в сторону переоценки (кириллица дробится мельче латиницы). */
    val charsPerToken: Double = 2.5,
) {
    companion object {
        private fun env(имя: String): String? = System.getenv(имя)?.takeIf { it.isNotBlank() }

        fun fromEnv(defaultModel: String): BudgetConfig = BudgetConfig(
            defaultLimitUsd = env("ORBITA_AI_BUDGET_USD")?.toDoubleOrNull() ?: 50.0,
            confirmAboveUsd = env("ORBITA_AI_CONFIRM_ABOVE_USD")?.toDoubleOrNull() ?: 1.0,
            defaultMaxTokens = env("ORBITA_AI_MAX_TOKENS")?.toIntOrNull() ?: 16000,
            defaultModel = defaultModel,
            modelsByKind = models(env("ORBITA_AI_MODELS")),
        )

        /** `вид=модель;вид=модель` (разделитель `;` или `,`): пустые и битые пары пропускаются. */
        fun models(строка: String?): Map<String, String> =
            строка.orEmpty().split(';', ',').mapNotNull { пара ->
                val (вид, модель) = пара.split('=', limit = 2).map { it.trim() }.takeIf { it.size == 2 } ?: return@mapNotNull null
                if (вид.isBlank() || модель.isBlank()) null else вид to модель
            }.toMap()
    }
}

class ProjectBudget(
    private val store: EntityStore,
    private val prices: Prices,
    private val config: BudgetConfig,
    private val mapper: ObjectMapper = ObjectMapper(),
) : Budget {

    override fun modelFor(kind: String, explicit: String?): String? =
        explicit?.takeIf { it.isNotBlank() } ?: config.modelsByKind[kind]

    override fun cost(answer: Answer): Pair<Double?, String> {
        if (answer.cached) return 0.0 to "provider"
        answer.costUsd?.let { return it to "provider" }
        val вход = answer.tokensIn ?: 0
        val выход = answer.tokensOut ?: 0
        if (answer.tokensIn == null && answer.tokensOut == null) return null to "prices"
        prices.of(answer.model)?.let { return it.usd(вход, выход) to "prices" }
        prices.ceiling()?.let { return it.usd(вход, выход) to "ceiling" }
        return null to "prices"
    }

    override fun estimate(project: String, kind: String, promptChars: Int, maxTokens: Int?, model: String?): Estimate {
        val модель = modelFor(kind, model) ?: config.defaultModel
        val вход = ceil(promptChars / config.charsPerToken).toInt()
        val выход = maxTokens ?: config.defaultMaxTokens
        val своя = prices.of(модель)
        val цена = своя ?: prices.ceiling()
        return Estimate(
            model = модель, tokensIn = вход, tokensOut = выход,
            usd = цена?.usd(вход, выход),
            priceSource = when {
                своя != null -> "prices"
                цена != null -> "ceiling"
                else -> "none"
            },
        )
    }

    override fun admit(project: String, kind: String, promptChars: Int, maxTokens: Int?, model: String?) {
        val сейчас = state(project)
        val оценка = estimate(project, kind, promptChars, maxTokens, model)
        // Цены не знает никто: оценить нельзя, поэтому держит только сам лимит.
        val сумма = оценка.usd ?: 0.0
        if (сейчас.spentUsd + сумма > сейчас.limitUsd) {
            throw BudgetRefused(
                "вызов ≈ ${деньги(сумма)}, осталось ${деньги(сейчас.leftUsd)} из ${деньги(сейчас.limitUsd)}: " +
                    "в сеть он не ушёл. Поднять лимит может руководитель проекта",
                оценка, сейчас,
            )
        }
        if (сейчас.warning && сумма > config.confirmAboveUsd && !BudgetConsent.given()) {
            throw BudgetConfirmationNeeded(
                "израсходовано ${деньги(сейчас.spentUsd)} из ${деньги(сейчас.limitUsd)}; " +
                    "этот вызов ≈ ${деньги(сумма)} (${оценка.model}). Подтвердите, что он нужен",
                оценка, сейчас,
            )
        }
    }

    override fun state(project: String): BudgetState {
        val область = Area.Project(project)
        val бюджет = проект(project)?.doc?.path("ai_budget")
        val лимит = бюджет?.path("limit_usd")?.takeIf { it.isNumber }?.asDouble() ?: config.defaultLimitUsd
        val поВидам = linkedMapOf<String, Double>()
        var без = 0
        store.list(область, "ai_call").forEach { запись ->
            val д = запись.doc
            if (д.path("cached").asBoolean(false)) return@forEach
            val сумма = д.path("cost_usd").takeIf { it.isNumber }?.asDouble() ?: пересчёт(д)
            if (сумма == null) {
                без += 1
                return@forEach
            }
            val вид = д.path("kind").asText("").ifBlank { д.path("package_kind").asText("—") }
            поВидам[вид] = (поВидам[вид] ?: 0.0) + сумма
        }
        val израсходовано = поВидам.values.sum()
        val доля = if (лимит > 0) израсходовано / лимит else 1.0
        return BudgetState(
            project = project,
            limitUsd = лимит,
            spentUsd = округлить(израсходовано),
            leftUsd = округлить(maxOf(0.0, лимит - израсходовано)),
            share = доля,
            warning = доля >= config.warnShare,
            until = бюджет?.path("until")?.asText("")?.ifBlank { null } ?: config.until,
            byKind = поВидам.mapValues { округлить(it.value) },
            unpriced = без,
            confirmAboveUsd = config.confirmAboveUsd,
            defaultModel = config.defaultModel,
            modelsByKind = config.modelsByKind,
            history = бюджет?.path("history")?.map { с ->
                LimitChange(
                    at = с.path("at").asText(""), by = с.path("by").asText(""),
                    fromUsd = с.path("from_usd").takeIf { it.isNumber }?.asDouble(),
                    toUsd = с.path("to_usd").asDouble(), reason = с.path("reason").asText(""),
                )
            }.orEmpty(),
        )
    }

    override fun setLimit(project: String, limitUsd: Double, reason: String, by: String): BudgetState {
        require(limitUsd > 0) { "лимит — положительная сумма в долларах; пришло $limitUsd" }
        require(reason.isNotBlank()) { "у решения о лимите нужна причина: она остаётся в истории" }
        val запись = проект(project) ?: error("проекта «$project» нет")
        val было = state(project).limitUsd
        val документ = запись.doc.deepCopy<ObjectNode>()
        val бюджет = (документ.path("ai_budget") as? ObjectNode) ?: документ.putObject("ai_budget")
        бюджет.put("limit_usd", limitUsd)
        if (!бюджет.has("until")) бюджет.put("until", config.until)
        val история = (бюджет.path("history") as? com.fasterxml.jackson.databind.node.ArrayNode) ?: бюджет.putArray("history")
        история.addObject()
            .put("at", OffsetDateTime.now().toString()).put("by", by)
            .put("from_usd", было).put("to_usd", limitUsd).put("reason", reason)
        store.update(запись.id, документ, Provenance(Channel.MANUAL, by))
        return state(project)
    }

    /** Стоимость записи без `cost_usd`: по токенам и ценам модели; нет ни того, ни другого — null. */
    private fun пересчёт(д: JsonNode): Double? {
        val вход = д.path("tokens_in").takeIf { it.isNumber }?.asInt()
        val выход = д.path("tokens_out").takeIf { it.isNumber }?.asInt()
        if (вход == null && выход == null) return null
        val цена = prices.of(д.path("model").asText("")) ?: prices.ceiling() ?: return null
        return цена.usd(вход ?: 0, выход ?: 0)
    }

    private fun проект(project: String) =
        store.byCode(Area.Project(project), project)?.takeIf { it.kind == "project" }

    private fun округлить(x: Double): Double = Math.round(x * 10_000) / 10_000.0

    private fun деньги(x: Double): String = "%.2f $".format(java.util.Locale.ROOT, x)
}
