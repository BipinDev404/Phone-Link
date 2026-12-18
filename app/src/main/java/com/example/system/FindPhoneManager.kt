package com.example.system

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import com.example.R
import com.example.data.ActivityCategory
import com.example.data.ActivityRepository
import com.example.data.ConnectionLogRepository
import com.example.network.PhoneLinkClient
import com.example.protocol.FindPhonePayload
import com.example.protocol.MessageTypes
import com.example.service.PhoneLinkService
import com.example.ui.findphone.FindPhoneActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class FindPhoneManager(
    private val context: Context,
    private val client: PhoneLinkClient,
    private val activityRepository: ActivityRepository,
    private val logRepository: ConnectionLogRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _isRinging = MutableStateFlow(false)
    val isRinging: StateFlow<Boolean> = _isRinging.asStateFlow()

    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val cameraManager = context.getSystemService(CameraManager::class.java)
    private var mediaPlayer: MediaPlayer? = null
    private var toneGenerator: ToneGenerator? = null
    private var toneJob: Job? = null
    private var torchJob: Job? = null
    private var torchCameraId: String? = null
    private var previousAlarmVolume: Int? = null

    @Synchronized
    fun setRinging(on: Boolean, sendAck: Boolean = true) {
        if (on) {
            if (sendAck) {
                client.send(MessageTypes.FIND_PHONE_ACK, FindPhonePayload(on = true))
            }
            if (_isRinging.value) {
                logRepository.info("FIND", "Already ringing; re-acknowledged find_phone on=true")
                launchFindPhoneUi()
                return
            }
            _isRinging.value = true
            logRepository.info("FIND", "Starting Find My Phone alarm, vibration, torch, and screen")
            startAlarm()
            startVibration()
            startTorchFlash()
            launchFindPhoneUi()
            activityRepository.log(
                ActivityCategory.SYNC,
                "Find My Phone",
                "Ringing at maximum alarm volume"
            )
        } else {
            val wasRinging = _isRinging.value || mediaPlayer != null || toneJob != null || torchJob != null
            _isRinging.value = false
            stopAlarm()
            stopVibration()
            stopTorchFlash()
            cancelFindPhoneNotification()
            if (sendAck) {
                client.send(MessageTypes.FIND_PHONE_ACK, FindPhonePayload(on = false))
            }
            if (wasRinging) {
                logRepository.info("FIND", "Stopped Find My Phone alarm")
            }
        }
    }

    private fun startAlarm() {
        runCatching {
            audioManager?.let { am ->
                if (previousAlarmVolume == null) {
                    previousAlarmVolume = am.getStreamVolume(AudioManager.STREAM_ALARM)
                }
                val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
                am.setStreamVolume(AudioManager.STREAM_ALARM, maxVol, 0)
            }

            val candidates = listOfNotNull(
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                Settings.System.DEFAULT_ALARM_ALERT_URI,
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            ).distinct()

            var started = false
            for (uri in candidates) {
                val player = MediaPlayer()
                val ok = runCatching {
                    player.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    player.setDataSource(context, uri)
                    player.isLooping = true
                    player.prepare()
                    player.start()
                    mediaPlayer = player
                    true
                }.onFailure { err ->
                    runCatching { player.release() }
                    logRepository.warn("FIND", "URI $uri failed: ${err.message}")
                }.getOrDefault(false)

                if (ok) {
                    started = true
                    break
                }
            }

            if (!started) {
                startFallbackToneGenerator()
            }
        }.onFailure { err ->
            logRepository.error("FIND", "Alarm error: ${err.message}")
            startFallbackToneGenerator()
        }
    }

    private fun startFallbackToneGenerator() {
        toneJob?.cancel()
        runCatching {
            val tg = ToneGenerator(AudioManager.STREAM_ALARM, 100)
            toneGenerator = tg
            toneJob = scope.launch {
                while (isActive && _isRinging.value) {
                    tg.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 600)
                    delay(850L)
                }
            }
            logRepository.info("FIND", "Using ToneGenerator fallback alarm")
        }.onFailure { err ->
            logRepository.error("FIND", "ToneGenerator fallback failed: ${err.message}")
        }
    }

    private fun stopAlarm() {
        toneJob?.cancel()
        toneJob = null
        runCatching {
            toneGenerator?.stopTone()
            toneGenerator?.release()
        }
        toneGenerator = null

        runCatching {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        }
        mediaPlayer = null

        previousAlarmVolume?.let { prev ->
            runCatching {
                audioManager?.setStreamVolume(AudioManager.STREAM_ALARM, prev, 0)
            }
        }
        previousAlarmVolume = null
    }

    private fun startVibration() {
        val vibrator = getVibrator() ?: return
        val pattern = longArrayOf(0, 500, 300, 500, 300)
        runCatching {
            vibrator.vibrate(VibrationEffect.createWaveform(pattern, 0))
        }.onFailure { err ->
            logRepository.warn("FIND", "Vibration failed: ${err.message}")
        }
    }

    private fun stopVibration() {
        runCatching { getVibrator()?.cancel() }
    }

    private fun startTorchFlash() {
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH)) return
        val cm = cameraManager ?: return
        val camId = runCatching {
            cm.cameraIdList.firstOrNull { id ->
                val chars = cm.getCameraCharacteristics(id)
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val facing = chars.get(CameraCharacteristics.LENS_FACING)
                hasFlash && facing == CameraCharacteristics.LENS_FACING_BACK
            } ?: cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        }.getOrNull() ?: return

        torchCameraId = camId
        torchJob?.cancel()
        torchJob = scope.launch {
            var torchOn = false
            while (isActive && _isRinging.value) {
                torchOn = !torchOn
                runCatching { cm.setTorchMode(camId, torchOn) }
                    .onFailure { err ->
                        logRepository.warn("FIND", "Torch unavailable: ${err.message}")
                        return@launch
                    }
                delay(400L)
            }
        }
    }

    private fun stopTorchFlash() {
        torchJob?.cancel()
        torchJob = null
        val camId = torchCameraId
        torchCameraId = null
        if (camId != null) {
            runCatching { cameraManager?.setTorchMode(camId, false) }
        }
    }

    private fun getVibrator(): Vibrator? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        }
    }

    private fun launchFindPhoneUi() {
        val activityIntent = Intent(context, FindPhoneActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }

        val fullScreenPendingIntent = PendingIntent.getActivity(
            context,
            901,
            activityIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = PendingIntent.getBroadcast(
            context,
            902,
            Intent(FindPhoneActivity.ACTION_STOP_ALARM).setPackage(context.packageName),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = NotificationCompat.Builder(context, PhoneLinkService.CHANNEL_FIND_PHONE)
            .setSmallIcon(R.drawable.ic_stat_phonelink)
            .setColor(0xFF0A84FF.toInt())
            .setContentTitle(context.getString(R.string.find_phone_title))
            .setContentText(context.getString(R.string.find_phone_notif_body))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setFullScreenIntent(fullScreenPendingIntent, true)
            .setOngoing(true)
            .addAction(0, context.getString(R.string.find_phone_stop), stopIntent)
            .build()

        context.getSystemService(NotificationManager::class.java)?.notify(FIND_PHONE_NOTIF_ID, notification)
        runCatching { context.startActivity(activityIntent) }
            .onFailure { err ->
                logRepository.warn("FIND", "Direct startActivity blocked (using full-screen notification): ${err.message}")
            }
    }

    private fun cancelFindPhoneNotification() {
        context.getSystemService(NotificationManager::class.java)?.cancel(FIND_PHONE_NOTIF_ID)
    }

    companion object {
        const val FIND_PHONE_NOTIF_ID = 1002
    }
}
