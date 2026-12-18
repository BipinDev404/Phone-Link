package com.example.ui.share

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import com.example.PhoneLinkApplication
import com.example.R

class ClipboardSyncActivity : ComponentActivity() {
    private var handled = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !handled) {
            handled = true
            val app = applicationContext as PhoneLinkApplication
            val copyText = intent?.getStringExtra(EXTRA_COPY_TEXT)
            if (copyText != null) {
                app.container.clipboardHandler.applyTextFromForeground(copyText, cancelNotification = true)
                Toast.makeText(this, getString(R.string.clipboard_copied_toast), Toast.LENGTH_SHORT).show()
            } else {
                val sent = app.container.clipboardHandler.readAndSendIfChanged(force = true)
                val msg = if (sent) {
                    getString(R.string.clipboard_sent_toast)
                } else {
                    getString(R.string.clipboard_empty_or_offline_toast)
                }
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
            finish()
        }
    }

    companion object {
        const val EXTRA_COPY_TEXT = "extra_copy_text"
    }
}
