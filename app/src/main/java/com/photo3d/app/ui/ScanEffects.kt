package com.photo3d.app.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.SystemClock
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.LifecycleOwner
import kotlin.math.abs

/** Writes the low-battery flag (under 20%) into the scan screen. */
@Composable
internal fun BatteryWatcher(onLow: (Boolean) -> Unit) {
    val cb by rememberUpdatedState(onLow)
    val context = LocalContext.current
    DisposableEffect(Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
                if (level >= 0 && scale > 0) cb(level * 100 / scale < 20)
            }
        }
        try {
            context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        } catch (_: Throwable) {
        }
        onDispose {
            try {
                context.unregisterReceiver(receiver)
            } catch (_: Throwable) {
            }
        }
    }
}

/** Binds CameraX preview + image capture while the scan screen is shown. */
@Composable
internal fun CameraSession(
    hasPermission: Boolean,
    owner: LifecycleOwner,
    previewView: PreviewView,
    camera: ScanCamera,
    onCoverage: (Float) -> Unit,
    onError: (String) -> Unit,
) {
    val coverageCb by rememberUpdatedState(onCoverage)
    val errorCb by rememberUpdatedState(onError)
    DisposableEffect(hasPermission) {
        if (hasPermission) {
            camera.bind(
                owner = owner,
                previewView = previewView,
                onCoverage = { cov -> coverageCb(cov) },
                onError = { err -> errorCb(err) },
            )
        }
        onDispose { camera.unbind() }
    }
}

/**
 * AUTO capture: the rotation vector sensor (gyroscope + compass) detects each 9° turn
 * and calls [onAutoCapture] when the distance ring is green.
 */
@Composable
internal fun TurnSensor(
    hasPermission: Boolean,
    autoMode: Boolean,
    busy: Boolean,
    photoCount: Int,
    coverage: Float,
    onAngle: (Int) -> Unit,
    onElevation: (Float) -> Unit,
    onAutoCapture: () -> Unit,
    onMessage: (String, Boolean) -> Unit,
) {
    val context = LocalContext.current
    val auto by rememberUpdatedState(autoMode)
    val isBusy by rememberUpdatedState(busy)
    val count by rememberUpdatedState(photoCount)
    val cov by rememberUpdatedState(coverage)
    val angleCb by rememberUpdatedState(onAngle)
    val elevationCb by rememberUpdatedState(onElevation)
    val captureCb by rememberUpdatedState(onAutoCapture)
    val messageCb by rememberUpdatedState(onMessage)

    DisposableEffect(hasPermission) {
        val sm = context.getSystemService(SensorManager::class.java)
        val sensor = sm?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: sm?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
        var lastAzimuth = 0f
        var lastCaptureAzimuth = 0f
        var hasLast = false
        var totalTurn = 0f
        var lastCaptureTime = 0L
        val r = FloatArray(9)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                try {
                    SensorManager.getRotationMatrixFromVector(r, event.values)
                } catch (_: Throwable) {
                    return
                }
                val az = Math.toDegrees(kotlin.math.atan2(r[1].toDouble(), r[4].toDouble())).toFloat()
                val forwardZ = (-r[8]).coerceIn(-1f, 1f)
                elevationCb(Math.toDegrees(kotlin.math.asin(forwardZ.toDouble())).toFloat())
                if (!hasLast) {
                    lastAzimuth = az
                    lastCaptureAzimuth = az
                    hasLast = true
                    return
                }
                var d = az - lastAzimuth
                if (d > 180f) d -= 360f
                if (d < -180f) d += 360f
                if (abs(d) < 30f) {
                    totalTurn += abs(d)
                    angleCb(totalTurn.toInt())
                }
                lastAzimuth = az
                if (!auto || count >= 40 || isBusy) return
                var turn = az - lastCaptureAzimuth
                if (turn > 180f) turn -= 360f
                if (turn < -180f) turn += 360f
                if (abs(turn) < 9f) return
                if (SystemClock.elapsedRealtime() - lastCaptureTime < 1200L) return
                if (CaptureAnalyzer.hintFor(cov) == DistanceHint.GOOD) {
                    lastCaptureAzimuth = az
                    lastCaptureTime = SystemClock.elapsedRealtime()
                    captureCb()
                } else {
                    messageCb(if (cov < 0.14f) "Move closer" else "Move back a little", true)
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        if (sensor != null) {
            sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        }
        onDispose { sm?.unregisterListener(listener) }
    }
}
