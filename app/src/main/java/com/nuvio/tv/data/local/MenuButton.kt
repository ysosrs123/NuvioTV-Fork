package com.nuvio.tv.data.local

import android.view.KeyEvent

/** The coloured remote button that opens the long-press menu outside the player. */
enum class MenuButton(val id: String, val keyCode: Int) {
    RED("red", KeyEvent.KEYCODE_PROG_RED),
    GREEN("green", KeyEvent.KEYCODE_PROG_GREEN),
    YELLOW("yellow", KeyEvent.KEYCODE_PROG_YELLOW),
    BLUE("blue", KeyEvent.KEYCODE_PROG_BLUE);

    companion object {
        fun fromId(id: String?): MenuButton? = entries.firstOrNull { it.id == id }
    }
}

/** Turns one press of the chosen button into one menu request and swallows the rest of that press. */
class MenuButtonPress {
    private var heldKey: Int? = null

    fun takesKey(chosen: MenuButton?, inPlayer: Boolean, keyCode: Int, action: Int, repeatCount: Int, openMenu: () -> Unit): Boolean {
        if (action == KeyEvent.ACTION_UP && heldKey == keyCode) {
            heldKey = null
            return true
        }
        if (action != KeyEvent.ACTION_DOWN) return false
        if (repeatCount > 0) return heldKey == keyCode
        heldKey = null
        if (inPlayer || chosen?.keyCode != keyCode) return false
        heldKey = keyCode
        openMenu()
        return true
    }
}
