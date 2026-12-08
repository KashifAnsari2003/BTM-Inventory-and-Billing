package com.btm.app.util

/**
 * Schedule tags are stored in the existing MedicineEntity.scheduleType String
 * column so no Room migration is needed. Multiple tags are pipe-separated:
 * "Schedule H|Schedule H1|Schedule G". "General" means no schedule tag.
 */
object ScheduleUtils {
    private const val SEPARATOR = "|"

    val TAGS = listOf("Schedule H", "Schedule H1", "Schedule G", "Narcotic")

    fun normalize(value: String): String = when (value.trim()) {
        "H", "Schedule H" -> "Schedule H"
        "H1", "Schedule H1" -> "Schedule H1"
        "G", "Schedule G" -> "Schedule G"
        "Narcotic" -> "Narcotic"
        else -> value.trim()
    }

    fun parse(raw: String?): List<String> {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.equals("General", ignoreCase = true)) return emptyList()
        return trimmed.split(SEPARATOR)
            .map { normalize(it) }
            .distinct()
            .filter { it in TAGS }
    }

    fun serialize(tags: List<String>): String {
        val normalized = tags.map(::normalize).distinct().filter { it in TAGS }
        return if (normalized.isEmpty()) "General" else normalized.joinToString(SEPARATOR)
    }

    fun toggle(raw: String?, tag: String): String {
        if (tag.equals("General", ignoreCase = true)) return "General"
        val normalizedTag = normalize(tag)
        if (normalizedTag !in TAGS) return serialize(parse(raw))

        val current = parse(raw).toMutableList()
        if (normalizedTag in current) current.remove(normalizedTag) else current.add(normalizedTag)
        return serialize(current)
    }

    fun contains(raw: String?, tag: String): Boolean =
        normalize(tag) in parse(raw)

    fun hasSchedule(raw: String?): Boolean = parse(raw).isNotEmpty()

    fun display(raw: String?): String {
        val tags = parse(raw)
        return if (tags.isEmpty()) {
            "General"
        } else {
            tags.joinToString(" + ") { it.removePrefix("Schedule ") }
        }
    }
}
