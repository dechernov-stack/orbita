// Нормализация величин и горизонтов: приведение к канону перед сравнением.
//
// Ступень 1 сверки обязана быть бесплатной: расхождение по числам находится
// здесь, без единого вызова модели. Но сравнивать можно только приведённое к
// одному канону — «180 мин» и «3 часа» об одном и том же лишь после
// приведения по справочнику единиц.
//
// Канон живёт в ДАННЫХ: справочник единиц (вид `unit` с `conversion_type`) и
// план дат (`plan.gate_dates`). Второй таблицы коэффициентов и дат внутри
// кода нет намеренно — она разошлась бы со справочником на первой же
// поставке, и расхождение всплыло бы вердиктом «противоречие» на пустом
// месте.
//
// Чего здесь нет: разбора чисел из текста. Пороговое число живёт ПОЛЕМ —
// measure · bound · year (thresholds_rule); строка «не менее 180 минут»
// остаётся строкой, и сравнение говорит об этом словами, а не угадывает 180.
package orbita.knowledge.internal

import com.fasterxml.jackson.databind.JsonNode
import orbita.kernel.api.Area
import orbita.kernel.api.EntityStore
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Единица справочника — ровно то, чем величина приводится к канону. */
internal data class ЕдиницаКанона(
    val symbol: String,
    val dimension: String,
    val canonical: Boolean,
    val factor: Double,
    /** linear · offset · log · rate — правило приведения, а не украшение карточки. */
    val conversionType: String,
    val offset: Double = 0.0,
    /** Дата курса: валюты сравнимы только в пределах одной даты. */
    val rateDate: String? = null,
    /** Имя единицы справочника («кг», «млн долл») — им пишется естественная мера. */
    val name: String = symbol,
)

/** Величина, приведённая к канону своей размерности. */
internal data class Канон(val value: Double, val unit: String, val dimension: String)

/**
 * Итог приведения: канон либо ПРИЧИНА, по которой его нет.
 *
 * Причина обязательна: «не сравнилось» без «почему» человек читать не может,
 * а сверка обязана называть отличие словами.
 */
internal data class Приведение(val канон: Канон?, val reason: String = "")

/**
 * Отличие двух значений словами: что сравнивали, что с чем и почему
 * несравнимо. «Похоже» без «чем именно» — брак (СВЕРКА-РУЧНОГО-ВВОДА).
 *
 * @property kind equal — совпало · differs — расходится · incomparable — сравнить нельзя
 * @property field поле, по которому шло сравнение
 */
internal data class Difference(
    val kind: String,
    val field: String,
    val mine: String,
    val theirs: String,
    val reason: String = "",
) {
    companion object {
        const val EQUAL = "equal"
        const val DIFFERS = "differs"
        const val INCOMPARABLE = "incomparable"
    }
}

/**
 * Приведение к канону: единицы по справочнику, горизонты по плану.
 *
 * @param единицы написание единицы → её место в справочнике
 * @param горизонты ворота и фазы плана → год; горизонт «к MCR» без плана —
 *   не год, а слово, и таким он и остаётся
 */
