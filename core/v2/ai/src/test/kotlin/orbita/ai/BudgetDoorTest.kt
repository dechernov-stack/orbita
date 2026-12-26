// Сторож одной двери (ЗАДАНИЕ-СЛЕДУЮЩИЙ-ШАГ-И-БЮДЖЕТ, Б3): к транспорту модели
// ходит только служба вызовов, где стоит пропуск бюджета; фоновый вызов
// `askDetached` разрешён лишь там, где тот же файл зовёт `admit` до
// постановки задания. Новый обход роняет сборку — как сторож шлюза foresight.
package orbita.ai

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class BudgetDoorTest {
    private val корень = generateSequence(File("").absoluteFile) { it.parentFile }
        .first { File(it, "settings.gradle.kts").exists() }

    private fun исходники(): Sequence<File> = File(корень, "core/v2").walkTopDown()
        .filter { it.isFile && it.extension == "kt" && "/src/main/" in it.path.replace('\\', '/') }

    /** Кому можно знать транспорт: порт, фабрика, служба вызовов и сами транспорты. */
    private val допущены = setOf("Ports.kt", "Factory.kt", "JournalService.kt", "HttpTransport.kt", "OpenRouterTransport.kt")

    @Test
    fun `транспорт модели виден только службе вызовов и самим транспортам`() {
        val обход = исходники()
            .filter { it.name !in допущены }
            .filter { Regex("""\b(Tool)?Transport\b""").containsMatchIn(it.readText()) }
            .map { it.relativeTo(корень).path }.toList()
        assertEquals(emptyList(), обход, "эти файлы знают транспорт модели и могут уйти в сеть мимо бюджета")
    }

    @Test
    fun `фоновый вызов стоит только рядом с пропуском бюджета`() {
        val безПропуска = исходники()
            .filter { it.name !in setOf("Ports.kt", "JournalService.kt") }
            .filter { "askDetached(" in it.readText() && ".admit(" !in it.readText() }
            .map { it.relativeTo(корень).path }.toList()
        assertEquals(emptyList(), безПропуска, "askDetached без admit: фоновый вызов уходит мимо бюджета")
    }
}
