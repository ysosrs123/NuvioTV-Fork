package com.nuvio.tv.domain.model

enum class IntroStyle {
    ARC_OF_LIGHT,
    IGNITION;

    companion object {
        fun decode(name: String?): IntroStyle = entries.firstOrNull { it.name == name } ?: ARC_OF_LIGHT
    }
}
