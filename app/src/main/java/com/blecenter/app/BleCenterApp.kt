package com.blecenter.app

import android.app.Application
import com.blecenter.app.data.DraftRepository
import com.blecenter.app.data.EventLogRepository
import com.blecenter.app.data.SettingsRepository

class BleCenterApp : Application() {
    lateinit var settingsRepository: SettingsRepository
        private set
    lateinit var draftRepository: DraftRepository
        private set
    lateinit var eventLogRepository: EventLogRepository
        private set

    override fun onCreate() {
        super.onCreate()
        settingsRepository = SettingsRepository(this)
        draftRepository = DraftRepository(this)
        eventLogRepository = EventLogRepository(this)
    }
}
