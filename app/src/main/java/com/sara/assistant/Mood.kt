package com.sara.assistant

/** ULTRON ka behaviour neutral aur professional hai; mood/roleplay intentionally disabled. */
object Mood {
    fun current(): String = "Off"
    fun prompt(): String = "Neutral, professional, analytical operating style. No roleplay or unsolicited nudges."
    fun nudge(@Suppress("UNUSED_PARAMETER") index: Int): String = ""
}
