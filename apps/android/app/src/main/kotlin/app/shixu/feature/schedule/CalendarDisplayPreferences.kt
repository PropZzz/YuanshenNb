package app.shixu.feature.schedule

import android.content.Context
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject

interface CalendarDisplayPreferences {
    var timeline: Boolean
    var showEnergy: Boolean
}

class LocalCalendarDisplayPreferences @Inject constructor(
    @ApplicationContext context: Context,
) : CalendarDisplayPreferences {
    private val prefs = context.getSharedPreferences("calendar_display", Context.MODE_PRIVATE)

    override var timeline: Boolean
        get() = prefs.getBoolean("timeline", false)
        set(value) { prefs.edit().putBoolean("timeline", value).apply() }

    override var showEnergy: Boolean
        get() = prefs.getBoolean("show_energy", true)
        set(value) { prefs.edit().putBoolean("show_energy", value).apply() }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class CalendarDisplayModule {
    @Binds
    abstract fun bindPreferences(local: LocalCalendarDisplayPreferences): CalendarDisplayPreferences
}
