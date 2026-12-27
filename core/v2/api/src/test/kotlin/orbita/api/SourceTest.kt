// Источник у ручного ввода и у слова специалиста (ЗАДАНИЕ-ИСТОЧНИК-РУЧНОГО-ВВОДА):
// абзац материала сверяется с каноном, слово специалиста весит после его
// подтверждения, допущение объявляется с владельцем и точкой; реестр видит
// всё, проверка качества шага и замер читают то же правило. На настоящей базе.
package orbita.api

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import orbita.ai.api.AiFactory
import orbita.api.api.Actor
import orbita.api.internal.SourceRoutes
import orbita.kernel.TestDbV2
import orbita.kernel.api.Area
import orbita.kernel.api.Channel
import orbita.kernel.api.KernelFactory
import orbita.kernel.api.Provenance
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SourceTest {
    private val mapper = ObjectMapper()
    private val store = KernelFactory.entityStore(TestDbV2.conn, mapper)
    private val проект = "PJ-9601"
    private val область = Area.Project(проект)
    private val п = mapOf("project" to проект)
    private val рп = Actor("chernov", "Чернов Д.", setOf("lead"))
    private val петрова = Actor("petrova", "Петрова М.", setOf("specialist"))
    private val провенанс = Provenance(Channel.MANUAL, "chernov")

    private val маршруты = SourceRoutes(
        store, null,
        канон = { _, м -> if (м == "MAT-1") mapOf("p3" to "Заказчик — Росгидромет.  Нужна карта льда\nраз в сутки.") else null },
        mapper = mapper,
    )

    @BeforeTest
    fun чисто() {
        TestDbV2.очистить()
        store.create(проект, "project", область, "1", mapper.createObjectNode().put("name", "Лёд"), провенанс)
        store.create("MAT-1", "material", область, "2", mapper.createObjectNode().put("title", "Записка заказчика"), провенанс)
        store.create("MAT-2", "material", область, "2", mapper.createObjectNode().put("title", "Без разбора"), провенанс)
        store.create("internal_review", "gate", область, "A1", mapper.createObjectNode().put("key", "internal_review").put("title", "Внутренний обзор"), провенанс)
        listOf("ST-1" to "Росгидромет", "ST-2" to "Капитаны ледоколов", "ST-3" to "Минтранс").forEach { (к, имя) ->
            store.create(к, "stakeholder", область, "3", mapper.createObjectNode().put("name", имя).put("role", "customer"), провенанс)
        }
        store.create("NE-1", "need", область, "3", mapper.createObjectNode().put("statement", "Карта льда раз в сутки"), провенанс)
    }

    private fun ок(метод: String, путь: String, тело: String? = null, кто: Actor = рп, код: Int? = null, запрос: Map<String, String> = emptyMap()): JsonNode {
        val ответ = маршруты.handle(метод, путь, п + запрос, тело, кто)!!
        if (код != null) assertEquals(код, ответ.code, ответ.body.toString()) else assertTrue(ответ.code in 200..201, ответ.body.toString())
        return ответ.body
    }

    private fun состояние(код: String) =
        ок("GET", "/v2/sources").path("items").first { it.path("code").asText() == код }.path("state").asText()

    @Test
    fun `документ — якорь в каноне, цитата в абзаце, выдуманное отбивается`() {
        assertEquals("none", состояние("ST-1"))
        assertFailsWith<IllegalArgumentException>("абзаца нет") {
            ок("POST", "/v2/sources", """{"target":"ST-1","way":"document","material":"MAT-1","anchor":"p9"}""")
        }
        assertFailsWith<IllegalArgumentException>("цитата не из абзаца") {
            ок("POST", "/v2/sources", """{"target":"ST-1","way":"document","material":"MAT-1","anchor":"p3","quote":"заказчик — Минобороны"}""")
        }
        ок("POST", "/v2/sources", """{"target":"ST-1","way":"document","material":"MAT-2","anchor":"p3"}""", код = 409)
        // Пробелы и переносы в цитате не важны: сверяется смысл строки, а не вёрстка.
        val б = ок("POST", "/v2/sources", """{"target":"ST-1","way":"document","material":"MAT-1","anchor":"p3","quote":"нужна карта льда раз в сутки"}""")
        assertEquals("BS-0001", б.path("code").asText())
        assertEquals("document", состояние("ST-1"))
        assertEquals(1, б.path("target_version").asInt())
    }

    @Test
    fun `слово специалиста весит после его подтверждения, допущение — с владельцем и точкой`() {
        val слово = ок("POST", "/v2/sources", """{"target":"ST-2","way":"expert","expert":"petrova","role":"ледовая навигация","statement":"капитаны ледоколов — главный потребитель карты"}""")
        assertEquals("expert_pending", состояние("ST-2"))
        assertEquals(1, ок("GET", "/v2/sources/pending", запрос = mapOf("login" to "petrova")).path("items").size())
        val код = слово.path("code").asText()
        ок("POST", "/v2/sources/$код/confirm", "{}", кто = рп, код = 409)
        ок("POST", "/v2/sources/$код/confirm", "{}", кто = петрова)
        assertEquals("expert", состояние("ST-2"))
        assertEquals(0, ок("GET", "/v2/sources/pending", запрос = mapOf("login" to "petrova")).path("items").size())

        // Своё слово специалист подтверждает тем, что сам его записал.
        ок("POST", "/v2/sources", """{"target":"NE-1","way":"expert","expert":"petrova","statement":"раз в сутки — по регламенту проводки"}""", кто = петрова)
        assertEquals("expert", состояние("NE-1"))

        assertFailsWith<IllegalArgumentException>("допущение без точки") {
            ок("POST", "/v2/sources", """{"target":"ST-3","way":"assumption","owner":"chernov"}""")
        }
        ок("POST", "/v2/sources", """{"target":"ST-3","way":"assumption","owner":"chernov","confirm_by":"internal_review","validation":"письмо Минтранса"}""")
        assertEquals("assumption", состояние("ST-3"))

        val реестр = ок("GET", "/v2/sources")
        assertEquals(4, реестр.path("total").asInt())
        assertEquals(2, реестр.path("ungrounded").asInt(), "допущение и не разобранное — без источника")
        assertEquals(
            "с источником 2 из 4; без источника 2: объявлены допущениями 1, ждут слова специалиста 0, не разобраны 1",
            реестр.path("words").asText(),
        )
        assertEquals("ST-1", реестр.path("items").first().path("code").asText(), "не разобранное — первым")
        assertEquals(1, ок("GET", "/v2/sources", запрос = mapOf("state" to "assumption")).path("items").size())
    }

    @Test
    fun `правка записи делает источник устаревшим, проверка качества читает то же правило`() {
        ок("POST", "/v2/sources", """{"target":"ST-1","way":"document","material":"MAT-1","anchor":"p3"}""")
        val было = store.byCode(область, "ST-1")!!
        store.update(было.id, (было.doc.deepCopy() as com.fasterxml.jackson.databind.node.ObjectNode).put("name", "Росгидромет (ААНИИ)"), провенанс)
        val строка = ок("GET", "/v2/sources").path("items").first { it.path("code").asText() == "ST-1" }
        assertTrue(строка.path("stale").asBoolean())
        assertTrue("запись с тех пор правили" in строка.path("words").asText())

        ок("POST", "/v2/sources", """{"target":"ST-2","way":"assumption","owner":"chernov","confirm_by":"internal_review"}""")
        val качество = AiFactory.quality(store, null, null, mapper)
        val основания = качество.rules(проект, "3").filter { it.kind == "basis" }.joinToString { it.text }
        assertTrue("Росгидромет" !in основания, "у стороны с абзацем материала основание есть: $основания")
        assertTrue("Капитаны ледоколов" in основания, "объявленное допущение — всё ещё не факт: $основания")
        assertTrue("Минтранс" in основания)

        assertFailsWith<IllegalArgumentException>("у вида без значений источник не ведётся") {
            ок("POST", "/v2/sources", """{"target":"internal_review","way":"assumption","owner":"chernov","confirm_by":"internal_review"}""")
        }
    }
}
