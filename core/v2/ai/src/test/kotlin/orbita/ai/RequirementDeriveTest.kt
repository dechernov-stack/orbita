// Деривация требований вниз (§2.1 шипа 6) — образец помощника Phase A.
//
// Проверяется НЕ «модель ответила», а машинные ворота помощника: уровень
// дочернего требования выводится из ВИДА УЗЛА (диф 29.09), модель его не
// выбирает; без ступени и без родителя деривации нет; родитель обязан быть в
// срезе и ступенью строго ВЫШЕ по порядку правила, не перечня. Годное ложится
// предложением с основанием-РОДИТЕЛЕМ (Basis.Entity) в РУЧНОЙ прогон с пакетом
// деривации. Канал к модели подменён.
//
// Единицу из справочника и «сумму долей бюджета ≤ родителя» ставит помощник
// мер (§2.1-C2) — здесь их ещё нет.
package orbita.ai

import com.fasterxml.jackson.databind.node.ObjectNode
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import orbita.ai.api.AiFactory
import orbita.ai.api.Answer
import orbita.ai.api.Basis
import orbita.ai.api.Transport
import orbita.ai.internal.RequirementDeriver
import orbita.ai.internal.Synthesizer
import orbita.kernel.api.Area
import orbita.kernel.api.Channel
import orbita.kernel.api.Provenance
import orbita.knowledge.api.Bound
import orbita.knowledge.api.BudgetState
import orbita.knowledge.api.Budgets
import orbita.knowledge.api.Canonical
import orbita.knowledge.api.KnowledgeFactory
import orbita.knowledge.api.Measures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RequirementDeriveTest {

    private val mapper = ObjectMapper()
    private val store = ПамятьПоля()
    private val знания = KnowledgeFactory.intake(store, null, mapper)
    private val канал = КаналДеривации()
    private val служба = AiFactory.service(store, канал, mapper)
    private val меры = ЗаглушкаМер(setOf("кг", "Вт", "мин", "%"))
    private val деривер = RequirementDeriver(store, знания, служба, меры, mapper = mapper)
    private val синтез = Synthesizer(store, знания, служба, mapper)

    @Test
    fun `годная деривация — уровень из вида узла, основание-родитель, ручной прогон`() {
        схема(видУзла = "element") // узел-элемент под системным корнем с требованием RQ-S-1
        канал.ответ = """
            {"requirements":[
              {"id":"r1","derives_from":"RQ-S-1",
               "title":"Масса приёмного модуля","statement":"Приёмный модуль не тяжелее 4 кг.",
               "measure":{"value":"4","unit":"кг"},"why":"доля массового бюджета КА"}
            ]}
        """.trimIndent()

        val прогон = деривер.deriveInto(ПРОЕКТ, "C-0007", АВТОР, синтез)

        assertEquals("manual", прогон.trigger, "прогон помощника — ручной")
        val предложение = прогон.diff.new.single()
        assertEquals("requirement", предложение.concept)
        assertEquals("element", предложение.payload["level"], "уровень выведен из вида узла, не из ответа модели")
        assertTrue("кг" in (предложение.payload["measure"] ?: ""), "показатель с единицей справочника — в поле")
        val основание = предложение.basis.single()
        assertTrue(основание is Basis.Entity, "основание деривации — родительское требование, не факт")
        assertEquals("RQ-S-1", (основание as Basis.Entity).code, "основание — код родителя из среза")
        assertEquals(узелId, предложение.payload["carrier"], "носитель дочернего требования — этот узел (id)")

        // Помощника отличает package_kind на карточке, не код понятия (диф 28.09).
        val карточка = store.list(Area.Project(ПРОЕКТ), "proposal").single()
        assertEquals("requirement_derivation", карточка.doc.path("package_kind").asText())
    }

    @Test
    fun `срез-подсказка показывает показатель родителя в канонической единице`() {
        // Долг живой модели 10.10: сырой «[≤ 180 Вт·с]» звал модель в размерность
        // энергии, а ворота родителя держат мощность — 5 отказов было сводимостью
        // «Вт·с» против «Вт». Подсказка показывает канон размерности, как у ворот.
        схемаСМерой("≤ 180", "Вт")

        деривер.deriveInto(ПРОЕКТ, "C-0007", АВТОР, синтез)

        assertTrue("[180 Вт]" in канал.промпты.single(), "показатель родителя — в каноне: ${канал.промпты.single()}")
    }

    @Test
    fun `ворота — родителя нет среди требований узла и предков — отбито`() {
        схема(видУзла = "element")
        канал.ответ = """
            {"requirements":[
              {"id":"r1","derives_from":"RQ-НЕТ","statement":"Требование без родителя.","why":"—"}
            ]}
        """.trimIndent()

        val прогон = деривер.deriveInto(ПРОЕКТ, "C-0007", АВТОР, синтез)

        assertTrue(прогон.diff.new.isEmpty(), "требование с несуществующим родителем в прогон не идёт")
        assertTrue("RQ-НЕТ" in (прогон.note ?: ""), "отказ назван поимённо: ${прогон.note}")
    }

    @Test
    fun `ворота — ступень узла не ниже ступени родителя — отбито`() {
        // Узел вида system → ступень требований system, родитель тоже system:
        // это не деривация вниз (сравнение по порядку правила, не перечня).
        схема(видУзла = "system")
        канал.ответ = """
            {"requirements":[
              {"id":"r1","derives_from":"RQ-S-1","statement":"То же по ступени, не ниже.","why":"—"}
            ]}
        """.trimIndent()

        val прогон = деривер.deriveInto(ПРОЕКТ, "C-0007", АВТОР, синтез)

        assertTrue(прогон.diff.new.isEmpty(), "равная ступень — не деривация")
        assertTrue("не выше" in (прогон.note ?: ""), "отказ называет причину: ${прогон.note}")
    }

    @Test
    fun `ворота — единица показателя вне справочника — отбито`() {
        схема(видУзла = "element")
        канал.ответ = """
            {"requirements":[
              {"id":"r1","derives_from":"RQ-S-1","statement":"Модуль не тяжелее 4 мдж.",
               "measure":{"value":"4","unit":"мдж"},"why":"опечатка единицы"}
            ]}
        """.trimIndent()

        val прогон = деривер.deriveInto(ПРОЕКТ, "C-0007", АВТОР, синтез)

        assertTrue(прогон.diff.new.isEmpty(), "мерное требование с единицей вне справочника не идёт")
        assertTrue("мдж" in (прогон.note ?: ""), "отказ называет единицу: ${прогон.note}")
    }

    @Test
    fun `не-бюджетный мерный родитель — доли не складываются, два «не меньше 99» проходят`() {
        // Ключ правки владельца: покрытие/доступность — не бюджет, доли не
        // суммируются. Два ребёнка «≥ 99 %» под родителем «≥ 99 %» — оба годны.
        схемаСМерой("≥ 99", "%")
        канал.ответ = """
            {"requirements":[
              {"id":"r1","derives_from":"RQ-S-1","statement":"Канал А доступен не ниже 99 %.","measure":{"value":"≥ 99","unit":"%"},"why":"—"},
              {"id":"r2","derives_from":"RQ-S-1","statement":"Канал Б доступен не ниже 99 %.","measure":{"value":"≥ 99","unit":"%"},"why":"—"}
            ]}
        """.trimIndent()

        val прогон = деривер.deriveInto(ПРОЕКТ, "C-0007", АВТОР, синтез)

        assertEquals(2, прогон.diff.new.size, "доли не бюджета не складываются — оба «≥ 99» годны, не «1,8 > 0,99»")
    }

    @Test
    fun `ворота — ребёнок мягче родителя (противоположный знак) — отбит один, партия живёт`() {
        схемаСМерой("≤ 180", "мин") // родитель: не дольше 180 мин
        канал.ответ = """
            {"requirements":[
              {"id":"r1","derives_from":"RQ-S-1","statement":"Модуль А отвечает не дольше 120 мин.","measure":{"value":"≤ 120","unit":"мин"},"why":"строже — годно"},
              {"id":"r2","derives_from":"RQ-S-1","statement":"Модуль Б отвечает не быстрее 10 мин.","measure":{"value":"≥ 10","unit":"мин"},"why":"противоположный знак — мягче"}
            ]}
        """.trimIndent()

        val прогон = деривер.deriveInto(ПРОЕКТ, "C-0007", АВТОР, синтез)

        assertEquals(1, прогон.diff.new.size, "строгий ребёнок живёт, мягкий отбит — отказ предложения, не партии")
        assertEquals("≤ 120", прогон.diff.new.single().payload["measure"]?.let { mapper.readTree(it).path("value").asText() })
        assertTrue("мягче" in (прогон.note ?: ""), "отказ называет ослабление: ${прогон.note}")
    }

    @Test
    fun `ворота — ребёнок мягче родителя по значению — отбит`() {
        схемаСМерой("≤ 180", "мин")
        канал.ответ = """
            {"requirements":[
              {"id":"r1","derives_from":"RQ-S-1","statement":"Модуль отвечает не дольше 200 мин.","measure":{"value":"≤ 200","unit":"мин"},"why":"200 > 180 — мягче"}
            ]}
        """.trimIndent()

        val прогон = деривер.deriveInto(ПРОЕКТ, "C-0007", АВТОР, синтез)

        assertTrue(прогон.diff.new.isEmpty(), "≤ 200 мягче родителя ≤ 180 — отбито")
        assertTrue("мягче" in (прогон.note ?: ""), "причина названа: ${прогон.note}")
    }

    @Test
    fun `бюджет — помета при предложении о сумме долей сверх потолка, без отказа`() {
        // Родитель RQ-S-1 — потолок бюджета 100 кг, принято 60. Два предложения
        // по 30 → 60 + 60 = 120 > 100: помета, но НЕ отказ (доли делит человек).
        схема(видУзла = "element")
        val дериверБ = RequirementDeriver(
            store, знания, служба, меры,
            ЗаглушкаБюджетов(mapOf("RQ-S-1" to BudgetState(100.0, "кг", "dim:кг", reservePct = null, accepted = 60.0))),
            mapper,
        )
        канал.ответ = """
            {"requirements":[
              {"id":"r1","derives_from":"RQ-S-1","statement":"Модуль А не тяжелее 30 кг.","measure":{"value":"≤ 30","unit":"кг"},"why":"—"},
              {"id":"r2","derives_from":"RQ-S-1","statement":"Модуль Б не тяжелее 30 кг.","measure":{"value":"≤ 30","unit":"кг"},"why":"—"}
            ]}
        """.trimIndent()

        val прогон = дериверБ.deriveInto(ПРОЕКТ, "C-0007", АВТОР, синтез)

        assertEquals(2, прогон.diff.new.size, "бюджет при предложении не отбивает — обе доли в прогоне")
        assertTrue("при потолке 100" in (прогон.note ?: ""), "помета о сумме против потолка: ${прогон.note}")
        assertTrue("резерв не задан числом" in (прогон.note ?: ""), "резерв не числом — помета: ${прогон.note}")
    }

    @Test
    fun `ворота — цена долларовой мелочью — отбито`() {
        // Живой отбой 14.10: «стоимость терминала ≤ 1e-6 млн $» — доллар за
        // терминал, унаследовано от мусорной меры раздачи целей SR-0039.
        // Ворота адекватности (ответ владельца): ниже 10 $ в базовой валюте —
        // отказ, приводит в сообщении базовую цену.
        схема(видУзла = "element")
        val дериверД = дериверСМерами(ЗаглушкаМер(setOf("млн $"), mapOf("млн $" to "деньги")))
        канал.ответ = """
            {"requirements":[
              {"id":"r1","derives_from":"RQ-S-1","statement":"Терминал не дороже долларовой мелочи.",
               "measure":{"value":"0.000001","unit":"млн $"},"why":"искажённая массовка"}
            ]}
        """.trimIndent()

        val прогон = дериверД.deriveInto(ПРОЕКТ, "C-0007", АВТОР, синтез)

        assertTrue(прогон.diff.new.isEmpty(), "доллар за терминал вне адекватного порядка — отбито")
        assertTrue("адекватного порядка" in (прогон.note ?: ""), "отказ называет ворота: ${прогон.note}")
        assertTrue("1 $" in (прогон.note ?: ""), "отказ показывает цену в базовой валюте: ${прогон.note}")
    }

    @Test
    fun `ворота — адекватная цена проходит, рублевая мелочь отбита`() {
        // 50 тыс $ — годно; 50 ₽ — отбито, 500 тыс ₽ — годно: пороги своей шкалы.
        схема(видУзла = "element")
        val дериверД = дериверСМерами(
            ЗаглушкаМер(setOf("млн $", "руб", "тыс. руб"), mapOf("млн $" to "деньги", "руб" to "деньги", "тыс. руб" to "деньги")),
        )
        канал.ответ = """
            {"requirements":[
              {"id":"r1","derives_from":"RQ-S-1","statement":"Терминал не дороже 50 тысяч долларов.",
               "measure":{"value":"0.05","unit":"млн $"},"why":"адекватная цена"},
              {"id":"r2","derives_from":"RQ-S-1","statement":"Комплектующее за 50 рублей.",
               "measure":{"value":"50","unit":"руб"},"why":"рублевая мелочь"},
              {"id":"r3","derives_from":"RQ-S-1","statement":"Узел не дороже 500 тысяч рублей.",
               "measure":{"value":"500","unit":"тыс. руб"},"why":"адекватная цена"}
            ]}
        """.trimIndent()

        val прогон = дериверД.deriveInto(ПРОЕКТ, "C-0007", АВТОР, синтез)

        assertEquals(2, прогон.diff.new.size, "две адекватные цены живут, рублевая мелочь отбита")
        assertTrue("адекватного порядка" in (прогон.note ?: ""), "отказ называет ворота: ${прогон.note}")
    }

    @Test
    fun `естественная мера — мелочь в млн долл приведена, долларовая цена читается в своей единице`() {
        // Решение владельца 30.12: в таких случаях предлагать естественные меры —
        // доллары, килограммы. Справочник — настоящая полка единиц: «млн $»
        // курсовая единица, в канон не сводится, и ворота цены раньше отбивали
        // любую долларовую меру словами «не сводится к границе».
        схема(видУзла = "element")
        val корень = generateSequence(java.io.File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .first { java.io.File(it, "docs/tz/v2/полки-порождённые").isDirectory }
        val полка = mapper.readTree(java.io.File(корень, "docs/tz/v2/полки-порождённые/ПОЛКА-ЕДИНИЦЫ.json"))
        полка.path("items").forEach { з ->
            store.create(з.path("code").asText(), "unit", Area.Library, null, (з.deepCopy() as ObjectNode).apply { remove("code") }, Provenance(Channel.SHELF, "полка"))
        }
        val дериверД = дериверСМерами(KnowledgeFactory.measures(store, mapper))
        канал.ответ = """
            {"requirements":[
              {"id":"r1","derives_from":"RQ-S-1","statement":"Терминал не дороже долларовой мелочи.",
               "measure":{"value":"0.000001","unit":"млн $"},"why":"искажённая массовка"},
              {"id":"r2","derives_from":"RQ-S-1","statement":"Терминал не дороже 50 тысяч долларов.",
               "measure":{"value":"≤ 0.05","unit":"млн $"},"why":"адекватная цена"}
            ]}
        """.trimIndent()

        val прогон = дериверД.deriveInto(ПРОЕКТ, "C-0007", АВТОР, синтез)
        val заметка = прогон.note ?: ""
        assertTrue("мера r1 0.000001 млн $ → 1 долл" in заметка, "приведение — пометой прогона: $заметка")
        assertTrue("ценовая граница 1 долл ≈ 1 $ вне адекватного порядка" in заметка, "доллар за терминал отбит уже в естественной записи: $заметка")
        assertEquals(1, прогон.diff.new.size, "50 тыс $ проходит: цена читается в своей единице")
    }

    @Test
    fun `ворота — немонетарная мера ценовых ворот не касается`() {
        // Время вне денежных порогов по-прежнему проходит (регрессия смежных ворот).
        схемаСМерой("≤ 900", "мин")
        канал.ответ = """
            {"requirements":[
              {"id":"r1","derives_from":"RQ-S-1","statement":"Модуль отвечает не дольше 120 мин.",
               "measure":{"value":"≤ 120","unit":"мин"},"why":"строже родителя"}
            ]}
        """.trimIndent()

        val прогон = деривер.deriveInto(ПРОЕКТ, "C-0007", АВТОР, синтез)

        assertEquals(1, прогон.diff.new.size, "минутная мера не тронута ценовыми воротами")
    }

    @Test
    fun `ворота — вид узла не даёт ступени — пустой прогон, модель не зовём`() {
        паспорт()
        компонент("C-0100", parent = null, kind = "") // узел без вида: ступени нет

        val прогон = деривер.deriveInto(ПРОЕКТ, "C-0100", АВТОР, синтез)

        assertTrue(прогон.diff.new.isEmpty(), "без ступени предложений нет")
        assertTrue("ступени" in (прогон.note ?: ""), "причина названа: ${прогон.note}")
        assertTrue(канал.промпты.isEmpty(), "без ступени модель не зовём — ворота машинные, до вызова")
    }

    @Test
    fun `ворота — у узла и предков нет требований — пустой прогон с причиной`() {
        паспорт()
        компонент("C-0100", parent = null, kind = "element") // ступень есть, родителя нет

        val прогон = деривер.deriveInto(ПРОЕКТ, "C-0100", АВТОР, синтез)

        assertTrue(прогон.diff.new.isEmpty(), "без родителя предложений нет")
        assertTrue("нет" in (прогон.note ?: "").lowercase(), "причина названа: ${прогон.note}")
        assertTrue(канал.промпты.isEmpty(), "без родителя модель не зовём")
    }

    // --- срез стенда ---------------------------------------------------------

    /** id узла-носителя C-0007 — carrier дочерних требований хранится им. */
    private var узелId: String = ""

    /** Проект + системный корень C-0001, узел C-0007 (вид задаётся) под ним, требование RQ-S-1 на корне. */
    private fun схема(видУзла: String) {
        паспорт()
        val корень = компонент("C-0001", parent = null, kind = "system")
        узелId = компонент("C-0007", parent = корень, kind = видУзла)
        требование("RQ-S-1", level = "system", carrier = корень, statement = "Масса КА не более 100 кг.")
    }

    private fun паспорт() {
        store.create(
            ПРОЕКТ, "project", Area.Project(ПРОЕКТ), null,
            mapper.createObjectNode().put("name", "Стенд деривации").put("knowledge_v2", true),
            Provenance(Channel.MANUAL, АВТОР),
        )
    }

    /** Узел состава; parent — id корня; kind — вид узла (пусто = без вида). Возвращает id. */
    private fun компонент(код: String, parent: String?, kind: String): String {
        val документ = mapper.createObjectNode().put("name", "узел $код")
        parent?.let { документ.put("parent", it) }
        kind.takeIf { it.isNotBlank() }?.let { документ.put("kind", it) }
        return store.create(
            код, "component", Area.Project(ПРОЕКТ), null, документ, Provenance(Channel.MANUAL, АВТОР),
        ).id
    }

    private fun требование(
        код: String,
        level: String,
        carrier: String,
        statement: String,
        measure: Pair<String, String>? = null,
    ) {
        val документ = mapper.createObjectNode()
            .put("level", level).put("title", statement.take(60)).put("statement", statement)
            .put("category", "performance").put("carrier", carrier).put("ears_pattern", "ubiquitous")
        // Показатель родителя — со знаком в значении («≤ 180»), как задаёт модель.
        measure?.let { (value, unit) -> документ.putObject("measure").put("value", value).put("unit", unit) }
        store.create(код, "requirement", Area.Project(ПРОЕКТ), null, документ, Provenance(Channel.MANUAL, АВТОР))
    }

    /** Проект + системный корень, узел-элемент, родитель RQ-S-1 с ПОКАЗАТЕЛЕМ (знак в значении). */
    private fun схемаСМерой(value: String, unit: String) {
        паспорт()
        val корень = компонент("C-0001", parent = null, kind = "system")
        узелId = компонент("C-0007", parent = корень, kind = "element")
        требование("RQ-S-1", level = "system", carrier = корень, statement = "Показатель КА.", measure = value to unit)
    }

    /** Деривер с иной заглушкой мер (ценовые ворота тестируются своей размерностью денег). */
    private fun дериверСМерами(мерыД: Measures) = RequirementDeriver(store, знания, служба, мерыД, mapper = mapper)

    private companion object {
        const val ПРОЕКТ = "PRJ"
        const val АВТОР = "инженер"
    }
}

/** Канал-подмена: сеть не нужна, ответ задаётся тестом, промпты видны. */
private class КаналДеривации : Transport {
    var ответ: String = """{"requirements":[]}"""
    val промпты = mutableListOf<String>()

    override fun ask(prompt: String, model: String?, maxTokens: Int?, schema: JsonNode?): Answer {
        промпты += prompt
        return Answer(text = ответ, model = "модель-теста", tokensIn = 50, tokensOut = 80)
    }
}

/** Меры-заглушка: единица известна, если она в наборе; знак берётся из значения («≤ 4»). */
private class ЗаглушкаМер(
    private val известные: Set<String>,
    private val размерности: Map<String, String> = emptyMap(),
) : Measures {
    override fun dimension(unit: String): String? = размерности[unit.trim()] ?: if (unit.trim() in известные) "dim:${unit.trim()}" else null

    override fun canonical(measure: JsonNode): Canonical? {
        val единица = measure.path("unit").asText("").trim()
        val размерность = dimension(единица) ?: return null
        val (_, число) = знак(measure.path("value").asText(""))
        val значение = число.toDoubleOrNull() ?: return null
        return Canonical(значение, единица, размерность)
    }

    override fun bound(measure: JsonNode): Bound? {
        val единица = measure.path("unit").asText("").trim()
        val размерность = dimension(единица) ?: return null
        val (оп, число) = знак(measure.path("value").asText(""))
        val значение = число.toDoubleOrNull() ?: return null
        return Bound(оп, значение, единица, размерность)
    }

    /** Знак и число из «≤ 4» / «≥ 0.9» / «4»; запятая — точка. */
    private fun знак(сырое: String): Pair<String?, String> {
        val t = сырое.trim().replace(',', '.')
        return when {
            t.startsWith("≤") -> "<=" to t.removePrefix("≤").trim()
            t.startsWith("<=") -> "<=" to t.removePrefix("<=").trim()
            t.startsWith("≥") -> ">=" to t.removePrefix("≥").trim()
            t.startsWith(">=") -> ">=" to t.removePrefix(">=").trim()
            else -> null to t
        }
    }
}

/** Бюджеты-заглушка: состояние потолка по коду требования, задаётся тестом. */
private class ЗаглушкаБюджетов(private val состояние: Map<String, BudgetState>) : Budgets {
    override fun forCeiling(project: String, ceilingRequirement: String): BudgetState? = состояние[ceilingRequirement]
}
