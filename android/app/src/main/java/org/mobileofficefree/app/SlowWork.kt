package org.mobileofficefree.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Something the person waits for that may take a while (a large file being written). Main thread. */
class SlowWork(private val scope: CoroutineScope) {
    /** It has been going on for longer than a moment: the screen shows a moving line. */
    var on by mutableStateOf(false)
        private set

    /** Runs [block], and says so with [on] when it does not end soon. */
    suspend fun <T> showing(block: suspend () -> T): T {
        val slow = scope.launch {
            delay(SHOWN_AFTER_MS)
            on = true
        }
        try {
            return block()
        } finally {
            slow.cancel()
            on = false
        }
    }

    private companion object {
        /** Work that ends sooner is not worth a line that comes and goes. */
        const val SHOWN_AFTER_MS = 400L
    }
}
