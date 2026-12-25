package com.nuvio.tv.ui.navigation

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.navigation.NavController
import com.nuvio.tv.core.ratinglimit.SourcePinGate
import com.nuvio.tv.ui.components.SourcePinGuard
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private val SOURCE_PAGES = setOf(Screen.AddonManager.route, Screen.Plugins.route)

@HiltViewModel
internal class SourcePinLockViewModel @Inject constructor(private val gate: SourcePinGate) : ViewModel() {
    fun lock() = gate.lock()
}

/** Locks once the page that was left has faded out, so that it does not turn into the PIN page on its way. */
internal class LockOnLeaving(private val scope: CoroutineScope, private val lock: () -> Unit) {
    private var waiting: Job? = null

    /** [next] is the state of the page now opening; it is resumed when the transition is over. */
    fun left(next: Flow<Lifecycle.State>?) {
        if (next == null) return now()
        waiting?.cancel()
        waiting = scope.launch {
            next.first { it == Lifecycle.State.RESUMED || it == Lifecycle.State.DESTROYED }
            lock()
        }
    }

    fun back() {
        waiting?.cancel()
    }

    fun now() {
        waiting?.cancel()
        lock()
    }
}

/** Asks for the PIN again once a profile with a rating limit has left Settings, or Arc has left the screen. */
@Composable
internal fun SourcePinLock(navController: NavController, viewModel: SourcePinLockViewModel = hiltViewModel()) {
    val scope = rememberCoroutineScope()
    val leaving = remember(scope, viewModel) { LockOnLeaving(scope, viewModel::lock) }
    DisposableEffect(navController) {
        val listener = NavController.OnDestinationChangedListener { controller, destination, _ ->
            val settingsBehind = runCatching { controller.getBackStackEntry(Screen.Settings.route) }.isSuccess
            if (SourcePinGate.staysOpen(destination.route, settingsBehind, SOURCE_PAGES)) {
                leaving.back()
            } else {
                leaving.left(controller.currentBackStackEntry?.lifecycle?.currentStateFlow)
            }
        }
        navController.addOnDestinationChangedListener(listener)
        onDispose { navController.removeOnDestinationChangedListener(listener) }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { leaving.now() }
}

@Composable
internal fun SourcePage(@StringRes title: Int, onCancel: () -> Unit, content: @Composable () -> Unit) {
    SourcePinGuard(page = stringResource(title), onCancel = onCancel, content = content)
}
