package com.pankajanand.historicalmf

import android.app.Application
import com.pankajanand.historicalmf.data.MfRepository

class MfExplorerApp : Application() {
    lateinit var repository: MfRepository
        private set

    override fun onCreate() {
        super.onCreate()
        repository = MfRepository(this)
    }
}
