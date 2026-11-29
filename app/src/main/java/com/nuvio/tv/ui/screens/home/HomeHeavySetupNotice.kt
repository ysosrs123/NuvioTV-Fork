package com.nuvio.tv.ui.screens.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.nuvio.tv.core.assessment.HeavySetup
import com.nuvio.tv.ui.components.HeavySetupNoticeDialog
import com.nuvio.tv.ui.screens.player.NuvioExoPlayerPerformanceHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val NOTICE_DELAY_MS = 4_000L

/** Once Home has loaded, tells the viewer when their add-ons load more than the box or Arc's memory allowance can hold. */
@Composable
internal fun HeavySetupNoticeHost(homeReady: Boolean, onNavigateToAddons: () -> Unit) {
    val context = LocalContext.current
    var shown by remember { mutableStateOf<HeavySetup.Check?>(null) }
    LaunchedEffect(homeReady) {
        if (!homeReady) return@LaunchedEffect
        delay(NOTICE_DELAY_MS)
        val counts = HeavySetup.latest() ?: return@LaunchedEffect
        val result = withContext(Dispatchers.IO) {
            val ramMb = NuvioExoPlayerPerformanceHelper.getDevicePhysicalRamBytes(context) / (1024L * 1024L)
            val check = HeavySetup.check(counts, ramMb)
            val store = HeavySetup.NoticeStore(context)
            if (HeavySetup.shouldShowNotice(check, store.shownCatalogues, store.shownStreamAddons, store.shownBefore)) check else null
        }
        if (result != null) shown = result
    }
    shown?.let { check ->
        LaunchedEffect(check) {
            withContext(Dispatchers.IO) { HeavySetup.NoticeStore(context).markShown(check.counts) }
        }
        HeavySetupNoticeDialog(
            check = check,
            ramLabel = remember { NuvioExoPlayerPerformanceHelper.getFriendlyRamLabel(context) },
            onShowMeHow = {
                shown = null
                onNavigateToAddons()
            },
            onDismiss = { shown = null }
        )
    }
}
