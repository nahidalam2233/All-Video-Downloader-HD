package com.example.model

data class DownloadOptions(
    val quality: Quality = Quality.FHD_1080,
    val subtitles: Boolean = false,
    val playlist: Boolean = false,
    val embedThumb: Boolean = true
)
