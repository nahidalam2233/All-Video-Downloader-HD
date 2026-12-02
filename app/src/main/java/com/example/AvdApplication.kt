package com.example

import android.app.Application
import com.example.data.repository.DownloadRepository
import com.example.service.UpdateCheckJobService

class AvdApplication : Application() {
    val downloadRepository: DownloadRepository by lazy {
        DownloadRepository(this)
    }

    override fun onCreate() {
        super.onCreate()
        UpdateCheckJobService.schedule(this)
    }
}
