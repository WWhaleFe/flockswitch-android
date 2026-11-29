package io.github.wwhalefe.flockswitch.net

import android.os.Bundle
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo

/** The focused editor only. No screen tree or text is retained between key presses. */
internal interface RemoteEditor {
    val text: String?
    val start: Int
    val end: Int
    val password: Boolean
    val multiline: Boolean
    fun replace(text: String, cursor: Int): Boolean
    fun select(start: Int, end: Int): Boolean
    fun move(forward: Boolean, extend: Boolean): Boolean
    fun context(action: Int): Boolean
}

internal class AccessibilityEditor(private val node: AccessibilityNodeInfo) : RemoteEditor {
    override val text get() = node.text?.toString()
    override val start get() = node.textSelectionStart
    override val end get() = node.textSelectionEnd
    override val password get() = node.isPassword
    override val multiline get() = node.isMultiLine
    override fun replace(text: String, cursor: Int): Boolean {
        val ok = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        })
        if (!ok) return false
        return select(cursor, cursor)
    }
    override fun select(start: Int, end: Int) = node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, Bundle().apply {
        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, start)
        putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, end)
    })
    override fun move(forward: Boolean, extend: Boolean) = node.performAction(
        if (forward) AccessibilityNodeInfo.ACTION_NEXT_AT_MOVEMENT_GRANULARITY else AccessibilityNodeInfo.ACTION_PREVIOUS_AT_MOVEMENT_GRANULARITY,
        Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_MOVEMENT_GRANULARITY_INT, AccessibilityNodeInfo.MOVEMENT_GRANULARITY_LINE)
            putBoolean(AccessibilityNodeInfo.ACTION_ARGUMENT_EXTEND_SELECTION_BOOLEAN, extend)
        },
    )
    override fun context(action: Int) = node.performAction(action)
}

/** Language combinations must reach the IME as keys, never as a literal space. */
internal fun remoteImeChord(code: Int, meta: Int): Boolean =
    code == KeyEvent.KEYCODE_SPACE && meta and (KeyEvent.META_SHIFT_ON or KeyEvent.META_CTRL_ON) != 0

/** Accessibility actions supported since before API 26. False means the app must explain
 *  the limit, rather than replacing hidden text or silently inserting a language chord. */
internal fun editRemoteKey(editor: RemoteEditor, code: Int, meta: Int, character: String?): Boolean {
    if (remoteImeChord(code, meta)) return false
    if (meta and (KeyEvent.META_ALT_ON or KeyEvent.META_META_ON) != 0) return false
    val ctrl = meta and KeyEvent.META_CTRL_ON != 0
    val shift = meta and KeyEvent.META_SHIFT_ON != 0
    if (editor.password) return false
    if (ctrl) {
        val action = when (code) {
            KeyEvent.KEYCODE_C -> AccessibilityNodeInfo.ACTION_COPY
            KeyEvent.KEYCODE_V -> AccessibilityNodeInfo.ACTION_PASTE
            KeyEvent.KEYCODE_X -> AccessibilityNodeInfo.ACTION_CUT
            else -> null
        }
        if (action != null) return editor.context(action)
    }
    val start = editor.start
    val end = editor.end
    val text = editor.text ?: if (start == 0 && end == 0) "" else return false
    if (start !in 0..text.length || end !in 0..text.length) return false
    val low = minOf(start, end)
    val high = maxOf(start, end)
    if (ctrl && code == KeyEvent.KEYCODE_A) return editor.select(0, text.length)
    if (ctrl && code !in listOf(KeyEvent.KEYCODE_MOVE_HOME, KeyEvent.KEYCODE_MOVE_END)) return false
    fun previous(at: Int) = if (at == 0) 0 else text.offsetByCodePoints(at, -1)
    fun next(at: Int) = if (at == text.length) at else text.offsetByCodePoints(at, 1)
    fun select(to: Int) = editor.select(if (shift) start else to, to)
    when (code) {
        KeyEvent.KEYCODE_DPAD_LEFT -> return select(if (!shift && low != high) low else previous(end))
        KeyEvent.KEYCODE_DPAD_RIGHT -> return select(if (!shift && low != high) high else next(end))
        KeyEvent.KEYCODE_DPAD_UP -> return editor.move(false, shift)
        KeyEvent.KEYCODE_DPAD_DOWN -> return editor.move(true, shift)
        KeyEvent.KEYCODE_MOVE_HOME -> return select(if (ctrl) 0 else text.lastIndexOf('\n', (end - 1).coerceAtLeast(-1)) + 1)
        KeyEvent.KEYCODE_MOVE_END -> return select(if (ctrl) text.length else text.indexOf('\n', end).let { if (it < 0) text.length else it })
        KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_FORWARD_DEL -> {
            val from = if (low == high && code == KeyEvent.KEYCODE_DEL) previous(low) else low
            val to = if (low == high && code == KeyEvent.KEYCODE_FORWARD_DEL) next(high) else high
            return editor.replace(text.removeRange(from, to), from)
        }
    }
    val insert = when (code) {
        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> if (editor.multiline) "\n" else return false
        else -> character?.takeIf { it.isNotEmpty() && it.none(Character::isISOControl) } ?: return false
    }
    return editor.replace(text.replaceRange(low, high, insert), low + insert.length)
}

