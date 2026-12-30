package org.standalones.concat.spike

import android.view.KeyEvent

/** What a hardware keyboard can do in the editor. */
internal enum class EditorShortcut { PLAY, PREVIOUS_FRAME, NEXT_FRAME, START, END, UNDO, REDO, SPLIT, DELETE, COPY, PASTE, MARKER }

internal fun editorShortcut(keyCode: Int, ctrl: Boolean, shift: Boolean): EditorShortcut? = if (ctrl) {
    when (keyCode) {
        KeyEvent.KEYCODE_Z -> if (shift) EditorShortcut.REDO else EditorShortcut.UNDO
        KeyEvent.KEYCODE_Y -> EditorShortcut.REDO
        KeyEvent.KEYCODE_B -> EditorShortcut.SPLIT
        KeyEvent.KEYCODE_C -> EditorShortcut.COPY
        KeyEvent.KEYCODE_V -> EditorShortcut.PASTE
        else -> null
    }
} else {
    when (keyCode) {
        KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> EditorShortcut.PLAY
        KeyEvent.KEYCODE_DPAD_LEFT -> EditorShortcut.PREVIOUS_FRAME
        KeyEvent.KEYCODE_DPAD_RIGHT -> EditorShortcut.NEXT_FRAME
        KeyEvent.KEYCODE_MOVE_HOME -> EditorShortcut.START
        KeyEvent.KEYCODE_MOVE_END -> EditorShortcut.END
        KeyEvent.KEYCODE_S -> EditorShortcut.SPLIT
        KeyEvent.KEYCODE_M -> EditorShortcut.MARKER
        KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_FORWARD_DEL -> EditorShortcut.DELETE
        else -> null
    }
}
