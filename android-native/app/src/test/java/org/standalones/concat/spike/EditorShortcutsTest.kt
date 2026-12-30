package org.standalones.concat.spike

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EditorShortcutsTest {
    @Test
    fun theUsualKeysDoTheUsualThings() {
        assertEquals(EditorShortcut.PLAY, editorShortcut(KeyEvent.KEYCODE_SPACE, false, false))
        assertEquals(EditorShortcut.UNDO, editorShortcut(KeyEvent.KEYCODE_Z, true, false))
        assertEquals(EditorShortcut.REDO, editorShortcut(KeyEvent.KEYCODE_Z, true, true))
        assertEquals(EditorShortcut.SPLIT, editorShortcut(KeyEvent.KEYCODE_S, false, false))
        assertEquals(EditorShortcut.PASTE, editorShortcut(KeyEvent.KEYCODE_V, true, false))
        assertNull(editorShortcut(KeyEvent.KEYCODE_V, false, false))
        assertNull(editorShortcut(KeyEvent.KEYCODE_S, true, false))
    }
}
