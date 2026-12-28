// Ведущий по методике (КОНЦЕПЦИЯ-ВЕДУЩИЙ-И-ПРОФИЛИ-МИССИЙ §3.3, этап Э3).
//
// Ведущий ведёт разговором и предлагает записи, но решает РП: предложение
// принимается галкой той же ручной формой вида, с её проверками, и получает
// допущение до точки. Машина отбивает вид без формы, ссылку вне проекта и
// число без допущений. Без модели ведущий говорит словами следующего шага.
package orbita.api

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import orbita.ai.api.AiFactory
import orbita.ai.api.Answer
import orbita.ai.api.ProviderUnavailable
import orbita.ai.api.Sourcing
import orbita.ai.api.Transport
import orbita.api.api.Actor
import orbita.api.internal.Guide
import orbita.api.internal.GuideRoutes
import orbita.api.internal.ModelRoutes
import orbita.api.internal.SourceRoutes
import orbita.kernel.TestDbV2
import orbita.kernel.api.Area
import orbita.kernel.api.Channel
import orbita.kernel.api.KernelFactory
import orbita.kernel.api.Provenance
import orbita.models.api.ModelsFactory
import orbita.programmatics.api.ProgrammaticsFactory
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class GuideTest {
    private val mapper = ObjectMapper()
    private val store = KernelFactory.entityStore(TestDbV2.conn, mapper)
    private val links = KernelFactory.linkRegistry(TestDbV2.conn)
    private val проект = "PJ-9711"
    private val область = Area.Project(проект)
    private val п = mapOf("project" to проект)
    private val рп = Actor("chernov", "Чернов Д.", setOf("lead"))
    private val провенанс = Provenance(Channel.MANUAL, "chernov")

    private var ответ = ""
    private var недоступна = false
    private val промпты = mutableListOf<String>()
    private val служба = AiFactory.service(
        store,
        Transport { промпт, модель, _, _ ->
            промпты += промпт
            if (недоступна) throw ProviderUnavailable("провайдер перегружен")
            Answer(ответ, модель ?: "anthropic/модель", 900, 400, costUsd = 0.03)
        },
        mapper,
    )
    private val формы = ModelRoutes(
        store, ModelsFactory.models(store, mapper), ModelsFactory.variants(store),
        ModelsFactory.impact(store, links), ProgrammaticsFactory.programmatics(store, mapper), mapper,
    )
    private val источники = SourceRoutes(store, links, канон = { _, _ -> null }, mapper = mapper)

    /** Где проект — словами сервера: сцена 7, условие вариантов. */
    private val шаг = mapper.readTree(
        """{"scene":"7","scene_title":"Концепция и альтернативы","why_this":"первое невыполненное условие сцены 7",
            "do":"Заведите не меньше двух вариантов концепции","now":"вариантов 0 из 2","result":"сравнение по критериям"}""",
    )
    private val сцена = mapper.readTree(
        """{"key":"7","question":"Какая концепция и чем она лучше альтернатив","role":"lead_se",
            "exit":[{"title":"не меньше двух вариантов","passed":false,"why":"вариантов 0 из 2"}]}""",
    )

    private fun ведущий(сМоделью: Boolean = true) = Guide(
        store, if (сМоделью) служба else null, mapper,
        next = { шаг }, scene = { _, _ -> сцена },
        форма = { м, путь, p, тело -> формы.handle(м, путь, mapOf("project" to p), тело) },
        допущение = { p, запись, владелец, точка, чем ->
            val тело = mapper.createObjectNode().put("target", запись).put("way", "assumption")
                .put("owner", владелец).put("confirm_by", точка).put("validation", чем).put("author", владелец)
            источники.handle("POST", "/v2/sources", mapOf("project" to p), тело.toString(), null)
        },
    )

    private fun ок(маршруты: GuideRoutes, метод: String, путь: String, тело: String? = null): JsonNode {
        val о = маршруты.handle(метод, путь, п, тело, рп)!!
        assertTrue(о.code in 200..201, о.body.toString())
        return о.body
    }

    @BeforeTest
    fun чисто() {
        TestDbV2.очистить()
        промпты.clear()
        недоступна = false
        store.create(проект, "project", область, "1", mapper.createObjectNode().put("name", "Лёд"), провенанс)
        store.create("internal_review", "gate", область, "A1", mapper.createObjectNode().put("key", "internal_review").put("title", "Внутренний обзор"), провенанс)
        store.create("G-1", "goal", область, "4", mapper.createObjectNode().put("statement", "Карта льда Севморпути раз в 3 часа"), провенанс)
    }

    @Test
    fun `без модели ведущий говорит словами следующего шага`() {
        val маршруты = GuideRoutes(ведущий(сМоделью = false), mapper)
        val код = ок(маршруты, "POST", "/v2/guide/sessions", """{"scene":"7"}""").path("code").asText()
        val с = ок(маршруты, "POST", "/v2/guide/sessions/$код/say", """{"text":"С чего начать концепцию?"}""")
        val ход = с.path("turns").last()
        assertEquals("guide", ход.path("role").asText())
        assertTrue("Заведите не меньше двух вариантов концепции" in ход.path("text").asText(), ход.toString())
        assertTrue("вызовы ИИ на стенде не включены" in ход.path("note").asText())
        assertEquals(2, с.path("turns").size(), "реплика РП и ответ ведущего")
    }

    @Test
    fun `предложения проходят ворота машины, принятие — той же формой с допущением`() {
        val маршруты = GuideRoutes(ведущий(), mapper)
        val код = ок(маршруты, "POST", "/v2/guide/sessions", """{"scene":"7"}""").path("code").asText()
        ответ = """{"reply":"Начнём с критериев: что важнее — периодичность или цена запуска?",
          "proposals":[
            {"target_kind":"constellation_variant","title":"V1 · 24 КА Walker","body":{"name":"V1 · 24 КА Walker","working":false,
              "parameters":[{"axis":"pattern","value":"walker_delta"},{"axis":"altitude","value":550},{"axis":"inclination","value":82},{"axis":"planes","value":4},{"axis":"per_plane","value":6}]},
             "why":"закрывает цель G-1","assumptions":"высота и плоскости по аналогу ICEYE","refs":["G-1"]},
            {"target_kind":"criterion","title":"без допущений","body":{"key":"cost","title":"стоимость","direction":"min","threshold":2000},"assumptions":"","refs":[]},
            {"target_kind":"intent","title":"замысел","body":{"what":"мониторинг"},"assumptions":"","refs":[]},
            {"target_kind":"criterion","title":"чужая ссылка","body":{"key":"x","title":"x","direction":"min"},"refs":["G-99"]},
            {"target_kind":"constellation_variant","title":"вариант с чужой осью","body":{"name":"V1","working":false,"parameters":[{"axis":"terrain","value":"rock"}]},
             "assumptions":"","refs":[]}
          ],
          "expertise":[{"object":"G-1","question_class":"feasibility","question":"Даст ли группировка обзор раз в 3 часа к 2030?","why":"несущий порог"}]}"""
        val с = ок(маршруты, "POST", "/v2/guide/sessions/$код/say", """{"text":"Помоги с концепцией"}""")
        val промпт = промпты.single()
        assertTrue("Заведите не меньше двух вариантов концепции" in промпт, "где проект — в контексте хода")
        assertTrue("- criterion:" in промпт && "- constellation_variant:" in промпт, "формы видов — в промпте")
        assertTrue("G-1 [goal]" in промпт, "записи проекта — кодами")

        val предложено = с.path("proposals")
        assertEquals(2, предложено.size(), "прошли ворота: вариант с допущением и вариант без числа: $с")
        val отбито = с.path("refused").joinToString(" | ") { it.asText() }
        assertTrue("число без допущений" in отбито, отбито)
        assertTrue("вид «intent» ведущий записывать не умеет" in отбито, отбито)
        assertTrue("ссылки вне проекта: G-99" in отбито, отбито)
        assertEquals("feasibility", с.path("expertise").first().path("question_class").asText(), "на экспертизу — отдельно, без записи")

        val ключи = предложено.map { it.path("key").asText() }
        val принят = ок(маршруты, "POST", "/v2/guide/sessions/$код/accept", """{"keys":${ключи.joinToString(",", "[", "]") { "\"$it\"" }}}""")
        val запись = принят.path("accepted").single().path("record").asText()
        assertEquals("допущение до точки internal_review", принят.path("accepted").single().path("basis").asText())
        assertEquals("assumption", Sourcing.records(store, проект)[запись]?.doc?.path("way")?.asText(), "оценка ведущего — допущение, а не факт")
        assertTrue("ось «terrain» не из профиля миссии" in принят.path("failed").single().path("error").asText(), "форма отказала своими словами")
        assertEquals(1, принят.path("pending").asInt(), "отказанное формой ждёт решения")
        assertFailsWith<IllegalStateException>("принятое второй раз не принимается") {
            ок(маршруты, "POST", "/v2/guide/sessions/$код/accept", """{"keys":["${ключи.first()}"]}""")
        }
        val отклонено = ок(маршруты, "POST", "/v2/guide/sessions/$код/reject", """{"keys":["${ключи.last()}"],"reason":"строя у нас нет"}""")
        assertEquals(0, отклонено.path("pending").asInt())
    }

    @Test
    fun `модель недоступна — ход записан словами шага, разговор не потерян`() {
        val маршруты = GuideRoutes(ведущий(), mapper)
        val код = ок(маршруты, "POST", "/v2/guide/sessions", "{}").path("code").asText()
        недоступна = true
        val с = ок(маршруты, "POST", "/v2/guide/sessions/$код/say", """{"text":"что дальше?"}""")
        assertTrue("модель недоступна" in с.path("turns").last().path("note").asText(), с.toString())
        assertTrue("сцена 7" in с.path("turns").last().path("text").asText())
        assertEquals(1, ок(маршруты, "GET", "/v2/guide/sessions").path("items").size())
    }
}
