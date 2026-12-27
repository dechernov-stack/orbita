// Совместное исследование (ЗАДАНИЕ-СОВМЕСТНОЕ-ИССЛЕДОВАНИЕ): ответы нескольких
// исполнителей разных компаний на вопросы одной задачи; покрытие — двумя
// компаниями со ссылками; сигнал «хватит»; «не найдено» двумя — к специалисту;
// система спрашивает модель сама через службу вызовов; вопрос проверки
// качества заводит задачу. На настоящей базе и настоящем исследовании полноты.
package orbita.api

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import orbita.ai.api.AiFactory
import orbita.ai.api.Answer
import orbita.ai.api.Transport
import orbita.api.api.Actor
import orbita.api.internal.JointResearchRoutes
import orbita.kernel.TestDbV2
import orbita.kernel.api.Area
import orbita.kernel.api.Channel
import orbita.kernel.api.KernelFactory
import orbita.kernel.api.Provenance
import orbita.knowledge.api.KnowledgeFactory
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class JointResearchTest {
    private val mapper = ObjectMapper()
    private val store = KernelFactory.entityStore(TestDbV2.conn, mapper)
    private val links = KernelFactory.linkRegistry(TestDbV2.conn)
    private val проект = "PJ-9410"
    private val область = Area.Project(проект)
    private val п = mapOf("project" to проект)
    private val рп = Actor("chernov", "Чернов Д.", setOf("lead"))

    private var вызовов = 0
    private var ответМодели = ""
    private val intake = KnowledgeFactory.intake(store, links, mapper)
    private val research = KnowledgeFactory.research(store, links, mapper, intake = intake)
    private val joint = AiFactory.jointResearch(
        store, links, research, intake,
        AiFactory.service(store, Transport { _, модель, _, _ -> вызовов += 1; Answer(ответМодели, модель ?: "?", 300, 200, costUsd = 0.02) }, mapper),
        mapper, models = listOf("openai/модель", "google/модель:online"),
    )
    private val маршруты = JointResearchRoutes(store, joint, mapper)

    @BeforeTest
    fun чисто() {
        TestDbV2.очистить()
        store.create(
            проект, "project", область, "1",
            mapper.createObjectNode().put("name", "Совместное").put("knowledge_v2", true), Provenance(Channel.MANUAL, "тест"),
        )
    }

    /** Задача с двумя вопросами — через вопрос проверки качества. */
    private fun задача(): String {
        val ответ = маршруты.handle(
            "POST", "/v2/research/from-quality", п,
            """{"scene":"3","questions":["кто выдаёт частотное присвоение для ИСЗ на СМП?","сторона: какие операторы ледокольного флота платят за данные?"]}""", рп,
        )!!
        assertEquals(201, ответ.code, ответ.body.toString())
        return ответ.body.path("task").asText()
    }

    private fun принести(задача: String, кто: String, компания: String, текст: String): JsonNode {
        val ответ = маршруты.handle(
            "POST", "/v2/research/$задача/answers", п,
            mapper.createObjectNode().put("executor", кто).put("company", компания).put("text", текст).toString(), рп,
        )!!
        assertEquals(201, ответ.code, ответ.body.toString())
        return ответ.body
    }

    private val claude = """
        ## Q-1
        - Частотные присвоения для спутниковых систем в РФ выдаёт ГКРЧ по заявке оператора (Source 1)
        - Международную координацию ведёт МСЭ через администрацию связи (Source 2)
        ## Q-2
        - Атомфлот закупает ледовую обстановку по договорам с Росгидрометом (Source 3)
        ## Источники
        1. https://example.org/gkrch — решения ГКРЧ
        2. https://example.org/itu — регламент радиосвязи
        3. https://example.org/atomflot — закупки
    """.trimIndent()

    private val kimi = """
        **Q-1**
        Решение о выделении полос принимает ГКРЧ, присвоение оформляет Роскомнадзор [^1^]
        **Q-2**
        Данные о ледовой обстановке оплачивает Главсевморпуть из бюджета [^2^]
        [^1^]: https://example.org/rkn
        [^2^]: https://example.org/gsmp
    """.trimIndent()

    @Test
    fun `вопрос проверки качества заводит задачу с классом сцены`() {
        val код = задача()
        val вопросы = research.task(проект, код).questions
        assertEquals("сторона: кто выдаёт частотное присвоение для ИСЗ на СМП?", вопросы[0], "класс сцены дописан")
        assertEquals("сторона: какие операторы ледокольного флота платят за данные?", вопросы[1], "свой класс не дублируется")
        val отказ = runCatching { joint.fromQuality(проект, "2", listOf("что-то"), "Чернов Д.") }.exceptionOrNull()
        assertTrue(отказ is IllegalArgumentException && "сцен" in отказ.message!!)
    }

    @Test
    fun `две компании со ссылками покрывают вопросы — сигнал «хватит», первый ответ — результат цикла`() {
        val код = задача()
        val первый = принести(код, "Claude (чат)", "Anthropic", claude)
        assertFalse(первый.path("enough").asBoolean(), "одна компания вопрос не покрывает")
        assertEquals(0, первый.path("covered_percent").asInt())
        val покрытие = первый.path("answers").first().path("coverage")
        assertEquals(2, покрытие.first().path("sourced").asInt(), "привычка Claude «(Source N)» понята")
        val задачаПосле = research.task(проект, код)
        assertEquals("received", задачаПосле.status, "первый ответ — результат цикла задачи")
        val результат = задачаПосле.resultMaterial!!

        val второй = принести(код, "Kimi (чат)", "Moonshot", kimi)
        assertEquals(100, второй.path("covered_percent").asInt(), второй.toString())
        assertTrue(второй.path("enough").asBoolean())
        assertTrue(второй.path("signal").asText().startsWith("хватит"))
        assertEquals(listOf("anthropic", "moonshot"), второй.path("questions").first().path("companies").map { it.asText() })
        val материалВторого = второй.path("answers").last().path("material").asText()
        assertTrue(материалВторого != результат, "второй ответ — свой материал")
        val связь = links.from(store.byCode(область, материалВторого)!!.id, "output_of")
        assertEquals(store.byCode(область, код)!!.id, связь.single().to, "второй ответ связан с задачей")
        assertEquals("doubtful", store.byCode(область, материалВторого)!!.doc.path("rank").asText(), "принесённое — сомнительно до подтверждения")
    }

    @Test
    fun `две компании «не найдено» — вопрос специалисту, а не следующему ассистенту`() {
        val код = задача()
        принести(код, "Claude", "anthropic", "## Q-1\nне найдено в открытых источниках\n## Q-2\n- Атомфлот платит за ледовую разведку по договорам [1]\n## Источники\n[1] https://example.org/a")
        val вид = принести(код, "ChatGPT", "openai", "## Q-1\nНе найдено.\n## Q-2\nне найдено")
        val q1 = вид.path("questions").first()
        assertEquals(listOf("anthropic", "openai"), q1.path("not_found_by").map { it.asText() })
        assertTrue(вид.path("next").any { "специалисту" in it.asText() && "Q-1" in it.asText() }, вид.path("next").toString())
        assertTrue(вид.path("next").any { "Q-2" in it.asText() && "google/модель:online" in it.asText() }, "ещё одна компания — из моделей стенда, которых не спрашивали")
    }

    @Test
    fun `система спрашивает модель сама — живой вызов, компания по имени модели, только модели стенда`() {
        val код = задача()
        ответМодели = """{"answers":[
          {"q":1,"not_found":false,"claims":[{"text":"Полосы выделяет ГКРЧ","sources":["https://example.org/gkrch"]}]},
          {"q":2,"not_found":true,"claims":[]}]}"""
        val ответ = маршруты.handle("POST", "/v2/research/$код/answers/run", п, """{"model":"google/модель:online"}""", рп)!!
        assertEquals(201, ответ.code, ответ.body.toString())
        assertEquals(1, вызовов)
        val запись = ответ.body.path("answers").single()
        assertEquals("google", запись.path("company").asText())
        assertEquals("live", запись.path("mode").asText())
        assertTrue(запись.path("coverage")[1].path("not_found").asBoolean())
        val текст = intake.canon(проект, запись.path("material").asText()).joinToString("\n") { it.text }
        assertTrue("## Q-1" in текст || "Q-1" in текст, "ответ по схеме ложится материалом в формате контракта: $текст")
        assertTrue(store.list(область, "ai_call").single().doc.path("cost_usd").asDouble() > 0, "вызов оплачен и записан")

        val чужая = runCatching { joint.run(проект, код, "anthropic/не-с-стенда", "Чернов Д.") }.exceptionOrNull()
        assertTrue(чужая is IllegalArgumentException, "модели не из списка стенда система не спрашивает")
    }

    @Test
    fun `промпт для ассистента несёт контракт ответа с номерами вопросов`() {
        val код = задача()
        val ответ = маршруты.handle("GET", "/v2/research/$код/joint/prompt.md", п, null, рп)!!
        val текст = ответ.binary!!.decodeToString()
        assertTrue("`## Q-1`" in текст && "`## Q-2`" in текст && "## Источники" in текст, текст.takeLast(600))
    }
}
