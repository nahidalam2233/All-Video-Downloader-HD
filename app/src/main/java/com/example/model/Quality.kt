package com.example.model

enum class Quality(
    val label: String,
    val targetHeight: Int,
    val isAudioOnly: Boolean = false,
    val preferMp4: Boolean = false
) {
    BEST("Best", 4320),
    UHD_8K("8K", 4320),
    UHD_4K("4K", 2160),
    QHD_1440("1440p", 1440),
    FHD_1080("1080p", 1080),
    HD_720("720p", 720),
    MP4("MP4", 1080, preferMp4 = true),
    MP3("MP3", 0, isAudioOnly = true)
}
