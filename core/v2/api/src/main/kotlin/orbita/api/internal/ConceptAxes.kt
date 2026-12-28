// Оси варианта концепции (КОНЦЕПЦИЯ-ВЕДУЩИЙ-И-ПРОФИЛИ-МИССИЙ §3.2, этап Э2).
//
// В чём варианты одного рода миссии различаются, говорит профиль проекта
// (`mission_class.trade_space`), а не код: у группировки — строй, высота,
// наклонение, плоскости; у полигона лунохода — свои оси. Вариант несёт
// значения осей полем `parameters`; маршрут и помощник сверяют их здесь.
//
// Проект без класса или класс без осей живёт по орбитальным осям по
// умолчанию — как вариант построения жил до Э2. Если оси профиля орбитальные,
// из параметров выводится подгруппа (`subgroups`): её читают ОСЗ, отчёт о
// концепции и сравнение, написанные под строй.
package orbita.api.internal

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import orbita.kernel.api.EntityStore
import orbita.kernel.api.projectMissionClass

class ConceptAxes(private val store: EntityStore, private val mapper: ObjectMapper) {

    /** Ось варианта: ключ, имя, единица; перечень значений — у оси-выбора. */
    data class Ось(val ключ: String, val имя: String, val единица: String, val значения: List<String>)

    /** Оси проекта и откуда они: профиль класса или умолчание. */
    data class Оси(val оси: List<Ось>, val изПрофиля: Boolean, val класс: String?)

    fun of(project: String): Оси {
        val класс = store.projectMissionClass(project)
        val изКласса = класс?.doc?.path("trade_space")?.mapNotNull { у ->
            val ключ = у.path("axis").asText("").trim()
            if (ключ.isBlank()) null
            else Ось(ключ, у.path("name").asText(ключ), у.path("unit").asText(""), у.path("values").map { it.asText() })
        }.orEmpty()
        return if (изКласса.isNotEmpty()) Оси(изКласса, true, класс?.code)
        else Оси(ОРБИТА, false, класс?.code)
    }

    /**
     * Беды параметров варианта словами; пусто — годится. Ось вне профиля,
     * значение вне перечня оси, чужая единица, нечисло у числовой оси,
     * пропуск оси — каждая названа.
     */
    fun problems(project: String, parameters: JsonNode, полно: Boolean = false): List<String> {
        val оси = of(project).оси.associateBy { it.ключ }
        val беды = mutableListOf<String>()
        val названо = mutableSetOf<String>()
        parameters.forEach { п ->
            val ключ = п.path("axis").asText("").trim()
            val ось = оси[ключ]
            if (ось == null) {
                беды += "ось «$ключ» не из профиля миссии: ${оси.keys.joinToString(" · ")}"
                return@forEach
            }
            if (!названо.add(ключ)) беды += "ось «$ключ» названа дважды"
            val значение = п.path("value")
            if (ось.значения.isNotEmpty()) {
                if (значение.asText("") !in ось.значения) беды += "«${ось.имя}»: «${значение.asText("")}» не из перечня ${ось.значения.joinToString(" · ")}"
            } else if (!значение.isNumber) {
                беды += "«${ось.имя}»: нужно число в «${ось.единица}», а не «${значение.asText("")}»"
            }
            val единица = п.path("unit").asText("")
            if (единица.isNotBlank() && ось.единица.isNotBlank() && единица != ось.единица) {
                беды += "«${ось.имя}»: единица «$единица», а у оси «${ось.единица}»"
            }
        }
        if (полно) оси.keys.filter { it !in названо }.takeIf { it.isNotEmpty() }?.let { нет ->
            беды += "не названы оси: ${нет.joinToString(", ") { оси.getValue(it).имя }}"
        }
        return беды
    }

    /** Параметры с единицами осей: экран и модель могут единицу не повторять. */
    fun normalized(project: String, parameters: JsonNode): JsonNode {
        val оси = of(project).оси.associateBy { it.ключ }
        val массив = mapper.createArrayNode()
        parameters.forEach { п ->
            val у = (п.deepCopy<JsonNode>() as? ObjectNode) ?: return@forEach
            val ось = оси[у.path("axis").asText("")]
            if (ось != null && у.path("unit").asText("").isBlank() && ось.единица.isNotBlank()) у.put("unit", ось.единица)
            массив.add(у)
        }
        return массив
    }

    /**
     * Орбитальная подгруппа из параметров, если все орбитальные оси названы:
     * строй, высота, наклонение, плоскости, КА в плоскости. Иначе null.
     */
    fun subgroup(parameters: JsonNode): ObjectNode? {
        val по = parameters.associate { it.path("axis").asText("") to it.path("value") }
        if (ОРБИТА.any { it.ключ !in по }) return null
        return mapper.createObjectNode()
            .put("pattern", по.getValue("pattern").asText())
            .put("altitude", по.getValue("altitude").asDouble())
            .put("inclination", по.getValue("inclination").asDouble())
            .put("planes", по.getValue("planes").asInt())
            .put("per_plane", по.getValue("per_plane").asInt())
    }

    /** Оси словами для экрана и среза помощника. */
    fun view(project: String): ObjectNode {
        val о = of(project)
        val у = mapper.createObjectNode().put("from_profile", о.изПрофиля)
        о.класс?.let { у.put("mission_class", it) }
        val м = у.putArray("axes")
        о.оси.forEach { ось ->
            val э = м.addObject().put("axis", ось.ключ).put("name", ось.имя).put("unit", ось.единица)
            if (ось.значения.isNotEmpty()) э.putArray("values").also { в -> ось.значения.forEach { в.add(it) } }
        }
        return у
    }

    companion object {
        /** Орбитальные оси по умолчанию — те, что вариант построения нёс подгруппой до Э2. */
        val ОРБИТА = listOf(
            Ось("pattern", "строй группировки", "1", listOf("walker_delta", "walker_star", "sso")),
            Ось("altitude", "высота орбиты", "km", emptyList()),
            Ось("inclination", "наклонение", "deg", emptyList()),
            Ось("planes", "число плоскостей", "pcs", emptyList()),
            Ось("per_plane", "КА в плоскости", "pcs", emptyList()),
        )
    }
}
