package com.photo3d.app.depth

import android.content.Context
import kotlin.concurrent.thread

/**
 * One depth engine for the whole app. It loads the model once, in the background,
 * while the splash screen is up.
 */
object DepthEngine {

    @Volatile
    var ready: Boolean = false
        private set

    private var engine: DepthEstimator? = null

    @Synchronized
    fun of(context: Context): DepthEstimator {
        engine?.let { return it }
        return DepthEstimator(context.applicationContext).also { engine = it }
    }

    fun warmUp(context: Context) {
        val app = context.applicationContext
        thread(name = "depth-warmup", isDaemon = true) {
            try {
                of(app).warmUp()
            } catch (_: Throwable) {
                // The fast depth mode takes over if the model cannot start.
            } finally {
                ready = true
            }
        }
    }
}
