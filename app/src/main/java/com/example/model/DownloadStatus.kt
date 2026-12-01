package com.example.model

enum class DownloadStatus(val displayLabel: String) {
    QUEUED("Queued"),
    PROBING("Analyzing"),
    DOWNLOADING("Downloading"),
    MERGING("Merging"),
    PAUSED("Paused"),
    COMPLETED("Completed"),
    FAILED("Failed"),
    CANCELLED("Cancelled");

    val isTerminal: Boolean
        get() = this == COMPLETED || this == FAILED || this == CANCELLED

    val isActive: Boolean
        get() = this == QUEUED || this == PROBING || this == DOWNLOADING || this == MERGING
}
