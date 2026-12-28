// Помощники на шагах (ЗАДАНИЕ-ПОМОЩНИКИ-НА-ШАГАХ): машина собирает срез и
// сводку, модель предлагает телом ручной формы, ворота отбивают поимённо,
// принятие идёт той же формой и объявляет допущение. На настоящей базе;
// модель — записанные ответы.
package orbita.api

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import orbita.ai.api.AiFactory
import orbita.ai.api.Answer
import orbita.ai.api.ProviderUnavailable
import orbita.ai.api.Sourcing
import orbita.ai.api.Transport
import orbita.api.api.Actor
import orbita.api.internal.HelperRoutes
import orbita.api.internal.ModelRoutes
import orbita.api.internal.NextStep
import orbita.api.internal.SourceRoutes
import orbita.api.internal.StepHelpers
import orbita.kernel.TestDbV2
import orbita.kernel.api.Area
import orbita.kernel.api.Channel
import orbita.kernel.api.KernelFactory
import orbita.kernel.api.Provenance
import orbita.models.api.ModelsFactory
import orbita.process.api.ConditionView
import orbita.process.api.PhaseView
import orbita.process.api.SceneState
import orbita.process.api.SceneView
import orbita.programmatics.api.ProgrammaticsFactory
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class StepHelpersTest {
    private val mapper = ObjectMapper()
    private val store = KernelFactory.entityStore(TestDbV2.conn, mapper)
    private val links = KernelFactory.linkRegistry(TestDbV2.conn)
    private val проект = "PJ-9611"
    private val область = Area.Project(проект)
    private val п = mapOf("project" to проект)
    private val рп = Actor("chernov", "Чернов Д.", setOf("lead"))
    private val провенанс = Provenance(Channel.MANUAL, "chernov")

    private var ответ = ""
    private var недоступна = false
    private val вызовы = mutableListOf<String>()
    private val служба = AiFactory.service(
        store,
        Transport { промпт, модель, _, _ ->
            вызовы += промпт.lineSequence().first()
            if (недоступна) throw ProviderUnavailable("провайдер перегружен")
            Answer(ответ, модель ?: "anthropic/модель", 500, 300, costUsd = 0.02)
        },
        mapper,
    )
    private val формы = ModelRoutes(
        store, ModelsFactory.models(store, mapper), ModelsFactory.variants(store),
        ModelsFactory.impact(store, links), ProgrammaticsFactory.programmatics(store, mapper), mapper,
    )
    private val источники = SourceRoutes(store, links, канон = { _, _ -> null }, mapper = mapper)
    private val помощники = StepHelpers(
        store, служба, null, mapper,
        форма = { м, путь, p, тело -> формы.handle(м, путь, mapOf("project" to p), тело) },
        допущение = { p, запись, владелец, точка, чем ->
            val тело = mapper.createObjectNode().put("target", запись).put("way", "assumption")
                .put("owner", владелец).put("confirm_by", точка).put("validation", чем).put("author", владелец)
            источники.handle("POST", "/v2/sources", mapOf("project" to p), тело.toString(), null)
        },
    )
    private val маршруты = HelperRoutes(помощники, mapper)

    @BeforeTest
    fun чисто() {
        TestDbV2.очистить()
        вызовы.clear()
        недоступна = false
        store.create(проект, "project", область, "1", mapper.createObjectNode().put("name", "Лёд"), провенанс)
        store.create("internal_review", "gate", область, "A1", mapper.createObjectNode().put("key", "internal_review").put("title", "Внутренний обзор"), провенанс)
        store.create("G-1", "goal", область, "4", mapper.createObjectNode().put("statement", "Карта льда Севморпути раз в 3 часа"), провенанс)
        store.create("C-1", "constraint", область, "5", mapper.createObjectNode().put("type", "financial").put("statement", "Запуск — не дороже 2 млрд ₽"), провенанс)
    }

    private fun ок(метод: String, путь: String, тело: String? = null, запрос: Map<String, String> = emptyMap()): JsonNode {
        val о = маршруты.handle(метод, путь, п + запрос, тело, рп)!!
        assertTrue(о.code in 200..201, о.body.toString())
        return о.body
    }

    private fun критерий(ключ: String, название: String) =
        формы.handle("POST", "/v2/criteria", п, """{"key":"$ключ","title":"$название","direction":"min","author":"chernov"}""")

    private fun помощник(сцена: String, ключ: String) =
        ок("GET", "/v2/helpers", запрос = mapOf("scene" to сцена)).path("items").first { it.path("key").asText() == ключ }

    @Test
    fun `варианты — только по всем критериям, принятие идёт формой и объявляет допущение`() {
        // Без критериев сравнивать не с чем: модель не зовут, следующий шаг ведёт к критериям.
        assertTrue("критериев сравнения нет" in помощник("7", "aoa").path("why_not").asText())
        assertEquals("Критерии сравнения", помощники.forScene(проект, "7")?.first)
        val пустой = ок("POST", "/v2/helpers/aoa/run", """{"scene":"7"}""")
        assertTrue("критериев сравнения нет" in пустой.path("note").asText())
        assertEquals(0, вызовы.size, "помеха — модель не звали")

        критерий("revisit_h", "периодичность, ч")
        критерий("launch_cost", "стоимость запуска, млн ₽")
        assertEquals("Варианты концепции", помощники.forScene(проект, "7")?.first)
        assertTrue(помощник("7", "aoa").path("ready").asBoolean())
        ответ = """{"items":[
          {"name":"V1 · 24 КА Walker","parameters":[{"axis":"pattern","value":"walker_delta"},{"axis":"altitude","value":550},{"axis":"inclination","value":82},{"axis":"planes","value":4},{"axis":"per_plane","value":6}],
           "metrics":[{"key":"revisit_h","value":2.5,"unit":"ч"},{"key":"launch_cost","value":1800,"unit":"млн ₽"}],
           "weakness":"дорогой запуск четырьмя пусками","why":"закрывает G-1","assumptions":"периодичность по аналогу ICEYE","refs":["G-1","C-1"]},
          {"name":"V2 · ССО","parameters":[{"axis":"pattern","value":"sso"},{"axis":"altitude","value":600},{"axis":"inclination","value":97},{"axis":"planes","value":2},{"axis":"per_plane","value":6}],
           "metrics":[{"key":"revisit_h","value":6}],"why":"дёшево","assumptions":"прикидка","refs":["C-1"]},
          {"name":"V3 · со своим баллом","parameters":[{"axis":"pattern","value":"sso"},{"axis":"altitude","value":600},{"axis":"inclination","value":97},{"axis":"planes","value":2},{"axis":"per_plane","value":6}],
           "metrics":[{"key":"revisit_h","value":6},{"key":"launch_cost","value":900},{"key":"score","value":7}],"assumptions":"прикидка","refs":[]},
          {"name":"V4 · чужая ссылка","parameters":[{"axis":"pattern","value":"sso"},{"axis":"altitude","value":600},{"axis":"inclination","value":97},{"axis":"planes","value":2},{"axis":"per_plane","value":6}],
           "metrics":[{"key":"revisit_h","value":6},{"key":"launch_cost","value":900}],"assumptions":"прикидка","refs":["G-99"]},
          {"name":"V6 · чужая ось","parameters":[{"axis":"pattern","value":"sso"},{"axis":"orbit_shape","value":"ellipse"}],
           "metrics":[{"key":"revisit_h","value":6},{"key":"launch_cost","value":900}],"assumptions":"прикидка","refs":[]},
          {"name":"V5 · без допущений","parameters":[{"axis":"pattern","value":"sso"},{"axis":"altitude","value":600},{"axis":"inclination","value":97},{"axis":"planes","value":2},{"axis":"per_plane","value":6}],
           "metrics":[{"key":"revisit_h","value":6},{"key":"launch_cost","value":900}],"assumptions":"","refs":[]}
        ]}"""
        val прогон = ок("POST", "/v2/helpers/aoa/run", """{"scene":"7"}""")
        assertEquals(1, вызовы.size)
        assertEquals(1, прогон.path("proposals").size(), прогон.toString())
        val отбито = прогон.path("refused").joinToString(" | ") { it.asText() }
        assertTrue("не по всем критериям" in отбито && "launch_cost" in отбито, отбито)
        assertTrue("не из критериев проекта: score" in отбито, отбито)
        assertTrue("ссылки вне среза: G-99" in отбито, отбито)
        assertTrue("нет допущений" in отбито, отбито)
        assertTrue("ось «orbit_shape» не из профиля миссии" in отбито, "оси — из профиля, без класса — орбитальные: $отбито")
        assertTrue("критериев сравнения 2" in прогон.path("summary").asText())

        val код = прогон.path("code").asText()
        val принят = ок("POST", "/v2/helpers/runs/$код/accept", """{"keys":["p1"]}""")
        val запись = принят.path("accepted").first().path("record").asText()
        assertEquals("допущение до точки internal_review", принят.path("accepted").first().path("basis").asText())
        val вариант = store.byCode(область, запись)!!
        assertEquals(2, вариант.doc.path("metrics").size(), "показатели по обоим критериям — та же запись, что у формы")
        assertEquals(5, вариант.doc.path("parameters").size(), "значения всех осей")
        assertEquals("km", вариант.doc.path("parameters").first { it.path("axis").asText() == "altitude" }.path("unit").asText(), "единица оси дописана")
        assertEquals("walker_delta", вариант.doc.path("subgroups").first().path("pattern").asText(), "орбитальные оси — подгруппа строя выведена для ОСЗ и отчёта")
        assertEquals("assumption", Sourcing.records(store, проект)[запись]?.doc?.path("way")?.asText(), "оценка модели — допущение, а не факт")
        assertEquals(0, ок("GET", "/v2/helpers/runs/$код").path("pending").asInt())
        assertFailsWith<IllegalStateException>("решённое не принимается второй раз") {
            ок("POST", "/v2/helpers/runs/$код/accept", """{"keys":["p1"]}""")
        }
    }

    @Test
    fun `критерии без скрытого балла, модель недоступна — прогон со сводкой и причиной`() {
        критерий("revisit_h", "периодичность, ч")
        недоступна = true
        val без = ок("POST", "/v2/helpers/criteria/run", """{"scene":"A6"}""")
        assertTrue("модель недоступна (провайдер перегружен)" in без.path("note").asText(), без.toString())
        assertTrue("критериев 1" in без.path("summary").asText(), "сводка машины — и без модели")

        недоступна = false
        ответ = """{"items":[
          {"key":"total_score","title":"итоговый балл","direction":"max","assumptions":"веса экспертно","refs":["G-1"]},
          {"key":"revisit_h","title":"периодичность","direction":"min","assumptions":"из цели","refs":["G-1"]},
          {"key":"launch_cost","title":"стоимость запуска, млн ₽","direction":"min","threshold":2000,"why":"ограничение C-1","assumptions":"порог из C-1","refs":["C-1"]}
        ]}"""
        val прогон = ок("POST", "/v2/helpers/criteria/run", """{"scene":"A6"}""")
        val отбито = прогон.path("refused").joinToString(" | ") { it.asText() }
        assertTrue("сводный балл" in отбито, отбито)
        assertTrue("такой критерий уже есть" in отбито, отбито)
        ок("POST", "/v2/helpers/runs/${прогон.path("code").asText()}/accept", """{"keys":["p1"]}""")
        val с = формы.handle("GET", "/v2/criteria", п, null)!!.body.path("items").single { it.path("key").asText() == "launch_cost" }
        assertEquals(2000.0, с.path("threshold").asDouble())

        assertFailsWith<IllegalArgumentException>("помощник не своей сцены") { ок("POST", "/v2/helpers/criteria/run", """{"scene":"3"}""") }
        assertTrue("вариантов построения нет" in помощник("A9", "oda").path("why_not").asText())
    }

    @Test
    fun `технологии и оценка — узел и пакет из среза, TRL с основанием, оценка диапазоном`() {
        val ка = store.create("SC", "component", область, "7", mapper.createObjectNode().put("name", "Космический аппарат").put("level", "system").put("nature", "node"), провенанс)
        ответ = """{"items":[
          {"name":"оптическая межспутниковая связь","component":"SC","trl_current":4,"trl_required":6,"required_by":"PDR",
           "trl_basis":"стенд ЛаПлас, лётной истории нет","fallback":"радиолиния Ka","assumptions":"аналог TESAT","refs":["SC"]},
          {"name":"TRL вне шкалы","component":"SC","trl_current":12,"trl_required":6,"trl_basis":"—","assumptions":"—"},
          {"name":"чужой узел","component":"BUS-9","trl_current":5,"trl_required":6,"trl_basis":"—","assumptions":"—"},
          {"name":"без основания","component":"SC","trl_current":5,"trl_required":6,"trl_basis":"","assumptions":"—"}
        ]}"""
        val т = ок("POST", "/v2/helpers/technologies/run", """{"scene":"10"}""")
        val отбито = т.path("refused").joinToString(" | ") { it.asText() }
        assertTrue("TRL вне шкалы 1–9" in отбито && "узла «BUS-9» нет в срезе" in отбито && "TRL без основания" in отбито, отбито)
        assertTrue("основание TRL: стенд ЛаПлас" in т.path("proposals").first().path("assumptions").asText())
        ок("POST", "/v2/helpers/runs/${т.path("code").asText()}/accept", """{"keys":["p1"]}""")
        val технология = store.list(область, "technology").single()
        assertEquals(ка.id, технология.doc.path("component").asText(), "та же запись, что у формы: узел — ссылкой")
        assertTrue("ниже TRL 6: оптическая межспутниковая связь (4)" in помощник("10", "technologies").path("summary").asText())

        // Оценка: пакет WBS из среза, одно число — не оценка.
        store.create("01.SC", "wbs_package", область, "12",
            mapper.createObjectNode().put("name", "Космический аппарат").put("cross_cutting", false).also { it.putArray("pbs_refs").add(ка.id) }, провенанс)
        ответ = """{"items":[
          {"package":"01.SC","min":900,"max":1400,"method":"rom","why":"аналоги","assumptions":"по ICEYE и Kanopus-V, курс 2026"},
          {"package":"01.SC","min":1000,"max":1000,"method":"rom","assumptions":"одно число"},
          {"package":"99.X","min":1,"max":2,"method":"rom","assumptions":"—"}
        ]}"""
        val о = ок("POST", "/v2/helpers/estimate/run", """{"scene":"12"}""")
        val отбитоО = о.path("refused").joinToString(" | ") { it.asText() }
        assertTrue("не диапазон" in отбитоО && "пакета «99.X» нет в срезе" in отбитоО, отбитоО)
        val принято = ок("POST", "/v2/helpers/runs/${о.path("code").asText()}/accept", """{"keys":["p1"]}""").path("accepted").first()
        val оценка = store.byCode(область, принято.path("record").asText())
        assertNotNull(оценка, "код оценки найден по пакету: ${принято}")
        assertEquals(1400.0, оценка.doc.path("range").path("max").asDouble())
        assertEquals("assumption", Sourcing.records(store, проект)[оценка.code]?.doc?.path("way")?.asText())
        // Принятая технология с разрывом TRL сама родила пакет созревания — он
        // ещё без оценки, и сводка называет его отдельно.
        val сводка = помощник("12", "estimate").path("summary").asText()
        assertTrue("созревание без оценки" in сводка && "01.SC" !in сводка.substringAfter("созревание"), сводка)
    }

    @Test
    fun `следующий шаг сам предлагает помощника сцены — первым, если диспута ещё нет`() {
        val шаг = NextStep(store, mapper, helpers = { p, сцена -> помощники.forScene(p, сцена) })
        fun фаза(сцена: String, проверка: String) = PhaseView(
            проект, "NASA", "Pre-Phase A", сцена,
            listOf(SceneView(сцена, "сцена $сцена", 1, "lead", "?", SceneState.OPEN, emptyList(),
                exit = listOf(ConditionView("условие", проверка, passed = false, why = null)))),
            emptyList(),
        )
        val ш = шаг.of(проект, фаза("7", "baseline_concept_chosen"), null, null, emptyList())
        assertEquals("helper", ш.path("action").path("way").asText(), ш.toString())
        assertTrue("«Критерии сравнения»" in ш.path("do").asText(), ш.path("do").asText())
        assertEquals("7", ш.path("action").path("where").path("scene").asText())

        // Помехи у помощника нет только когда есть из чего: у сцены 12 без пакетов WBS — ручной ввод.
        val без = шаг.of(проект, фаза("12", "estimate_ranged"), null, null, emptyList())
        assertEquals("manual", без.path("action").path("way").asText(), без.toString())
    }

    @Test
    fun `помощник ОСЗ — только у профиля, который называет анализ oda`() {
        store.create(
            "MC-ROVER", "mission_class", Area.Library, null,
            mapper.readTree("""{"code":"MC-ROVER","name":"полигон лунохода","recommended_shelves":[],"default_constraints":[],"mandatory_models":[],"analyses":[]}"""),
            Provenance(Channel.MANUAL, "Чернов Д."),
        )
        store.create("PJ-ROVER", "project", Area.Project("PJ-ROVER"), "1",
            mapper.readTree("""{"name":"полигон","standard":"NASA-7120","mission_class":"MC-ROVER"}"""), Provenance(Channel.MANUAL, "Чернов Д."))
        val ключи = помощники.list("PJ-ROVER", "11").path("items").map { it.path("key").asText() }
        assertTrue("oda" !in ключи, "у полигона лунохода засорения орбиты нет: $ключи")
        assertTrue("oda" in помощники.list(проект, "11").path("items").map { it.path("key").asText() }, "проект без класса — как прежде")
        assertFailsWith<IllegalArgumentException> { помощники.run("PJ-ROVER", "oda", "11", "Чернов Д.") }
    }
}
