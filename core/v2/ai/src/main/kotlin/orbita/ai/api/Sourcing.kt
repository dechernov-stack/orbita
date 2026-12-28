// Источник значения (ЗАДАНИЕ-ИСТОЧНИК-РУЧНОГО-ВВОДА): одно правило «есть ли
// у записи основание» — для проверки качества шага, реестра источников и
// замера. Два его рукава:
//
// - неявный: запись уже несёт источник сама — связь с фактом, якорь
//   документа, факт у интереса стороны, якорь провенанса, материал или прогон
//   модели у параметра;
// - явный: запись вида `basis` — абзац материала, слово специалиста (весит
//   после его подтверждения) или объявленное допущение.
//
// Без того и другого значение — неявное допущение: экран показывает его
// допущением, а не фактом.
package orbita.ai.api

import orbita.kernel.api.Area
import orbita.kernel.api.Entity
import orbita.kernel.api.EntityStore
import orbita.kernel.api.LinkRegistry

object Sourcing {
    /** Виды, значения которых должны нести источник: маршрут до KDP-B. */
    val KINDS = listOf(
        "intent", "stakeholder", "need", "goal", "constraint", "service", "requirement",
        "constellation_variant", "technology", "risk", "cost_estimate", "parameter",
    )

    /** Состояния источника: основание есть у первых двух. */
    const val DOCUMENT = "document"
    const val EXPERT = "expert"
    const val EXPERT_PENDING = "expert_pending"
    const val ASSUMPTION = "assumption"
    /** Карточка экспертизы foresight, которую решили люди (§3.5): основание. */
    const val EXPERTISE = "expertise"
    /** Карточка экспертизы, где пока только агенты или раунды не закрыты: ещё допущение. */
    const val EXPERTISE_PENDING = "expertise_pending"
    const val NONE = "none"

    /** Явные источники проекта: последний по каждой записи. */
    fun records(store: EntityStore, project: String): Map<String, Entity> =
        store.list(Area.Project(project), "basis")
            .filter { it.status != "cancelled" }
            .sortedBy { it.code }
            .associateBy { it.doc.path("target").asText("") }

    /** Неявный источник: запись несёт его сама. */
    fun implicit(links: LinkRegistry?, e: Entity): Boolean =
        links?.from(e.id, "derived_from_fact")?.isNotEmpty() == true ||
            e.doc.path("anchors").size() > 0 ||
            e.doc.path("interest").any { it.path("fact").asText("").isNotBlank() } ||
            e.provenance.anchor?.isNotBlank() == true ||
            e.doc.path("source").path("material").asText("").isNotBlank() ||
            e.doc.path("source").path("model_run").asText("").isNotBlank()

    /** Состояние источника записи. */
    fun state(links: LinkRegistry?, e: Entity, basis: Entity?): String {
        if (implicit(links, e)) return DOCUMENT
        val б = basis ?: return NONE
        return when (б.doc.path("way").asText("")) {
            "document" -> DOCUMENT
            "expert" -> if (б.doc.path("confirmed_at").asText("").isNotBlank()) EXPERT else EXPERT_PENDING
            "assumption" -> ASSUMPTION
            "expertise" -> if (б.doc.path("expertise_status").asText("") == "decided") EXPERTISE else EXPERTISE_PENDING
            else -> NONE
        }
    }

    /** Основание есть: документ либо подтверждённое слово специалиста. */
    fun grounded(state: String): Boolean = state == DOCUMENT || state == EXPERT || state == EXPERTISE
}
