package com.nuvio.tv.ui.screens.settings

internal enum class SettingsRailGroup {
    FIND,
    YOU,
    LOOK,
    WATCH,
    SERVICES,
    SYSTEM
}

internal enum class SettingsCategory(val group: SettingsRailGroup) {
    SEARCH(SettingsRailGroup.FIND),
    ACCOUNT(SettingsRailGroup.YOU),
    PROFILES(SettingsRailGroup.YOU),
    APPEARANCE(SettingsRailGroup.LOOK),
    LAYOUT(SettingsRailGroup.LOOK),
    CONTENT_DISCOVERY(SettingsRailGroup.WATCH),
    PLAYBACK(SettingsRailGroup.WATCH),
    SCOUT(SettingsRailGroup.WATCH),
    INTEGRATION(SettingsRailGroup.SERVICES),
    TRACKING(SettingsRailGroup.SERVICES),
    ADVANCED(SettingsRailGroup.SYSTEM),
    BACKUP(SettingsRailGroup.SYSTEM),
    REPORT(SettingsRailGroup.SYSTEM),
    ABOUT(SettingsRailGroup.SYSTEM),
    DEBUG(SettingsRailGroup.SYSTEM),
    EXPERIENCE(SettingsRailGroup.SYSTEM),
    SOUND(SettingsRailGroup.WATCH),
    SUBTITLES(SettingsRailGroup.WATCH),
    PICTURE(SettingsRailGroup.WATCH),
    HELP(SettingsRailGroup.SYSTEM),

    // Pages that open from a row, never entries of the menu.
    MY_ACCOUNT(SettingsRailGroup.YOU),
    SOURCE_CHOICE(SettingsRailGroup.WATCH),
    SOURCE_CARDS(SettingsRailGroup.WATCH),
    TORRENTS(SettingsRailGroup.WATCH)
}

/** The menu, top to bottom. Essential has its own, shorter one. */
private val MENU = listOf(
    SettingsCategory.SEARCH, SettingsCategory.ACCOUNT, SettingsCategory.APPEARANCE, SettingsCategory.LAYOUT,
    SettingsCategory.CONTENT_DISCOVERY, SettingsCategory.PLAYBACK, SettingsCategory.SOUND, SettingsCategory.SUBTITLES,
    SettingsCategory.PICTURE, SettingsCategory.SCOUT, SettingsCategory.TRACKING, SettingsCategory.HELP, SettingsCategory.DEBUG
)

private val ESSENTIAL_MENU = SettingsCategory.entries.filter { it.ordinal < SettingsCategory.EXPERIENCE.ordinal }

/** The pages somebody can get to: the menu's own and those that open from a row on one of them. */
internal fun reachableSettingsPages(menu: List<SettingsCategory>, isEssentialMode: Boolean, reportsAvailable: Boolean): List<SettingsCategory> =
    if (isEssentialMode) menu else SettingsCategory.entries.filter {
        it.menuEntry(null, isEssentialMode = false) in menu && (it != SettingsCategory.REPORT || reportsAvailable)
    }

internal fun visibleSettingsCategories(
    isPrimaryProfile: Boolean,
    isEssentialMode: Boolean,
    isDebugBuild: Boolean,
    reportsAvailable: Boolean = false
): List<SettingsCategory> = (if (isEssentialMode) ESSENTIAL_MENU else MENU).filter { category ->
    when (category) {
        SettingsCategory.ACCOUNT,
        SettingsCategory.PROFILES,
        SettingsCategory.BACKUP -> isPrimaryProfile
        SettingsCategory.DEBUG -> isDebugBuild && !isEssentialMode
        SettingsCategory.EXPERIENCE -> false
        SettingsCategory.SCOUT -> com.nuvio.tv.domain.model.ScoutFeature.available
        SettingsCategory.REPORT -> reportsAvailable
        else -> true
    }
}

internal fun List<SettingsCategory>.startsNewGroup(index: Int): Boolean =
    index > 0 && this[index - 1].group != this[index].group