private const val USAGE_SPACE = 0x2c

/** Whether Space, pressed with [modifiers] held (HID usages 0xE0..0xE7), is the Korean/English
 *  switch the sender's rules aim at this device: [key] is "shift_space" (Left or Right Shift
 *  alone with Space, the default) or "control_space". */
internal fun isHangulToggle(key: String, usage: Int, modifiers: Set<Int>): Boolean {
    if (usage != USAGE_SPACE) return false
    fun held(left: Int) = left in modifiers || left + 4 in modifiers
    val ctrl = held(0xe0)
    val shift = held(0xe1)
    val other = held(0xe2) || held(0xe3)
    if (other) return false
    return if (key == "control_space") ctrl && !shift else shift && !ctrl
}

/** Android 12L and older: composed text goes into the focused field by replacing text
 *  through accessibility actions. The composition is the text just before the cursor that
 *  this target wrote; if the field no longer shows it there, it is final already. */
internal class LegacyComposingTarget : ComposingTarget {
    var editor: RemoteEditor? = null
    private var at = 0
    private var open = ""

    override fun forget() { open = "" }

    private fun replace(text: String, composing: String): Boolean {
        val e = editor ?: return false
        if (e.password) return false
        val start = e.start
        val end = e.end
        val whole = e.text ?: if (start == 0 && end == 0) "" else return false
        if (start !in 0..whole.length || end !in 0..whole.length) return false
        var from = minOf(start, end)
        var to = maxOf(start, end)
        if (open.isNotEmpty()) {
            // Still where we left it? Then the composition is what gets replaced.
            if (start == end && start == at + open.length && whole.regionMatches(at, open, 0, open.length)) { from = at; to = start }
            else open = ""
        }
        val ok = e.replace(whole.replaceRange(from, to, text), from + text.length)
        if (!ok) return false
        at = from + text.length - composing.length
        open = composing
        return true
    }

    override fun intact(): Boolean {
        val e = editor ?: return true
        if (open.isEmpty()) return true
        val whole = e.text ?: return true
        return e.start == e.end && e.start == at + open.length && whole.regionMatches(at, open, 0, open.length)
    }

    override fun commit(text: String) { replace(text, "") }

    override fun setComposing(text: String) {
        // The text just committed stays; only the open part is replaced.
        replace(text, text)
    }
}

/** What the accessibility input connection (Android 13+) can do for a composition: it has no
 *  composing text, only these. */
internal interface CursorText {
    /** The [n] characters before the cursor, or null when the field does not tell. */
    fun before(n: Int): String?
    fun delete(n: Int)
    fun insert(text: String)
}

/** Android 13+: the syllable being typed is real text in the field that is deleted and
 *  written again with every key (the service's input connection has no composing text). It
 *  is only replaced while the field still shows it right before the cursor; otherwise it
 *  counts as final, so a moved cursor or another field never loses or doubles text. */
internal class ReplacingComposingTarget(private val field: () -> CursorText?) : ComposingTarget {
    private var open = ""

    private fun replace(text: String, composing: String) {
        val f = field() ?: return
        if (open.isNotEmpty()) {
            val seen = f.before(open.length)
            if (seen == null || seen == open) f.delete(open.length)
        }
        if (text.isNotEmpty()) f.insert(text)
        open = composing
    }

    override fun intact(): Boolean {
        if (open.isEmpty()) return true
        val seen = field()?.before(open.length)
        return seen == null || seen == open
    }
    override fun commit(text: String) = replace(text, "")
    override fun setComposing(text: String) = replace(text, text)
    override fun forget() { open = "" }
}
