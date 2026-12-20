package io.github.jcool_j.pocketil.data

import java.io.IOException

internal object PackSpace {
    private const val RESERVE = 32L * 1024 * 1024
    const val MESSAGE = "אין מספיק מקום אחסון פנוי. פנו מקום במכשיר ונסו שוב."
    class Full : IOException(MESSAGE)

    fun requireRoom(available: Long, bytes: Long) {
        if (available < RESERVE || bytes > available - RESERVE) throw Full()
    }

    fun isFull(error: Throwable) = generateSequence(error) { it.cause }.any {
        it is Full || it.message.orEmpty().contains("ENOSPC") ||
            it.message.orEmpty().contains("No space left on device", ignoreCase = true)
    }
}
