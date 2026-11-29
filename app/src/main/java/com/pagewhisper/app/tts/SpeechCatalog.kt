package com.pagewhisper.app.tts

/**
 * The voice list a person sees, without the voices they chose to hide (Settings → Voice → Choose which voices to show).
 * A hidden voice is stored by its id ("af_heart"). Nothing is deleted; the voice comes back when it is ticked again.
 */
object Visible {
    fun kokoro(hidden: Collection<String>): List<Voice> = Voices.all.filter { it.id !in hidden }
}
