package com.example.ui.share

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.example.PhoneLinkApplication
import com.example.R
import com.example.service.PhoneLinkService
import kotlinx.coroutines.launch

class ShareTargetActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PhoneLinkService.start(this)
        lifecycleScope.launch {
            handleShareIntent(intent)
            finish()
        }
    }

    private suspend fun handleShareIntent(intent: Intent?) {
        intent ?: return
        val app = applicationContext as PhoneLinkApplication

        when (intent.action) {
            Intent.ACTION_SEND -> {
                val streamUri = getParcelableUri(intent, Intent.EXTRA_STREAM)
                    ?: extractClipDataUris(intent).firstOrNull()
                val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)

                if (streamUri != null) {
                    val result = app.container.fileTransferManager.stageAndSendBatch(listOf(streamUri))
                    val message = if (result.queuedCount > 0) {
                        getString(R.string.sending_file_to_mac)
                    } else {
                        "Skipped empty or unreadable item"
                    }
                    Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
                } else if (!sharedText.isNullOrBlank()) {
                    val ok = app.container.clipboardHandler.sendTextToMac(
                        text = sharedText,
                        sourceLabel = "Shared text to Mac"
                    )
                    val msg = if (ok) getString(R.string.clipboard_sent_toast) else getString(R.string.not_connected_toast)
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                }
            }

            Intent.ACTION_SEND_MULTIPLE -> {
                val streamUris = getParcelableUriList(intent)
                val uris = if (streamUris.isNotEmpty()) streamUris else extractClipDataUris(intent)
                if (uris.isNotEmpty()) {
                    val result = app.container.fileTransferManager.stageAndSendBatch(uris)
                    val msg = when {
                        result.queuedCount == 0 -> "Skipped ${result.skipped.size} empty or unreadable item(s)"
                        result.skipped.isNotEmpty() ->
                            "Sending ${result.queuedCount} of ${uris.size} files (${result.skipped.size} skipped)"
                        else -> getString(R.string.sending_multiple_files_to_mac, result.queuedCount)
                    }
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                } else {
                    val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
                    if (!sharedText.isNullOrBlank()) {
                        val ok = app.container.clipboardHandler.sendTextToMac(
                            text = sharedText,
                            sourceLabel = "Shared text to Mac"
                        )
                        val msg = if (ok) getString(R.string.clipboard_sent_toast) else getString(R.string.not_connected_toast)
                        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun getParcelableUri(intent: Intent, key: String): Uri? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(key, Uri::class.java)
        } else {
            intent.getParcelableExtra(key)
        }
    }

    @Suppress("DEPRECATION")
    private fun getParcelableUriList(intent: Intent): List<Uri> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        } else {
            intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
        }
    }

    private fun extractClipDataUris(intent: Intent): List<Uri> {
        val clip = intent.clipData ?: return emptyList()
        return buildList {
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i)?.uri?.let { add(it) }
            }
        }
    }
}
