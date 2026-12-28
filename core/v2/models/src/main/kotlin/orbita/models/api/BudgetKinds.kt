// Виды бюджета проекта (этап Э2б концепции «Ведущий по методике и профили
// миссий»): стандартные виды и виды, которые назвал профиль миссии проекта.
//
// Род миссии решает, что сводится: у группировки — масса, мощность, радиолиния;
// у полигона лунохода — вычисления, время прогона, площадь. Свой вид профиль
// называет с ключами параметров узлов, которые сворачиваются.
package orbita.models.api

import orbita.kernel.api.EntityStore
import orbita.kernel.api.projectMissionClass

/** Вид бюджета: ключ, имя словами, ключи параметров свёртки, откуда вид. */
data class BudgetKind(val kind: String, val name: String, val keys: List<String>, val fromProfile: Boolean)

object BudgetKinds {
    /**
     * Стандартные виды: ключи анкеты — В ПОРЯДКЕ ПРЕДПОЧТЕНИЯ, у узла в свёртку
     * идёт одно значение (узел с `mass_dry` и `mass_wet` складывался дважды —
     * прогон E1). Пик мощности в сумму средней не входит: рамка Р4 — о средней.
     */
    val STANDARD: List<BudgetKind> = listOf(
        BudgetKind("mass", "масса", listOf("mass_dry", "mass", "mass_wet"), false),
        BudgetKind("power", "мощность", listOf("power_avg", "power"), false),
        BudgetKind("energy", "энергия", listOf("energy", "battery_wh"), false),
        BudgetKind("link", "радиолиния", emptyList(), false),
        BudgetKind("dv", "характеристическая скорость", emptyList(), false),
        BudgetKind("data", "объём данных", listOf("tm_rate", "tc_rate", "data_rate"), false),
        BudgetKind("compute", "вычисления", listOf("cpu_load", "ram", "rom"), false),
    )

    /** Виды проекта: стандартные и свои из профиля; свой вид с ключом стандартного уточняет его ключи. */
    fun of(store: EntityStore, project: String): List<BudgetKind> {
        val свои = store.projectMissionClass(project)?.doc?.path("budgets")?.mapNotNull { б ->
            val вид = б.path("kind").asText("").trim()
            if (вид.isBlank()) null
            else BudgetKind(
                вид, б.path("name").asText("").ifBlank { STANDARD.firstOrNull { it.kind == вид }?.name ?: вид },
                б.path("keys").map { it.asText() }.filter { it.isNotBlank() }.ifEmpty { STANDARD.firstOrNull { it.kind == вид }?.keys.orEmpty() },
                STANDARD.none { it.kind == вид },
            )
        }.orEmpty().distinctBy { it.kind }
        return STANDARD.map { с -> свои.firstOrNull { it.kind == с.kind } ?: с } + свои.filter { с -> STANDARD.none { it.kind == с.kind } }
    }
}
