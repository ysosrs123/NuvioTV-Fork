package com.nuvio.tv.domain.model

enum class AppTheme(val displayName: String) {
    CUSTOM("Custom"),
    GOLD("Gold"),
    JADE("Jade"),
    ROSE_GOLD("Rose Gold"),
    ARCTIC_BLUE("Arctic Blue"),
    GRAPHITE("Graphite"),
    CRIMSON("Crimson"),
    OCEAN("Ocean"),
    VIOLET("Violet"),
    EMERALD("Emerald"),
    AMBER("Amber"),
    COPPER("Copper"),
    ROSE("Rose"),
    WHITE("White"),
    SILVER("Silver");

    companion object {
        /** The Glass and Obsidian colour themes were nearly the same silver and became Silver. */
        fun decode(name: String?): AppTheme? = when (name) {
            null -> null
            "GLASS", "OBSIDIAN" -> SILVER
            else -> entries.firstOrNull { it.name == name }
        }
    }
}