internal class Normalize(
    private val единицы: Map<String, ЕдиницаКанона> = emptyMap(),
    private val горизонты: Map<String, Int> = emptyMap(),
) {

    /** Канон размерности: по нему величина получает имя единицы после приведения. */
    private val каноныРазмерностей: Map<String, String> =
        единицы.values.filter { it.canonical }.associate { it.dimension to it.symbol }

    /** Размерность написания: `null` — единицы в справочнике нет. */
    fun размерность(единица: String): String? = единицы[ключЕдиницы(единица)]?.dimension

    /**
     * Семья единицы (решение владельца 30.12 — естественные меры): единицы той
     * же размерности, между которыми величина переводится множителем, — имя и
     * множитель: число в данной единице × множитель = число в этой. Линейные — по `factor` справочника. Курсовые
     * (валюта) между собой не сводятся, но внутри одной валюты приставка —
     * тот же множитель: «млн долл» → «тыс долл» → «долл». Остальное (лог,
     * смещение) — без семьи.
     */
    fun семья(написание: String): List<Pair<String, Double>> {
        val своя = единицы[ключЕдиницы(написание)] ?: return emptyList()
        val все = единицы.values.distinct().filter { it.dimension == своя.dimension && it.conversionType == своя.conversionType }
        return when (своя.conversionType) {
            "linear" -> все.filter { it.factor > 0 }.map { it.name to своя.factor / it.factor }
            "rate" -> {
                val (валюта, множитель) = приставкаВалюты(своя.name)
                все.mapNotNull { е -> приставкаВалюты(е.name).takeIf { it.first == валюта }?.let { е.name to множитель / it.second } }
            }
            else -> emptyList()
        }
    }

    private val ПРИСТАВКИ = listOf("млрд" to 1e9, "млн" to 1e6, "тыс" to 1e3)

    /** «млн долл» → («долл», 1e6); без приставки — множитель 1. */
    private fun приставкаВалюты(имя: String): Pair<String, Double> {
        val т = ключЕдиницы(имя)
        val п = ПРИСТАВКИ.firstOrNull { т.startsWith(it.first + " ") }
        return if (п == null) т to 1.0 else т.removePrefix(п.first).trim() to п.second
    }

    /**
     * Величина поля (measure · bound) в канон размерности.
     *
     * Диапазон (min/max) ступень 1 не сводит: свести диапазон к одному числу
     * значит выбрать за человека, какой его край считать значением.
     */
    fun величина(узел: JsonNode): Приведение {
        if (!узел.isObject) {
            return Приведение(null, ПОЛЯМИ)
        }
        val написание = узел.path("unit").asText("").trim()
        if (написание.isBlank()) {
            return Приведение(null, "величина без единицы — не величина (правило проекта)")
        }
        val единица = единицы[ключЕдиницы(написание)]
            ?: return Приведение(
                null,
                "единица «$написание» вне справочника единиц — запись добавляется в справочник (вид unit), а не в код",
            )
        if (!узел.path("value").isNumber) {
            val диапазон = узел.path("min").isNumber || узел.path("max").isNumber
            return Приведение(
                null,
                if (диапазон) "диапазон min/max к одному числу не сводится — какой край считать значением, решает человек"
                else "значение величины не число — сравнивать нечего",
            )
        }
        val значение = узел.path("value").asDouble()
        val приведённое = when (единица.conversionType) {
            "linear" -> значение * единица.factor
            "offset" -> значение * единица.factor + единица.offset
            "log" -> return Приведение(
                null,
                "логарифмическая шкала («$написание») — сравнение только в той же единице",
            )
            "rate" -> return Приведение(
                null,
                "курсовая единица («$написание», курс на ${единица.rateDate ?: "неназванную дату"}) — " +
                    "сравнение только по одной дате курса",
            )
            else -> return Приведение(
                null,
                "у единицы «$написание» нет правила приведения (conversion_type)",
            )
        }
        val имяКанона = каноныРазмерностей[единица.dimension] ?: единица.symbol
        return Приведение(Канон(приведённое, имяКанона, единица.dimension))
    }

    /**
     * Сравнение двух величин после приведения.
     *
     * Порядок отказов важен: разные ПОКАЗАТЕЛИ (P95 против среднего) — это
     * «не сравнимо», а не «противоречие»: два разных показателя не спорят
     * друг с другом, и объявить их конфликтом значит завести спор на пустом
     * месте.
     */
    fun сравнить(field: String, моё: JsonNode, чужое: JsonNode): Difference {
        val мТекст = текст(моё)
        val чТекст = текст(чужое)
        if (!моё.isObject || !чужое.isObject) {
            return Difference(Difference.INCOMPARABLE, field, мТекст, чТекст, ПОЛЯМИ)
        }
        val мПоказатель = показатель(моё)
        val чПоказатель = показатель(чужое)
        if (мПоказатель.isNotBlank() && чПоказатель.isNotBlank() && мПоказатель != чПоказатель) {
            return Difference(
                Difference.INCOMPARABLE, field, мТекст, чТекст,
                "разные показатели: «$мПоказатель» и «$чПоказатель» — одно к другому нормализацией не сводится",
            )
        }
        val мПриведение = величина(моё)
        val чПриведение = величина(чужое)
        val мК = мПриведение.канон
        val чК = чПриведение.канон
        // Та же единица — приводить нечего: так сравнимы и логарифмические
        // шкалы, и валюты, которые к канону не приводятся вовсе.
        val таЖеЕдиница = ключЕдиницы(моё.path("unit").asText("")) == ключЕдиницы(чужое.path("unit").asText("")) &&
            моё.path("value").isNumber && чужое.path("value").isNumber
        val пара: Pair<Double, Double>? = when {
            мК != null && чК != null && мК.dimension == чК.dimension -> мК.value to чК.value
            таЖеЕдиница -> моё.path("value").asDouble() to чужое.path("value").asDouble()
            else -> null
        }
        if (пара == null) {
            val причина = when {
                мК == null -> мПриведение.reason
                чК == null -> чПриведение.reason
                else -> "разные размерности: «${мК.dimension}» и «${чК.dimension}» — сравнивать нечего"
            }
            return Difference(Difference.INCOMPARABLE, field, мТекст, чТекст, причина)
        }
        val мOp = моё.path("op").asText("").trim()
        val чOp = чужое.path("op").asText("").trim()
        if (!равны(пара.first, пара.second)) {
            return Difference(
                Difference.DIFFERS, field, мТекст, чТекст,
                "после приведения к канону значения расходятся: ${число(пара.first)} против ${число(пара.second)}" +
                    (мК?.let { " (${it.unit})" } ?: ""),
            )
        }
        if (мOp != чOp) {
            return Difference(
                Difference.DIFFERS, "$field.op", мТекст, чТекст,
                "значение одно, а оператор разный: «$мOp» против «$чOp»",
            )
        }
        return Difference(Difference.EQUAL, field, мТекст, чТекст)
    }

    /**
     * Горизонт к году: год числом, год строкой из четырёх цифр либо ворота
     * или фаза плана. Всё остальное годом не становится — «этап 1, 1,5–3
     * года от старта» разбирать числами запрещено (thresholds_rule).
     */
    fun горизонт(узел: JsonNode): Int? {
        if (узел.isNumber) return узел.asInt().takeIf { it in 1900..2200 }
        val строка = узел.asText("").trim()
        if (строка.isBlank()) return null
        if (Regex("^\\d{4}$").matches(строка)) return строка.toInt().takeIf { it in 1900..2200 }
        return горизонты[ключГоризонта(строка)]
    }

    /** Сравнение горизонтов: оба значения остаются видны, победитель не выбирается. */
    fun сравнитьГоризонт(field: String, моё: JsonNode, чужое: JsonNode): Difference {
        val мТекст = текст(моё)
        val чТекст = текст(чужое)
        val м = горизонт(моё)
        val ч = горизонт(чужое)
        if (м == null || ч == null) {
            val чей = if (м == null) мТекст else чТекст
            return Difference(
                Difference.INCOMPARABLE, field, мТекст, чТекст,
                "горизонт «$чей» к году не сводится — назовите год или ворота плана (plan.gate_dates); " +
                    "числа из текста не разбираются",
            )
        }
        // Оба значения остаются словами кандидата («к MCR», «2032»), а
        // разобранные годы — в причине: победителя выбирает человек.
        return if (м == ч) {
            Difference(Difference.EQUAL, field, мТекст, чТекст)
        } else {
            Difference(Difference.DIFFERS, field, мТекст, чТекст, "годы расходятся: $м против $ч")
        }
    }

    private fun показатель(узел: JsonNode): String = узел.path("key").asText("").trim().lowercase()

    /** Значение словами — то, что человек увидит в находке. */
    private fun текст(узел: JsonNode): String = when {
        узел.isObject -> listOf(
            узел.path("key").asText("").trim(),
            узел.path("op").asText("").trim(),
            if (узел.path("value").isNumber) число(узел.path("value").asDouble()) else узел.path("value").asText("").trim(),
            узел.path("unit").asText("").trim(),
        ).filter { it.isNotBlank() }.joinToString(" ")
        else -> узел.asText("").trim()
    }

    private fun число(значение: Double): String =
        if (значение == значение.toLong().toDouble()) значение.toLong().toString() else значение.toString()

    /** Равенство величин с допуском: иначе двойная точность объявит спор на ровном месте. */
    private fun равны(а: Double, б: Double): Boolean =
        abs(а - б) <= 1e-9 * max(1.0, max(abs(а), abs(б)))

    /** Как две величины одной размерности соотносятся с учётом оператора (§0.2 шипа 6). */
    enum class Соотношение { СПОР, СОВПАЛИ, СОВМЕСТИМЫ, НЕСРАВНИМО }

    /**
     * Две величины факта с учётом ОПЕРАТОРА, после приведения к канону:
     * ≤180 и ≥120 — совместимы (границы пересекаются, не спор); ≤120 и ≥180 —
     * спорят (пересечение пусто); ≤180 и ≤120 — спор (источники расходятся об
     * одной границе). Пустой оператор = «=» (точка). Разные размерности или
     * единица вне справочника — НЕСРАВНИМО (спором не объявляется).
     */
    fun границы(моё: JsonNode, чужое: JsonNode): Соотношение {
        val мК = величина(моё).канон
        val чК = величина(чужое).канон
        val таЖеЕдиница = ключЕдиницы(моё.path("unit").asText("")) == ключЕдиницы(чужое.path("unit").asText("")) &&
            моё.path("value").isNumber && чужое.path("value").isNumber
        val (a, b) = when {
            мК != null && чК != null && мК.dimension == чК.dimension -> мК.value to чК.value
            таЖеЕдиница -> моё.path("value").asDouble() to чужое.path("value").asDouble()
            else -> return Соотношение.НЕСРАВНИМО
        }
        val опА = моё.path("op").asText("").trim().ifBlank { "=" }
        val опБ = чужое.path("op").asText("").trim().ifBlank { "=" }
        val (нижА, верхА) = граница(опА, a)
        val (нижБ, верхБ) = граница(опБ, b)
        val низ = max(нижА, нижБ)
        val верх = min(верхА, верхБ)
        // Пересечение границ пусто — величины несовместимы (спор).
        if (низ > верх && !равны(низ, верх)) return Соотношение.СПОР
        // Тот же оператор: равные значения совпали, разные — спор об одной границе.
        if (опА == опБ) return if (равны(a, b)) Соотношение.СОВПАЛИ else Соотношение.СПОР
        // Разные операторы, границы пересекаются — совместимо (перечень, не спор).
        return Соотношение.СОВМЕСТИМЫ
    }

    /** Полупрямая значения по оператору: [низ, верх] с ±∞ для односторонних. */
    private fun граница(op: String, v: Double): Pair<Double, Double> = when (op) {
        "<=", "<", "≤" -> Double.NEGATIVE_INFINITY to v
        ">=", ">", "≥" -> v to Double.POSITIVE_INFINITY
        else -> v to v
    }

    companion object {
        /** Почему сравнение не состоялось: пороги — полями, а не строками. */
        private const val ПОЛЯМИ =
            "числовые пороги сравниваются только полями (measure · bound · year) — " +
                "число из свободного текста не разбирается (thresholds_rule)"

        /**
         * Справочник и план — из данных: единицы всех областей (справочник
         * общий), горизонты — из плана ЭТОГО проекта.
         */
        fun of(store: EntityStore, area: Area): Normalize {
            val единицы = mutableMapOf<String, ЕдиницаКанона>()
            store.ofKind("unit").forEach { запись ->
                val д = запись.doc
                val единица = ЕдиницаКанона(
                    symbol = д.path("symbol").asText(""),
                    dimension = д.path("dimension").asText(""),
                    canonical = д.path("canonical").asBoolean(false),
                    factor = if (д.path("factor").isNumber) д.path("factor").asDouble() else 1.0,
                    conversionType = д.path("conversion_type").asText("linear"),
                    offset = д.path("offset").asDouble(0.0),
                    rateDate = д.path("rate_date").asText("").ifBlank { null },
                    name = д.path("name").asText("").ifBlank { д.path("symbol").asText("") },
                )
                // Единица узнаётся любым своим написанием: символом, именем, кодом
                // и всеми `spellings` полки (§0 правки 28.09) — «мин», «минут»,
                // «минуты», «min». По ним же чтение узнаёт единицу в тексте документа.
                (listOf(единица.symbol, д.path("name").asText(""), запись.code) +
                    д.path("spellings").map { it.asText() }).forEach { написание ->
                    val ключ = ключЕдиницы(написание)
                    if (ключ.isNotBlank() && !единицы.containsKey(ключ)) единицы[ключ] = единица
                }
            }
            val горизонты = mutableMapOf<String, Int>()
            store.list(area, "plan").forEach { план ->
                val годаПлана = mutableListOf<Int>()
                план.doc.path("gate_dates").forEach { пара ->
                    val ворота = пара.path("gate").asText("").trim()
                    val год = годДаты(пара.path("date").asText(""))
                    if (ворота.isNotBlank() && год != null) {
                        горизонты[ключГоризонта(ворота)] = год
                        годаПлана += год
                    }
                }
                // Фаза кончается последними своими воротами: «к концу Phase A»
                // — это год последней точки плана, а не отдельная дата.
                val фаза = план.doc.path("phase").asText("").trim()
                if (фаза.isNotBlank() && годаПлана.isNotEmpty()) {
                    горизонты[ключГоризонта(фаза)] = годаПлана.max()
                }
            }
            return Normalize(единицы, горизонты)
        }

        /** Написание единицы к сравнимому виду: регистр и «ё» ключа не меняют. */
        internal fun ключЕдиницы(написание: String): String =
            написание.trim().lowercase().replace('ё', 'е')

        /** Горизонт к ключу словаря: «к MCR» и «MCR» — одни ворота. */
        internal fun ключГоризонта(текст: String): String {
            val очищенный = текст.trim().lowercase().replace('ё', 'е')
                .trim('«', '»', '"', '\'', '.', ',', ' ')
            return listOf("к концу ", "к ", "до ", "на ").fold(очищенный) { строка, предлог ->
                строка.removePrefix(предлог)
            }.trim()
        }

        /** Год из даты плана: дата — поле ISO, а не текст, разбирать её можно. */
        private fun годДаты(дата: String): Int? =
            дата.trim().take(4).takeIf { it.length == 4 && it.all { символ -> символ.isDigit() } }?.toInt()
    }
}

