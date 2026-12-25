package org.mobileofficefree.app

import org.junit.Assert.assertEquals
import org.junit.Test

class WayBackTest {
    private val own = "org.mobileofficefree.app"
    private val chat = "com.whatsapp"

    @Test
    fun aDocumentClosesBackToTheAppItCameFrom() {
        // Shown inside the other app's own task: its screen lies right under this one.
        assertEquals(WayBack.FINISH, wayBack(chat, own, newTask = false, root = false))
        // Given a task of its own: the other app was in front before it.
        assertEquals(WayBack.FINISH, wayBack(chat, own, newTask = true, root = true))
        // Put on top of this app, which was open already: that is not where the person came from.
        assertEquals(WayBack.TASK_BACK, wayBack(chat, own, newTask = true, root = false))
    }

    @Test
    fun otherwiseWhatLiesUnderItIsShown() {
        // "Open" after a save: the document it was made from.
        assertEquals(WayBack.FINISH, wayBack(own, own, newTask = false, root = false))
        // Nobody known, or a command line: the home screen, or this app's screen under it.
        for (from in listOf(null, "com.android.shell")) {
            assertEquals(WayBack.HOME, wayBack(from, own, newTask = true, root = true))
            assertEquals(WayBack.FINISH, wayBack(from, own, newTask = true, root = false))
        }
    }
}
