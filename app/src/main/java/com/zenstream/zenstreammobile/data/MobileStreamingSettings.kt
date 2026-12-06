package com.zenstream.zenstreammobile.data

enum class MobileMusicQuality {
    AUTO,
    AAC_96,
    AAC_128,
}

enum class MobileVideoQuality {
    AUTO,
    P480,
    P720,
}

data class MobileStreamingSettings(
    val wifiOnly: Boolean = false,
    val music: MobileMusicQuality = MobileMusicQuality.AUTO,
    val video: MobileVideoQuality = MobileVideoQuality.AUTO,
)
