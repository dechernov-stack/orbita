// Условия рода миссии (КОНЦЕПЦИЯ-ВЕДУЩИЙ-И-ПРОФИЛИ-МИССИЙ §3.1, этап Э1):
// условие шаблона с полем `profile` — анализ рода миссии. Движок показывает
// его, только если профиль проекта называет этот анализ; профиля нет —
// условия шаблона все, как прежде.
package orbita.process

import com.fasterxml.jackson.databind.ObjectMapper
import orbita.process.api.GateEvaluator
import orbita.process.api.ProcessFactory
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ProfileConditionsTest {
    private val mapper = ObjectMapper()
    private val корень: Path = generateSequence(Path.of("").toAbsolutePath()) { it.parent }
        .first { it.resolve("docs/tz/v2").toFile().isDirectory }
    private val шаблон = mapper.readTree(
        корень.resolve("docs/tz/v2/полки-порождённые/ШАБЛОН-ФАЗЫ-PRE-A-NASA.json").toFile(),
    )
    private val оценщик = object : GateEvaluator {
        override fun why(project: String, check: String): String? = null
    }

    private fun условия11(анализы: Map<String, Set<String>?>) = ProcessFactory.engine(
        template = { шаблон },
        evaluator = оценщик,
        passedGates = { mutableSetOf() },
        gatePlan = { emptyMap() },
        profileAnalyses = { p -> анализы[p] },
    ).let { д -> анализы.keys.associateWith { p -> д.view(p).scenes.first { it.key == "11" }.exit.map { it.check } } }

    @Test
    fun `ОСЗ видна у орбитального профиля, не видна у профиля без неё, без профиля — как прежде`() {
        val условия = условия11(mapOf("ORBIT" to setOf("oda"), "ROVER" to emptySet(), "OLD" to null))
        assertTrue("oda_started" in условия.getValue("ORBIT"), "орбитальный профиль называет ОСЗ")
        assertTrue("oda_started" !in условия.getValue("ROVER"), "у полигона лунохода засорения орбиты нет")
        assertTrue("oda_started" in условия.getValue("OLD"), "проект без класса живёт по шаблону как прежде")
        assertEquals(
            условия.getValue("ORBIT") - "oda_started", условия.getValue("ROVER"),
            "общие условия сцены у всех профилей одни",
        )
    }
}
