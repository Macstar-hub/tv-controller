package com.example.gplusmobile

import android.app.Activity
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.TextView

/** Opens only when the user taps Keyboard; sends committed phone edits as Bluetooth HID keys. */
internal class ManualTvKeyboard(
    private val activity: Activity,
    private val remote: () -> BluetoothDpad?,
    private val button: Button,
    private val input: EditText,
    private val status: TextView,
) {
    var active = false
        private set
    private var previous = ""
    private var updating = false

    init {
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (!active || updating) return
                val current = s?.toString().orEmpty()
                if (current == previous) return
                val strokes = when {
                    current.startsWith(previous) -> KeyboardStrokes.forText(current.drop(previous.length))
                    previous.startsWith(current) -> KeyboardStrokes.backspaces(previous.length - current.length)
                    else -> KeyboardStrokes.forText(current)?.let { listOf(KeyboardStrokes.selectAll()) + it }
                }
                if (strokes == null) {
                    status.text = "Bluetooth typing supports the English keyboard. Switch phone input to English."
                    restorePrevious()
                    return
                }
                if (remote()?.type(strokes) != true) {
                    restorePrevious()
                    close()
                    status.text = "Bluetooth remote disconnected. Connect it and tap Keyboard again."
                    return
                }
                previous = current
                if (input.selectionStart != input.text.length) input.setSelection(input.text.length)
            }
        })
    }

    fun toggle(): Boolean {
        if (active) {
            close()
            return true
        }
        if (remote()?.isConnected != true) {
            status.text = "Connect Bluetooth remote to type on the TV."
            return false
        }
        active = true
        previous = ""
        updating = true
        input.setText("")
        updating = false
        input.visibility = View.VISIBLE
        button.text = "Close Keyboard"
        status.text = "Select a TV text field, then type here."
        input.requestFocus()
        input.post {
            if (active) {
                val keyboard = activity.getSystemService(InputMethodManager::class.java)
                if (!keyboard.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)) {
                    input.postDelayed({
                        if (active) keyboard.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
                    }, 150)
                }
            }
        }
        return true
    }

    fun submit(): Boolean {
        if (!active) return false
        val sent = remote()?.type(listOf(KeyboardStrokes.enter())) == true
        if (!sent) close()
        status.text = if (sent) "Enter sent to TV" else "Bluetooth remote disconnected."
        return true
    }

    fun close() {
        if (!active) return
        active = false
        remote()?.stopTyping()
        activity.getSystemService(InputMethodManager::class.java)
            .hideSoftInputFromWindow(input.windowToken, 0)
        input.clearFocus()
        input.visibility = View.GONE
        button.text = "Keyboard"
        status.text = "Tap Keyboard to type on the TV."
    }

    private fun restorePrevious() {
        updating = true
        input.setText(previous)
        input.setSelection(previous.length)
        updating = false
    }
}
