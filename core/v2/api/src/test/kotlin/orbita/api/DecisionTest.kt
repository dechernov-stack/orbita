// Диспут и Delphi на решениях (ЗАДАНИЕ-ДИСПУТ-И-DELPHI): позиции ролей →
// ведущий без модели → возражения и сводка другой компанией → ответ
// руководителя «да» или «нет, потому что…», который заводит базовую
// концепцию; оценки Delphi раундами — скрытые до закрытия, медиана и разброс,
// перенос итога в запись. На настоящей базе; модель — записанные ответы.
package orbita.api

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import orbita.ai.api.AiFactory
import orbita.ai.api.Answer
import orbita.ai.api.Transport
import orbita.api.api.Actor
import orbita.api.internal.DecisionRoutes
import orbita.kernel.TestDbV2
import orbita.kernel.api.Area
import orbita.kernel.api.Channel
import orbita.kernel.api.KernelFactory
import orbita.kernel.api.Provenance
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DecisionTest {
    private val mapper = ObjectMapper()
    private val store = KernelFactory.entityStore(TestDbV2.conn, mapper)
    private val проект = "PJ-9411"
    private val область = Area.Project(проект)
    private val п = mapOf("project" to проект)
    private val рп = Actor("chernov", "Чернов Д.", setOf("lead"))
    private val инженер = Actor("petrova", "Петрова М.", setOf("specialist"))
    private val провенанс = Provenance(Channel.MANUAL, "тест")

    /** Вызовы модели: начало промпта и модель, которую попросили. */
    private val вызовы = mutableListOf<Pair<String, String?>>()
    private var позиции = ""
    private var сводка = ""
    private var оценкиИИ = ""
    private val служба = AiFactory.service(
        store,
        Transport { промпт, модель, _, _ ->
            вызовы += промпт.take(40) to модель
            val текст = when {
                "пишешь сводку" in промпт -> сводка
                "методом Delphi" in промпт -> оценкиИИ
                else -> позиции
            }
            Answer(текст, модель ?: "anthropic/модель", 300, 200, costUsd = 0.01)
        },
        mapper,
    )
    private val маршруты = DecisionRoutes(
        AiFactory.disputes(store, служба, mapper, models = listOf("anthropic/модель", "openai/модель")),
        AiFactory.delphi(store, служба, mapper),
        mapper,
    )

    @BeforeTest
    fun чисто() {
        TestDbV2.очистить()
        вызовы.clear()
        store.create(проект, "project", область, "1", mapper.createObjectNode().put("name", "Решения"), провенанс)
        позиции = """{"positions":[
            {"role":"orbits","option":"A","confidence":80,"arguments":"Walker даёт периодичность 30 мин"},
            {"role":"platform","option":"A","confidence":60,"arguments":"платформа одна на оба"},
            {"role":"economics","option":"B","confidence":90,"arguments":"ССО вдвое дешевле запуском"},
            {"role":"critic","option":"B","confidence":40,"arguments":"периодичность не требуется заказчиком"},
            {"role":"astrologer","option":"A","confidence":99,"arguments":"звёзды"}]}"""
        сводка = """{"rebuttal":[{"role":"economics","text":"периодичность 30 мин заказчик не просил"},{"role":"orbits","text":"без неё сервис ледовой разведки слабее"}],
            "recommendation":"B","confidence":70,"summary":"ССО закрывает цели G-1 и G-2 при вдвое меньшей стоимости запуска",
            "dissent":"орбиты и баллистика: периодичность пригодится сервису ледовой разведки",
            "signals":["заказчик требует периодичность лучше часа"],
            "rejected":[{"option":"A","reason":"Walker дороже вдвое при тех же целях"}]}"""
    }

    private fun вариант(код: String, имя: String) = store.create(
        код, "constellation_variant", область, "7",
        mapper.readTree("""{"name":"$имя","working":true,"subgroups":[]}"""), провенанс,
    )

    private fun ок(метод: String, путь: String, тело: String? = null, кто: Actor = рп, код: Int? = null): JsonNode {
        val ответ = маршруты.handle(метод, путь, п, тело, кто)!!
        if (код != null) assertEquals(код, ответ.code, ответ.body.toString()) else assertTrue(ответ.code in 200..201, ответ.body.toString())
        return ответ.body
    }

    @Test
    fun `выбор базового варианта — две далёкие ставки, сводка другой компанией, «да» заводит базовую концепцию`() {
        вариант("VAR-1", "Walker 24/3")
        assertEquals(false, ок("GET", "/v2/disputes").path("variant_available").asBoolean(), "один вариант — спорить не о чем")
        вариант("VAR-2", "ССО 12")
        assertTrue(ок("GET", "/v2/disputes").path("variant_available").asBoolean())

        val заведён = ок("POST", "/v2/disputes/from-variants", "{}")
        val код = заведён.path("code").asText()
        assertEquals("awaiting_run", заведён.path("stage").asText())
        assertEquals(listOf("VAR-1", "VAR-2"), заведён.path("options").map { it.path("ref").asText() })
        assertEquals(0, вызовы.size, "заведение модель не зовёт")

        val прогнан = ок("POST", "/v2/disputes/$код/run", "{}")
        assertEquals("awaiting_verdict", прогнан.path("stage").asText())
        assertEquals(4, прогнан.path("positions").size(), "роль вне линз отброшена")
        assertEquals("farthest", прогнан.path("conductor").path("mode").asText())
        assertEquals(setOf("orbits", "economics"), прогнан.path("conductor").path("roles").map { it.asText() }.toSet(),
            "слово — самым уверенным сторонникам разных вариантов")
        assertEquals(2, вызовы.size)
        assertNull(вызовы[0].second, "позиции — модель по маршрутизации")
        assertEquals("openai/модель", вызовы[1].second, "сводку пишет другая компания")
        assertEquals("B", прогнан.path("synthesis").path("recommendation").asText())

        ок("POST", "/v2/disputes/$код/run", "{}")
        assertEquals(2, вызовы.size, "то же содержимое — из кэша, второй раз не оплачивается")

        val отказ = маршруты.handle("POST", "/v2/disputes/$код/decide", п, """{"accept":true}""", инженер)!!
        assertEquals(403, отказ.code, "ответ на диспут — решение руководителя")

        val решён = ок("POST", "/v2/disputes/$код/decide", """{"accept":true}""")
        assertEquals("accepted", решён.path("stage").asText())
        val бк = store.byCode(область, решён.path("decision").asText())!!
        assertEquals("baseline_concept", бк.kind)
        assertEquals("VAR-2", бк.doc.path("variant").asText())
        assertTrue(бк.doc.path("rationale").asText().contains("Особое мнение"), "особое мнение остаётся в обосновании")
        assertTrue(бк.doc.path("rationale").asText().contains(код))
        assertEquals("Walker дороже вдвое при тех же целях", бк.doc.path("rejected").first().path("reason").asText())
        assertEquals("VAR-1", бк.doc.path("rejected").first().path("variant").asText())
        assertTrue(ок("GET", "/v2/disputes").path("variant_refusal").asText().contains("уже выбран"))
    }

    @Test
    fun `все за один вариант — критик берёт другую сторону, «нет» только с причиной`() {
        вариант("VAR-1", "Walker 24/3")
        вариант("VAR-2", "ССО 12")
        позиции = """{"positions":[
            {"role":"orbits","option":"B","confidence":70,"arguments":"а"},
            {"role":"economics","option":"B","confidence":85,"arguments":"б"}]}"""
        val код = ок("POST", "/v2/disputes/from-variants", "{}").path("code").asText()
        val прогнан = ок("POST", "/v2/disputes/$код/run", "{}")
        assertEquals("critic", прогнан.path("conductor").path("mode").asText())
        assertEquals("A", прогнан.path("conductor").path("option").asText())
        assertEquals(listOf("economics", "critic"), прогнан.path("conductor").path("roles").map { it.asText() })

        val безПричины = runCatching { маршруты.handle("POST", "/v2/disputes/$код/decide", п, """{"accept":false}""", рп) }.exceptionOrNull()
        assertTrue(безПричины is IllegalArgumentException && "потому что" in безПричины.message!!)

        val решён = ок("POST", "/v2/disputes/$код/decide", """{"accept":false,"reason":"заказчик подтвердил периодичность 30 мин","choice":"A"}""")
        assertEquals("rejected", решён.path("stage").asText())
        val бк = store.byCode(область, решён.path("decision").asText())!!
        assertEquals("VAR-1", бк.doc.path("variant").asText(), "выбор руководителя")
        assertTrue(бк.doc.path("rationale").asText().startsWith("заказчик подтвердил"))
        assertTrue(бк.doc.path("rejected").first().path("reason").asText().startsWith("руководитель проекта:"))
    }

    @Test
    fun `сверка ответов двух компаний на вопрос исследования — варианты из их разделов`() {
        listOf(
            Triple("MAT-1", "anthropic", "## Q-1\n- Присвоения выдаёт ГКРЧ [1]\n## Q-2\n- другое\n## Источники\n[1] https://example.org"),
            Triple("MAT-2", "moonshot", "**Q-1**\nПрисвоение оформляет Роскомнадзор [^1^]\n[^1^]: https://example.org/rkn"),
        ).forEachIndexed { i, (мат, компания, текст) ->
            store.create(мат, "material", область, null, mapper.createObjectNode().put("title", мат).put("text", текст), провенанс)
            store.create(
                "RA-000${i + 1}", "research_answer", область, null,
                mapper.createObjectNode().put("task", "RT-0001").put("company", компания).put("material", мат), провенанс,
            )
        }
        val заведён = ок("POST", "/v2/disputes/from-joint", """{"task":"RT-0001","q":1}""")
        assertEquals("claims", заведён.path("type").asText())
        val тексты = заведён.path("options").map { it.path("text").asText() }
        assertEquals(3, тексты.size, "две компании и «совместимы»")
        assertTrue(тексты[0].startsWith("anthropic:") && "ГКРЧ" in тексты[0] && "Q-2" !in тексты[0], тексты[0])
        assertTrue(тексты[1].startsWith("moonshot:") && "Роскомнадзор" in тексты[1] && "example.org" !in тексты[1], тексты[1])
        assertEquals("RT-0001 Q-1", заведён.path("source").asText())

        val мало = runCatching { маршруты.handle("POST", "/v2/disputes/from-joint", п, """{"task":"RT-0001","q":2}""", рп) }.exceptionOrNull()
        assertTrue(мало is IllegalArgumentException, "на Q-2 ответила одна компания")
    }

    @Test
    fun `Delphi — оценки скрыты до закрытия, разброс ведёт ко второму раунду, итог ложится в запись`() {
        store.create(
            "TECH-1", "technology", область, "10",
            mapper.readTree("""{"name":"Электрореактивный двигатель","component":"C-1","trl_current":3,"trl_required":6,"required_by":"KDP-B"}"""), провенанс,
        )
        val код = ок("POST", "/v2/delphi", """{"question":"TRL двигателя","scale":"trl","target":"TECH-1","field":"trl_current"}""").path("code").asText()
        val кто = listOf(Actor("a", "Иванов", setOf("specialist")), Actor("b", "Петрова", setOf("specialist")), Actor("c", "Сидоров", setOf("specialist")))
        ок("POST", "/v2/delphi/$код/estimate", """{"value":2,"comment":"нет лётной квалификации"}""", кто[0])
        ок("POST", "/v2/delphi/$код/estimate", """{"value":"5"}""", кто[1])
        val скрыто = ок("GET", "/v2/delphi/$код", кто = кто[1])
        assertEquals(2, скрыто.path("rounds").first().path("count").asInt())
        assertEquals(0, скрыто.path("rounds").first().path("values").size(), "в открытом раунде чужие оценки не видны")
        assertEquals(5.0, скрыто.path("mine").asDouble(), "свою оценку участник видит")
        val рано = runCatching { маршруты.handle("POST", "/v2/delphi/$код/close", п, "{}", рп) }.exceptionOrNull()
        assertTrue(рано is IllegalArgumentException, "две оценки — раунд не закрыть")
        val неТа = runCatching { маршруты.handle("POST", "/v2/delphi/$код/estimate", п, """{"value":12}""", кто[2]) }.exceptionOrNull()
        assertTrue(неТа is IllegalArgumentException && "TRL" in неТа.message!!)
        ок("POST", "/v2/delphi/$код/estimate", """{"value":8}""", кто[2])

        val первый = ок("POST", "/v2/delphi/$код/close", "{}")
        assertEquals("open", первый.path("stage").asText(), "разброс 2–8 — второй раунд")
        assertEquals(5.0, первый.path("rounds")[0].path("median").asDouble())
        assertEquals(listOf(2.0, 5.0, 8.0), первый.path("rounds")[0].path("values").map { it.asDouble() })
        assertEquals(listOf("нет лётной квалификации"), первый.path("rounds")[0].path("comments").map { it.asText() }, "доводы — без имён")

        оценкиИИ = """{"estimates":[{"role":"platform","value":4,"comment":"стенд есть"},{"role":"critic","value":4,"comment":"ресурс не подтверждён"},{"role":"nobody","value":9,"comment":"-"}]}"""
        val сИИ = ок("POST", "/v2/delphi/$код/lenses", "{}")
        assertEquals(2, сИИ.path("rounds")[1].path("ai_count").asInt(), "роль вне линз отброшена")
        ок("POST", "/v2/delphi/$код/estimate", """{"value":4}""", кто[0])
        val итог = ок("POST", "/v2/delphi/$код/close", "{}")
        assertEquals("closed", итог.path("stage").asText(), "разброс 4–4 — сошлось")
        assertEquals(4.0, итог.path("result").asDouble())
        assertTrue(итог.path("next").asText().contains("перенесите"))

        assertEquals(403, маршруты.handle("POST", "/v2/delphi/$код/apply", п, "{}", инженер)!!.code)
        ок("POST", "/v2/delphi/$код/apply", "{}")
        assertEquals(4, store.byCode(область, "TECH-1")!!.doc.path("trl_current").asInt())
    }
}