/**
 * Порт единиц над `Normalize` (api `Measures`). Справочник единиц общий
 * (`store.ofKind("unit")`), область для мер не важна — берём Library. Снимок
 * справочника строится при создании: помощнику одного прогона довольно, а
 * `Normalize` остаётся `internal`.
 */
internal class NormalizeMeasures(
    store: orbita.kernel.api.EntityStore,
    private val mapper: com.fasterxml.jackson.databind.ObjectMapper,
) : orbita.knowledge.api.Measures {
    private val нормализация = Normalize.of(store, orbita.kernel.api.Area.Library)

    override fun dimension(unit: String): String? = нормализация.размерность(unit)

    override fun canonical(measure: JsonNode): orbita.knowledge.api.Canonical? =
        нормализация.величина(measure).канон
            ?.let { orbita.knowledge.api.Canonical(it.value, it.unit, it.dimension) }

    override fun bound(measure: JsonNode): orbita.knowledge.api.Bound? {
        val единица = measure.path("unit").asText("").trim().ifBlank { return null }
        // Оператор — из поля op либо из знака в значении («≤ 4»); число — то,
        // что осталось. Решение владельца 13.10 (план а — на ранних фазах
        // ворота широкие): потолок и пол меры идут ПОЛЯМИ — `max` читается
        // как «≤», `min` как «≥» (истина `measure{op?, value|min,max}`).
        // Явный op и знак в значении сильнее; `max` сильнее `min`; голое
        // value без знака остаётся точкой. Канон — та же нормализация, что
        // и у сравнения.
        val (оп, числоТекст) = run {
            val явный = ВеличинаФакта.разобрать(
                measure.path("value").asText(""), measure.path("op").asText("").ifBlank { null },
            )
            when {
                явный.first != null -> явный
                measure.path("max").asText("").isNotBlank() -> "<=" to measure.path("max").asText("")
                measure.path("min").asText("").isNotBlank() -> ">=" to measure.path("min").asText("")
                else -> явный
            }
        }
        val число = ВеличинаФакта.парсЧисло(числоТекст) ?: return null
        val канон = нормализация.величина(
            mapper.createObjectNode().put("value", число).put("unit", единица),
        ).канон ?: return null
        return orbita.knowledge.api.Bound(оп?.ifBlank { null }, канон.value, канон.unit, канон.dimension)
    }

    /** Оператор и число меры: явный op, знак в значении, `max` как «≤», `min` как «≥». */
    private fun операторИЧисло(measure: JsonNode): Pair<String?, Double>? {
        val явный = ВеличинаФакта.разобрать(measure.path("value").asText(""), measure.path("op").asText("").ifBlank { null })
        val (оп, текст) = when {
            явный.first != null -> явный
            measure.path("max").asText("").isNotBlank() -> "<=" to measure.path("max").asText("")
            measure.path("min").asText("").isNotBlank() -> ">=" to measure.path("min").asText("")
            else -> явный
        }
        return ВеличинаФакта.парсЧисло(текст)?.let { оп?.ifBlank { null } to it }
    }

    override fun ownBound(measure: JsonNode): orbita.knowledge.api.Bound? {
        val единица = measure.path("unit").asText("").trim().ifBlank { return null }
        val размерность = нормализация.размерность(единица) ?: return null
        val (оп, число) = операторИЧисло(measure) ?: return null
        return orbita.knowledge.api.Bound(оп, число, единица, размерность)
    }

    override fun natural(measure: JsonNode): JsonNode? {
        val единица = measure.path("unit").asText("").trim().ifBlank { return null }
        val (оп, число) = операторИЧисло(measure) ?: return null
        if (число == 0.0 || Math.abs(число) in ЕСТЕСТВЕННО) return null
        // Число от 1 до 1000 — естественно; нет такой единицы — ближайшая к этому.
        fun удаление(v: Double): Double {
            val п = Math.log10(Math.abs(v))
            return if (п >= 0.0 && п < 3.0) 0.0 else if (п < 0.0) -п else п - 3.0 + 1e-9
        }
        val лучшая = нормализация.семья(единица).map { (имя, множитель) -> имя to число * множитель }
            .minByOrNull { удаление(it.second) } ?: return null
        if (Normalize.ключЕдиницы(лучшая.first) == Normalize.ключЕдиницы(единица) ||
            удаление(лучшая.second) >= удаление(число)
        ) return null
        val значение = java.math.BigDecimal(лучшая.second).round(java.math.MathContext(6)).stripTrailingZeros().toDouble()
        return (measure.deepCopy<com.fasterxml.jackson.databind.node.ObjectNode>()).apply {
            remove(listOf("min", "max", "op"))
            put("value", значение)
            put("unit", лучшая.first)
            if (оп != null) put("op", оп)
        }
    }

    private companion object {
        /** Число в своей единице, которое не правят: от сотой до ста тысяч. */
        val ЕСТЕСТВЕННО = 0.01..1e5
    }
}

