// Бюджет живых вызовов (ЗАДАНИЕ-СЛЕДУЮЩИЙ-ШАГ-И-БЮДЖЕТ, Б6): отказ — до сети,
// кэш бесплатен, после 80 % дорогой вызов только с согласия, подъём лимита —
// строкой истории; стоимость в журнале — от провайдера либо по ценам;
// модель берётся по виду вызова.
package orbita.ai

import com.fasterxml.jackson.databind.ObjectMapper
import orbita.ai.api.AiFactory
import orbita.ai.api.Answer
import orbita.ai.api.BudgetConfirmationNeeded
import orbita.ai.api.BudgetConsent
import orbita.ai.api.BudgetRefused
import orbita.ai.api.Transport
import orbita.ai.internal.BudgetConfig
import orbita.ai.internal.Price
import orbita.ai.internal.Prices
import orbita.ai.internal.ProjectBudget
import orbita.kernel.api.Area
import orbita.kernel.api.Channel
import orbita.kernel.api.Provenance
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class BudgetTest {
    private val mapper = ObjectMapper()
    private val store = ПамятьПоля()
    private val проект = "PJ-8050"

    /** Цена учебной модели: 1 $ за миллион токенов входа, 10 $ — выхода. */
    private val цены = Prices { mapOf("модель-теста" to Price(1.0, 10.0)) }

    private fun бюджет(лимит: Double = 50.0, модели: Map<String, String> = emptyMap()) = ProjectBudget(
        store, цены,
        BudgetConfig(defaultLimitUsd = лимит, defaultMaxTokens = 1000, defaultModel = "модель-теста", modelsByKind = модели),
        mapper,
    )

    private var вызовов = 0
    private var последняяМодель: String? = null
    private val транспорт = Transport { _, модель, _, _ ->
        вызовов += 1
        последняяМодель = модель
        Answer("ответ-$вызовов", модель ?: "модель-теста", 1000, 1000)
    }

    @BeforeTest
    fun проект() {
        store.create(проект, "project", Area.Project(проект), "1", mapper.createObjectNode().put("name", "Бюджет"), Provenance(Channel.MANUAL, "тест"))
    }

    /** Израсходовать: записи журнала с заданной стоимостью. */
    private fun израсходовано(сумма: Double) {
        store.create(
            "AI-9999", "ai_call", Area.Project(проект), null,
            mapper.createObjectNode().put("kind", "прошлое").put("model", "модель-теста").put("cached", false).put("cost_usd", сумма),
            Provenance(Channel.SERVICE, "служба"),
        )
    }

    @Test
    fun `вызов, не помещающийся в остаток, отказан до транспорта`() {
        израсходовано(49.995)
        val служба = AiFactory.service(store, транспорт, mapper, бюджет())
        val отказ = assertFailsWith<BudgetRefused> { служба.ask(проект, "разбор", "промпт ".repeat(100)) }
        assertEquals(0, вызовов, "транспорт не вызван: сеть не тронута")
        assertTrue(отказ.message!!.contains("руководитель проекта"), "отказ называет, кто поднимает лимит")
    }

    @Test
    fun `кэш-попадание не расходует бюджет и проходит даже при исчерпанном лимите`() {
        val служба = AiFactory.service(store, транспорт, mapper, бюджет())
        служба.ask(проект, "разбор", "промпт")
        val после = бюджет().state(проект).spentUsd
        assertEquals(0.011, после, "1000 × 1 $/М + 1000 × 10 $/М")
        израсходовано(100.0)
        val повтор = служба.ask(проект, "разбор", "промпт")
        assertTrue(повтор.cached)
        assertEquals(1, вызовов)
        val кэш = store.list(Area.Project(проект), "ai_call").first { it.doc.path("cached").asBoolean() }
        assertEquals(0.0, кэш.doc.path("cost_usd").asDouble(), "запись кэша стоит 0")
    }

    @Test
    fun `после 80 процентов дорогой вызов требует согласия, дешёвый идёт`() {
        израсходовано(41.0)
        val б = бюджет()
        assertTrue(б.state(проект).warning)
        val служба = AiFactory.service(store, транспорт, mapper, б)
        // Дорогой: потолок ответа 200 тыс. токенов × 10 $/М = 2 $ > порога 1 $.
        assertFailsWith<BudgetConfirmationNeeded> { служба.ask(проект, "разбор", "промпт", maxTokens = 200_000) }
        assertEquals(0, вызовов)
        BudgetConsent.with(true) { служба.ask(проект, "разбор", "промпт", maxTokens = 200_000) }
        assertEquals(1, вызовов, "с согласием вызов ушёл")
        служба.ask(проект, "разбор", "другой промпт", maxTokens = 1000)
        assertEquals(2, вызовов, "дешёвый вызов согласия не требует")
    }

    @Test
    fun `подъём лимита пишет решение в историю и сдвигает остаток`() {
        израсходовано(49.0)
        val после = бюджет().setLimit(проект, 80.0, "разбор нормативов дороже ожидаемого", "Чернов Д.")
        assertEquals(80.0, после.limitUsd)
        assertEquals(31.0, после.leftUsd)
        val строка = после.history.single()
        assertEquals(50.0, строка.fromUsd); assertEquals(80.0, строка.toUsd); assertEquals("Чернов Д.", строка.by)
        assertFailsWith<IllegalArgumentException> { бюджет().setLimit(проект, 90.0, "", "Чернов Д.") }
    }

    @Test
    fun `стоимость от провайдера берётся как есть, иначе по ценам модели`() {
        val служба = AiFactory.service(
            store, Transport { _, _, _, _ -> Answer("ответ", "чужая-модель", 10, 10, costUsd = 0.4242) }, mapper, бюджет(),
        )
        служба.ask(проект, "разбор", "промпт")
        val запись = store.list(Area.Project(проект), "ai_call").single()
        assertEquals(0.4242, запись.doc.path("cost_usd").asDouble())
        assertEquals("provider", запись.doc.path("cost_source").asText())
        assertEquals(0.4242, служба.journal(проект).single().costUsd)
    }

    @Test
    fun `модель назначается виду вызова, явная модель сильнее`() {
        val служба = AiFactory.service(store, транспорт, mapper, бюджет(модели = mapOf("разбор" to "google/модель")))
        служба.ask(проект, "разбор", "промпт")
        assertEquals("google/модель", последняяМодель)
        служба.ask(проект, "разбор", "промпт-2", model = "openai/модель")
        assertEquals("openai/модель", последняяМодель)
        служба.ask(проект, "синтез", "промпт-3")
        assertEquals(null, последняяМодель, "виду без назначения — модель транспорта по умолчанию")
        assertEquals("google/модель", служба.modelFor("разбор"))
    }

    @Test
    fun `модели из окружения читаются парами вид=модель`() {
        assertEquals(
            mapOf("intake_atomize" to "anthropic/a", "synthesis" to "openai/b"),
            BudgetConfig.models("intake_atomize=anthropic/a; synthesis=openai/b;;битое"),
        )
    }
}
