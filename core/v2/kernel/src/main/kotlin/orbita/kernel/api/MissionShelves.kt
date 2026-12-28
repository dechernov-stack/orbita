package orbita.kernel.api

/**
 * Класс миссии проекта — его профиль (КОНЦЕПЦИЯ-ВЕДУЩИЙ-И-ПРОФИЛИ-МИССИЙ §3.2):
 * полка `mission_class`, названная в паспорте кодом или именем. Нет класса —
 * null: старый проект без класса живёт по шаблону как прежде.
 */
fun EntityStore.projectMissionClass(project: String): Entity? {
    val area = Area.Project(project)
    val passport = byCode(area, project)?.takeIf { it.kind == "project" }
        ?: list(area, "project").firstOrNull()
    val selected = passport?.doc?.path("mission_class")?.asText("")?.trim().orEmpty()
    if (selected.isEmpty()) return null
    fun совпал(e: Entity) = e.status != "cancelled" && (e.code.equals(selected, true) || e.doc.path("name").asText("").equals(selected, true))
    // Профиль проекта (§3.4, Э4) — первым: ведущий собрал его с РП для миссии,
    // которой в библиотеке нет. Полка библиотеки — из поставки.
    return list(area, "mission_class").firstOrNull { совпал(it) }
        ?: list(Area.Library, "mission_class").firstOrNull { совпал(it) }
}

/** Видимые проекту полки. Старые поставки без меток остаются общими.
 * Для каркасов разрешается рекомендация класса, а не версия полки другой миссии.
 * В паспортах встречаются и код класса, и отображаемое имя.
 */
fun EntityStore.projectShelves(project: String, kind: String): List<Entity> {
    // Каркасы профиля проекта (Э4): ведущий собрал их с РП для миссии, которой
    // в библиотеке нет, — они первыми, чужой каркас библиотеки ей не подходит.
    if (kind in КАРКАСЫ_ПРОФИЛЯ) {
        val свои = list(Area.Project(project), kind).filter { it.status != "cancelled" }
        if (свои.isNotEmpty()) return свои
    }
    val mission = projectMissionClass(project)
    // Профиль проекта — миссия, которой в библиотеке нет: каркаса, которого он
    // не собрал, у неё нет. Каркас библиотеки — чужой миссии (стыки КА,
    // функции группировки), подсказывать его полигону лунохода нельзя.
    if (kind in КАРКАСЫ_ПРОФИЛЯ && mission != null && mission.area is Area.Project) return emptyList()
    val tag = mission?.let { "mission:" + it.code }
    val available = list(Area.Library, kind).filter { row ->
        val scopes = row.doc.path("tags").map { it.asText() }.filter { it.startsWith("mission:") }
        row.status != "cancelled" && (scopes.isEmpty() || tag in scopes)
    }
    if (mission == null) return available
    val names = mission.doc.path("recommended_shelves").map { it.asText() }
    val recommended = available.filter { it.code in names }
    if (recommended.isNotEmpty()) return if (kind == "pbs_template") recommended.take(1) else recommended
    // Класс с явной областью поставки не получает старый каркас, если поставка неполна.
    if (mission.doc.path("tags").any { it.asText() == tag } &&
        kind in setOf("pbs_template", "wbs_template", "model_template", "architecture_template", "interface_template", "constraint")
    ) return available.filter { row -> row.doc.path("tags").any { it.asText() == tag } }
    return available
}

/** Каркасы, которые профиль проекта может нести сам (Э4): состав, работы, стыки, архитектура, модели. */
val КАРКАСЫ_ПРОФИЛЯ = setOf("pbs_template", "wbs_template", "interface_template", "architecture_template", "model_template")
