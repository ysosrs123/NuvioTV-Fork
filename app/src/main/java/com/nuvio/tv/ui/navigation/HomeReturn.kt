package com.nuvio.tv.ui.navigation

import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.navigation.NavController
import androidx.navigation.NavHostController

private val MENU_PAGES = setOf(
    Screen.Search, Screen.Discover, Screen.Library, Screen.Calendar, Screen.Settings, Screen.Scout
).map { it.route }.toSet()

/** Whether a move leads from a page of the main menu to Home. */
internal fun isMenuPageToHome(from: String?, to: String?): Boolean = to == Screen.Home.route && from in MENU_PAGES

/**
 * Coming from a page of the main menu, Home is built anew in one long frame. With a fade that frame stays unseen: Home
 * starts at no strength and the page being left still covers it. With [cut] Home stands there with its first frame.
 */
internal class HomeReturn(private val switchedOn: () -> Boolean = ::readSwitch) {
    private var route: String? = null

    /** The move under way goes to Home, without a fade. */
    var cut = false
        private set

    fun movedTo(next: String?) {
        if (next == route) return
        cut = isMenuPageToHome(route, next) && switchedOn()
        if (isMenuPageToHome(route, next)) Log.i("HomeReturn", "from $route cut=$cut")
        route = next
    }

    private companion object {
        /** Box testing only: `adb shell setprop debug.arc.home.cut 1`; read again on every return. */
        fun readSwitch(): Boolean = runCatching {
            Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, "debug.arc.home.cut") as? String
        }.getOrNull() == "1"
    }
}

/** Follows [navController]; it hears of a move before the pages are composed for it. */
@Composable
internal fun rememberHomeReturn(navController: NavHostController): HomeReturn {
    val homeReturn = remember(navController) { HomeReturn() }
    DisposableEffect(navController, homeReturn) {
        val listener = NavController.OnDestinationChangedListener { _, destination, _ -> homeReturn.movedTo(destination.route) }
        navController.addOnDestinationChangedListener(listener)
        onDispose { navController.removeOnDestinationChangedListener(listener) }
    }
    return homeReturn
}