/**
 * Бюджеты над `Normalize` (api `Budgets`) — единый источник суммы долей.
 * Величины (потолок и доли) читает через `NormalizeMeasures.bound`: знак в
 * значении («≤ 100») разбирается, число — в каноне размерности. Принятые доли
 * — требования со связью `derives_from` на потолок, той же размерности.
 */
internal class NormalizeBudgets(
    private val store: orbita.kernel.api.EntityStore,
    private val links: orbita.kernel.api.LinkRegistry,
    mapper: com.fasterxml.jackson.databind.ObjectMapper,
) : orbita.knowledge.api.Budgets {
    private val меры = NormalizeMeasures(store, mapper)

    override fun forCeiling(project: String, ceilingRequirement: String): orbita.knowledge.api.BudgetState? {
        val область = orbita.kernel.api.Area.Project(project)
        val потолок = store.byCode(область, ceilingRequirement)?.takeIf { it.kind == "requirement" } ?: return null
        // Бюджет, чьё требование-потолок — это требование (budget.requirement = id).
        val бюджет = store.list(область, "budget")
            .firstOrNull { it.doc.path("requirement").asText("").ifBlank { null } == потолок.id } ?: return null
        val потолокБаунд = меры.bound(потолок.doc.path("measure")) ?: return null
        val резерв = бюджет.doc.path("reserve_pct").takeIf { it.isNumber }?.asDouble()
        val принято = links.to(потолок.id, "derives_from").mapNotNull { store.byId(it.from) }
            .filter { it.kind == "requirement" && it.status !in СНЯТЫЕ_БЮДЖЕТА }
            .mapNotNull { меры.bound(it.doc.path("measure")) }
            .filter { it.dimension == потолокБаунд.dimension }
            .sumOf { it.value }
        return orbita.knowledge.api.BudgetState(
            потолокБаунд.value, потолокБаунд.unit, потолокБаунд.dimension, резерв, принято,
        )
    }

    private companion object {
        val СНЯТЫЕ_БЮДЖЕТА = setOf("cancelled", "rejected")
    }
}
