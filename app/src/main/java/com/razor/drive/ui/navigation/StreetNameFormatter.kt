package com.razor.drive.ui.navigation

/**
 * Street-name abbreviation rules shared by the turn banner, the current-street pill, and the
 * upcoming street callouts. Pure Kotlin: no Android dependency.
 */

private val DIRECTIONAL_ABBREVIATIONS = mapOf(
    "north" to "N",
    "south" to "S",
    "east" to "E",
    "west" to "W",
    "northeast" to "NE",
    "northwest" to "NW",
    "southeast" to "SE",
    "southwest" to "SW",
)

private val STREET_SUFFIX_ABBREVIATIONS = mapOf(
    "avenue" to "Ave",
    "street" to "St",
    "road" to "Rd",
    "drive" to "Dr",
    "boulevard" to "Blvd",
    "lane" to "Ln",
    "court" to "Ct",
    "place" to "Pl",
    "parkway" to "Pkwy",
    "highway" to "Hwy",
    "circle" to "Cir",
    "terrace" to "Ter",
    "trail" to "Trl",
    "square" to "Sq",
    "expressway" to "Expy",
)

private val WORD_REGEX = Regex("\\b[\\p{L}]+\\b")
private val ROAD_SEPARATOR_REGEX = Regex("(?i)\\s+(?:onto|on)\\s+")
private val DESTINATION_SIDE_REGEX = Regex(
    "\\bDestination is on the (right|left)\\b",
    RegexOption.IGNORE_CASE,
)

/**
 * Shortens a banner instruction for compact display: directionals become single letters
 * (`South` -> `S`), road-name suffixes are abbreviated (`Avenue` -> `Ave`, `Street` -> `St`,
 * `Road` -> `Rd`, `Drive` -> `Dr`, `Boulevard` -> `Blvd`), and arrival wording is tightened
 * (`Destination is on the right` -> `Destination on right`).
 */
fun bannerInstruction(instruction: String): String {
    val compactDestination = DESTINATION_SIDE_REGEX.replace(instruction.trim()) { match ->
        "Destination on ${match.groupValues[1].lowercase()}"
    }
    return abbreviateStreetText(compactDestination)
}

/**
 * Abbreviates a standalone street or road name for the current-street pill and callout bubbles,
 * for example `South Van Ness Avenue` -> `S Van Ness Ave` or `Market Street` -> `Market St`.
 */
fun formatStreetName(streetName: String?): String {
    val name = streetName?.trim().orEmpty()
    if (name.isEmpty()) return ""
    return WORD_REGEX.replace(name) { match ->
        val word = match.value.lowercase()
        DIRECTIONAL_ABBREVIATIONS[word] ?: STREET_SUFFIX_ABBREVIATIONS[word] ?: match.value
    }
}

/**
 * Abbreviates directionals everywhere in [text] and street suffixes in the road portion after
 * the last `onto` or `on`. Keeping suffix abbreviations to the road portion avoids shortening
 * verbs such as "Drive north on Market Street".
 */
fun abbreviateStreetText(text: String): String {
    val separator = ROAD_SEPARATOR_REGEX.findAll(text).lastOrNull()
    if (separator == null) return abbreviateDirectionals(text)
    val roadStart = separator.range.last + 1
    val prefix = text.substring(0, roadStart)
    val road = text.substring(roadStart)
    return abbreviateDirectionals(prefix) + abbreviateRoad(road)
}

private fun abbreviateDirectionals(text: String): String = WORD_REGEX.replace(text) { match ->
    DIRECTIONAL_ABBREVIATIONS[match.value.lowercase()] ?: match.value
}

private fun abbreviateRoad(road: String): String = WORD_REGEX.replace(road) { match ->
    val word = match.value.lowercase()
    DIRECTIONAL_ABBREVIATIONS[word] ?: STREET_SUFFIX_ABBREVIATIONS[word] ?: match.value
}
