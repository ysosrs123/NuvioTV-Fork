package com.nuvio.tv.core.report

import android.content.Context
import android.hardware.display.DisplayManager
import android.provider.Settings
import android.view.Display
import com.nuvio.tv.core.atmosphere.AtmosphereReadout
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import javax.inject.Inject
import javax.inject.Singleton

/** Why Atmosphere moves or stays still on this screen, for reports that it never shows. */
@Singleton
class AtmosphereFacts @Inject constructor(
    @ApplicationContext private val context: Context
) : ReportFactsProvider {
    override suspend fun reportFacts(): Map<String, String> {
        if (AtmosphereReadout.budget == null) return emptyMap()
        val refresh = runCatching {
            context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate
        }.getOrNull()
        val animator = runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }.getOrNull()
        return mapOf("Atmosphere" to AtmosphereReadout.line(refresh, animator))
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class AtmosphereFactsModule {
    @Binds
    @IntoSet
    abstract fun atmosphere(facts: AtmosphereFacts): ReportFactsProvider
}
