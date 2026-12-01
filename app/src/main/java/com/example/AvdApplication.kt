package com.example

import android.app.Application
import com.example.data.repository.DownloadRepository

class AvdApplication : Application() {
    val downloadRepository: DownloadRepository by lazy {
        DownloadRepository(this)
    }
}
