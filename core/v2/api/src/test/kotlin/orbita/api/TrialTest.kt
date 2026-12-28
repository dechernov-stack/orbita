// Замер (ЗАДАНИЕ-ЗАМЕР): время от создания проекта до точек без перерывов,
// отметки ведущего, снимок мер на конце и сравнение двух прогонов одной
// миссии — нынешним путём и с ведением. На настоящей базе; часы — тестовые.
package orbita.api

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import orbita.api.api.Actor
import orbita.api.internal.TrialRoutes
import orbita.kernel.TestDbV2
import orbita.kernel.api.Area
import orbita.kernel.api.Channel
import orbita.kernel.api.KernelFactory
import orbita.kernel.api.Provenance
import java.time.OffsetDateTime
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TrialTest {
    private val mapper = ObjectMapper()
    private val store = KernelFactory.entityStore(TestDbV2.conn, mapper)
    private val нынешний = "PJ-9501"
    private val сВедением = "PJ-9502"
    private val сВедущим = "PJ-9503"
    private val ведущий = Actor("ivanov", "Иванов И.", setOf("specialist"))
    private val провенанс = Provenance(Channel.MANUAL, "тест")

    private val начало = mutableMapOf<String, OffsetDateTime>()
    private val пройдено = mutableMapOf<String, MutableMap<String, String>>()
    private val расход = mutableMapOf<String, Double>()
    private var часы: OffsetDateTime = OffsetDateTime.now()

    private val маршруты = TrialRoutes(
        store, mapper,
        маршрут = {
            TrialRoutes.Маршрут(
                scenes = listOf("1" to "Открыть проект", "2" to "Замысел", "3" to "Стороны", "A1" to "Развёртывание фазы"),
                gates = listOf("MCR" to "MCR", "KDP-A" to "KDP-A", "KDP-B" to "KDP-B"),
            )
        },
        проверяемые = { setOf("2", "3") },
        точки = { p -> пройдено[p].orEmpty() },
        расход = { p -> (расход[p] ?: 0.0) to 0 },
        источники = { mapOf("document" to 3, "expert" to 1, "expert_pending" to 1, "assumption" to 2, "none" to 0) },
        поВидам = { mapOf("guide_turn" to 1.2, "guide_profile" to 0.3, "read" to 5.0) },
        сейчас = { часы },
    )

    @BeforeTest
    fun чисто() {
        TestDbV2.очистить()
        пройдено.clear()
        расход.clear()
        listOf(нынешний, сВедением, сВедущим).forEach { код ->
            val п = store.create(код, "project", Area.Project(код), "1", mapper.createObjectNode().put("name", "Ледовая разведка"), провенанс)
            начало[код] = п.createdAt
        }
    }

    private fun через(проект: String, минут: Long) = начало.getValue(проект).plusMinutes(минут)

    private fun ок(проект: String, метод: String, путь: String, тело: String? = null, код: Int? = null, запрос: Map<String, String> = emptyMap()): JsonNode {
        val ответ = маршруты.handle(метод, путь, mapOf("project" to проект) + запрос, тело, ведущий)!!
        if (код != null) assertEquals(код, ответ.code, ответ.body.toString()) else assertTrue(ответ.code in 200..201, ответ.body.toString())
        return ответ.body
    }

    @Test
    fun `прогон — время от создания проекта без перерыва, точки по решениям, снимок на конце`() {
        часы = через(нынешний, 10)
        val начат = ок(нынешний, "POST", "/v2/trials", """{"path":"current","mission":"Ледовая разведка","tester":"Сидоров П."}""")
        val код = начат.path("code").asText()
        assertEquals("TR-0001", код)
        assertEquals(начало.getValue(нынешний).toString(), начат.path("started_at").asText(), "мера — от создания проекта")
        assertEquals(10.0, начат.path("active_minutes").asDouble())
        assertEquals("Иванов И.", начат.path("observer").asText())

        ок(нынешний, "POST", "/v2/trials", """{"path":"guided","mission":"Ледовая разведка","tester":"Сидоров П."}""", код = 409)

        часы = через(нынешний, 30)
        ок(нынешний, "POST", "/v2/trials/$код/mark", """{"kind":"question","scene":"3"}""")
        assertTrue(runCatching { ок(нынешний, "POST", "/v2/trials/$код/mark", """{"kind":"help"}""") }.isFailure, "обращение без слов не разобрать")
        ок(нынешний, "POST", "/v2/trials/$код/mark", """{"kind":"help","text":"не нашёл, где базировать требования"}""")

        часы = через(нынешний, 60)
        ок(нынешний, "POST", "/v2/trials/$код/pause", """{"reason":"обед"}""")
        часы = через(нынешний, 120)
        val стоит = ок(нынешний, "GET", "/v2/trials/$код")
        assertEquals("paused", стоит.path("stage").asText())
        assertEquals(60.0, стоит.path("active_minutes").asDouble(), "перерыв время не тратит")
        ок(нынешний, "POST", "/v2/trials/$код/resume", "{}")

        пройдено[нынешний] = mutableMapOf("MCR" to через(нынешний, 150).toString())
        часы = через(нынешний, 200)
        расход[нынешний] = 3.456
        val конец = ок(нынешний, "POST", "/v2/trials/$код/finish", "{}")
        assertEquals("finished", конец.path("stage").asText())
        assertEquals(140.0, конец.path("active_minutes").asDouble())
        assertEquals("2 ч 20 мин", конец.path("active_words").asText())
        assertEquals(90.0, конец.path("gates").get(0).path("minutes").asDouble(), "MCR в 150-ю минуту минус час перерыва")
        assertEquals(listOf("1", "A1"), конец.path("unchecked_scenes").map { it.path("scene").asText() })
        val меры = конец.path("measures").associateBy { it.path("key").asText() }
        assertEquals("1", меры.getValue("questions").path("words").asText())
        assertEquals(false, меры.getValue("questions").path("ok").asBoolean())
        assertEquals("2 из 4", меры.getValue("unchecked").path("words").asText())
        assertEquals("3.46 $", меры.getValue("cost").path("words").asText())
        assertEquals(true, меры.getValue("cost").path("ok").asBoolean())
        assertEquals(1, меры.getValue("help").path("value").asInt())
        assertTrue(меры.getValue("time").path("value").isNull, "KDP-B не пройдена — времени до неё нет")
        assertEquals("3: объявлены допущениями 2, ждут слова специалиста 1, не разобраны 0", меры.getValue("unsourced").path("words").asText())
        assertEquals(true, меры.getValue("unsourced").path("ok").asBoolean(), "неразобранных нет — ни одно не выдаёт себя за факт")

        // Снимок: позднейшие решения и расходы меры завершённого прогона не меняют.
        пройдено[нынешний]!!["KDP-A"] = через(нынешний, 210).toString()
        расход[нынешний] = 9.0
        часы = через(нынешний, 400)
        val позже = ок(нынешний, "GET", "/v2/trials/$код")
        assertEquals(1, позже.path("gates").size())
        assertEquals(140.0, позже.path("active_minutes").asDouble())
        ок(нынешний, "POST", "/v2/trials/$код/mark", """{"kind":"question"}""", код = 409)
    }

    @Test
    fun `сравнение — нынешний путь против ведения по общей последней точке`() {
        часы = через(нынешний, 1)
        val а = ок(нынешний, "POST", "/v2/trials", """{"path":"current","mission":"Ледовая разведка","tester":"Сидоров П."}""").path("code").asText()
        пройдено[нынешний] = mutableMapOf("MCR" to через(нынешний, 300).toString(), "KDP-A" to через(нынешний, 600).toString())
        часы = через(нынешний, 700)
        ок(нынешний, "POST", "/v2/trials/$а/finish", "{}")

        // Оба одним путём — сравнивать нечего; сравнение берёт последний прогон проекта.
        часы = через(сВедением, 1)
        val лишний = ок(сВедением, "POST", "/v2/trials", """{"path":"current","mission":"Ледовая разведка","tester":"Петрова М."}""").path("code").asText()
        ок(нынешний, "GET", "/v2/trials/compare", код = 409, запрос = mapOf("other" to сВедением))
        ок(сВедением, "POST", "/v2/trials/$лишний/finish", "{}")

        часы = через(сВедением, 1)
        val б = ок(сВедением, "POST", "/v2/trials", """{"path":"guided","mission":"ледовая разведка ","tester":"Петрова М."}""").path("code").asText()
        пройдено[сВедением] = mutableMapOf("MCR" to через(сВедением, 120).toString(), "KDP-A" to через(сВедением, 240).toString())
        часы = через(сВедением, 250)
        ок(сВедением, "POST", "/v2/trials/$б/mark", """{"kind":"question","scene":"7"}""")

        val с = ок(сВедением, "GET", "/v2/trials/compare", запрос = mapOf("other" to нынешний))
        assertEquals("current", с.path("base").path("path").asText(), "стороны по пути, а не по порядку в запросе")
        assertEquals("с ведением", с.path("tried_label").asText())
        assertEquals("до KDP-A: с ведением 4 ч 00 мин, нынешним путём 10 ч 00 мин — с ведением быстрее на 60 %", с.path("headline").asText())
        assertEquals(60, с.path("speedup_percent").asInt())
        assertEquals(listOf("MCR", "KDP-A"), с.path("gates").map { it.path("gate").asText() })
        assertEquals("с ведением быстрее на 60 %", с.path("gates").get(0).path("words").asText())
        val предупреждения = с.path("warnings").map { it.asText() }
        assertEquals(1, предупреждения.size, "миссия та же без учёта регистра; не завершён один прогон: $предупреждения")
        assertTrue("ещё не завершён" in предупреждения[0])
        val вопросы = с.path("measures").first { it.path("key").asText() == "questions" }
        assertEquals("0", вопросы.path("base").asText())
        assertEquals("1", вопросы.path("tried").asText())
        assertEquals(false, вопросы.path("tried_ok").asBoolean())
    }

    private fun разговор(проект: String, ходы: List<Pair<Int, String>>, предложения: String, отбито: Int) {
        val turns = ходы.joinToString(",") { (n, роль) ->
            """{"n":$n,"role":"$роль","text":"ход $n","at":"${через(проект, n * 10L)}"}"""
        }
        store.create(
            "GS-0001", "guide_session", Area.Project(проект), "4",
            mapper.readTree(
                """{"author":"petrova","turns":[$turns],"proposals":[$предложения],"expertise":[],
                    "refused":[${(1..отбито).joinToString(",") { "\"отбито $it\"" }}]}""",
            ),
            провенанс,
        )
    }

    @Test
    fun `с ведущим — меры разговора, экспертизы и профиля, сравнение с нынешним путём`() {
        // Нынешним путём — библиотечный класс; разговор с ведущим всё же был: путь не чистый.
        store.create("MC-EO", "mission_class", Area.Library, null, mapper.readTree("""{"code":"MC-EO","name":"ДЗЗ","recommended_shelves":[],"default_constraints":[],"mandatory_models":[]}"""), провенанс)
        store.byCode(Area.Project(нынешний), нынешний)!!.let {
            store.update(it.id, (it.doc.deepCopy() as com.fasterxml.jackson.databind.node.ObjectNode).put("mission_class", "MC-EO"), провенанс)
        }
        разговор(нынешний, listOf(1 to "pm", 2 to "guide"), "", 0)
        часы = через(нынешний, 1)
        val а = ок(нынешний, "POST", "/v2/trials", """{"path":"current","mission":"Полигон лунохода","tester":"Сидоров П."}""").path("code").asText()
        пройдено[нынешний] = mutableMapOf("MCR" to через(нынешний, 400).toString())
        часы = через(нынешний, 500)
        ок(нынешний, "POST", "/v2/trials/$а/finish", "{}")

        // С ведущим — профиль собран в проекте, предложения решены и ждут, экспертиза поставлена.
        val область = Area.Project(сВедущим)
        store.create("PF-$сВедущим", "mission_class", область, null, mapper.readTree("""{"code":"PF-$сВедущим","name":"виртуальный полигон лунохода","recommended_shelves":[],"default_constraints":[],"mandatory_models":[],"origin":"$сВедущим"}"""), провенанс)
        store.byCode(область, сВедущим)!!.let {
            store.update(it.id, (it.doc.deepCopy() as com.fasterxml.jackson.databind.node.ObjectNode).put("mission_class", "PF-$сВедущим"), провенанс)
        }
        fun предложение(ключ: String, ход: Int, состояние: String, когда: Long?) =
            """{"key":"$ключ","turn":$ход,"title":"т","target_kind":"need","body":"{}","state":"$состояние"${когда?.let { ",\"at\":\"${через(сВедущим, it)}\"" } ?: ""}}"""
        разговор(
            сВедущим, listOf(1 to "pm", 2 to "guide", 3 to "pm", 4 to "guide", 5 to "pm", 6 to "guide"),
            listOf(
                предложение("p1", 2, "accepted", 25), предложение("p2", 2, "accepted", 26), предложение("p3", 4, "rejected", 45),
                предложение("p4", 6, "pending", null),
                // Принято уже после снимка: на момент снимка ждёт.
                предложение("p5", 6, "accepted", 900),
            ).joinToString(","),
            2,
        )
        store.create(
            "EX-0001", "expertise_request", область, "4",
            mapper.readTree(
                """{"object":"TERRAIN","object_kind":"technology","question_class":"trl","question":"TRL модели грунта?","horizon":{"gate":"MCR"},
                    "level":"L1","floor":1,"budget_usd":5,"state":"decided","applied":{"field":"trl_current","value":4,"version":1,"by":"petrova","at":"${через(сВедущим, 70)}"}}""",
            ),
            провенанс,
        )
        часы = через(сВедущим, 1)
        val б = ок(сВедущим, "POST", "/v2/trials", """{"path":"guide","mission":"Полигон лунохода","tester":"Петрова М."}""").path("code").asText()
        пройдено[сВедущим] = mutableMapOf("MCR" to через(сВедущим, 100).toString())
        часы = через(сВедущим, 300)
        val конец = ок(сВедущим, "POST", "/v2/trials/$б/finish", "{}")
        val меры = конец.path("measures").associateBy { it.path("key").asText() }
        assertEquals("ответов 3 на реплики 3 · вызовы ведущего 1.50 $", меры.getValue("guide_turns").path("words").asText())
        assertEquals("принято 2 из 5, отклонено 1, ждут 2; отбито машиной 2", меры.getValue("guide_proposals").path("words").asText())
        assertEquals("запросов 1: решено 1, перенесено в записи 1", меры.getValue("expertise").path("words").asText())
        assertTrue(меры.getValue("profile").path("words").asText().startsWith("PF-$сВедущим «виртуальный полигон лунохода» — собран в проекте"), меры.getValue("profile").toString())
        assertTrue(меры.getValue("guide_proposals").path("ok").isNull, "у мер ведущего цели нет — это разбор")
        val снимок = store.byCode(область, б)!!.doc.path("result")
        assertEquals(3, снимок.path("guide").path("turns").asInt(), "меры ведущего — в снимке: $снимок")

        val с = ок(нынешний, "GET", "/v2/trials/compare", запрос = mapOf("other" to сВедущим))
        assertEquals("current", с.path("base").path("path").asText())
        assertEquals("guide", с.path("tried").path("path").asText())
        assertEquals("до MCR: с ведущим 1 ч 40 мин, нынешним путём 6 ч 40 мин — с ведущим быстрее на 75 %", с.path("headline").asText())
        val предупреждения = с.path("warnings").map { it.asText() }
        assertTrue(предупреждения.any { "роды миссии разные" in it && "MC-EO «ДЗЗ»" in it && "PF-$сВедущим" in it }, предупреждения.toString())
        assertTrue(предупреждения.any { "был разговор с ведущим — ответов 1: путь не чистый" in it }, предупреждения.toString())
        val профиль = с.path("measures").first { it.path("key").asText() == "profile" }
        assertEquals("MC-EO «ДЗЗ» — из библиотеки", профиль.path("base").asText())

        // Ведение против ведущего — база теперь ведение; одним путём — отказ со словами.
        часы = через(сВедением, 1)
        ок(сВедением, "POST", "/v2/trials", """{"path":"guide","mission":"Полигон лунохода","tester":"Козлов К."}""")
        val отказ = ок(сВедущим, "GET", "/v2/trials/compare", код = 409, запрос = mapOf("other" to сВедением))
        assertEquals("оба прогона одним путём (с ведущим): сравнивают два разных пути", отказ.path("error").asText())
    }

    @Test
    fun `слова времени и разницы`() {
        assertEquals("45 мин", TrialRoutes.время(45.0))
        assertEquals("1 ч 05 мин", TrialRoutes.время(65.0))
        assertEquals("с ведением медленнее на 25 %", TrialRoutes.разница(100.0, 125.0))
        assertEquals("одинаково", TrialRoutes.разница(100.0, 100.0))
    }
}
