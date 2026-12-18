package com.photo3d.app.render

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLSurfaceView
import android.view.MotionEvent
import com.photo3d.app.mesh.Mesh
import com.photo3d.app.sculpt.SculptTool

class GlViewer(context: Context) : GLSurfaceView(context) {

    private val scene = SceneRenderer()
    private val density = resources.displayMetrics.density

    init {
        setEGLContextClientVersion(3)
        preserveEGLContextOnPause = true
        setEGLConfigChooser(8, 8, 8, 8, 24, 0)
        setRenderer(scene)
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    fun setMesh(mesh: Mesh?) {
        queueEvent { scene.setMesh(mesh, false) }
    }

    /** Replace the preview mesh but keep the current sculpt undo history (casting toggles). */
    fun setPreviewMesh(mesh: Mesh?) {
        queueEvent { scene.setMesh(mesh, true) }
    }

    fun clearMesh() {
        queueEvent { scene.setMesh(null, false) }
    }

    fun setMaterial(material: MaterialPreset) {
        scene.material = material
    }

    /** 0 stops the turntable. 0.55 is a calm turn. */
    fun setTurntable(speed: Float) {
        scene.spin = speed
    }

    fun setTool(tool: SculptTool, radiusDp: Float, strength: Float, invert: Boolean) {
        scene.tool = tool
        scene.brushRadiusPx = radiusDp * density
        scene.strength = strength
        scene.invert = invert
    }

    fun resetView() {
        scene.resetView()
    }

    fun undo() {
        queueEvent { scene.undo() }
    }

    fun resetSculpt() {
        queueEvent { scene.resetSculpt() }
    }

    fun capture(callback: (Bitmap) -> Unit) {
        queueEvent { scene.requestCapture(callback) }
    }

    /** Orthographic white-background view: 0 = front, 1 = side, 2 = top. */
    fun captureOrtho(view: Int, callback: (Bitmap) -> Unit) {
        queueEvent { scene.requestOrtho(view, callback) }
    }

    /** Draw the mesh edges as a gold wireframe over the surface. */
    fun setWireframe(on: Boolean) {
        scene.wireframe = on
    }

    /**
     * Measure mode: a single tap on the model reports the hit point in mesh
     * local coordinates. Two taps give the distance between them.
     */
    fun setMeasureMode(enabled: Boolean, hit: (FloatArray) -> Unit) {
        scene.measureMode = enabled
        scene.onMeasure = if (enabled) hit else null
    }

    private var lastX = 0f
    private var lastY = 0f
    private var lastSpan = 0f
    private var sculpting = false
    private var lastSculptX = 0f
    private var lastSculptY = 0f
    private var downX = 0f
    private var downY = 0f
    private var moved = false

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = event.x
                lastY = event.y
                lastSpan = 0f
                downX = event.x
                downY = event.y
                moved = false
                if (scene.tool.editsMesh) {
                    sculpting = true
                    lastSculptX = event.x
                    lastSculptY = event.y
                    scene.sculptAt(event.x, event.y)
                }
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                lastSpan = span(event)
                sculpting = false
                moved = true
            }

            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount >= 2) {
                    val current = span(event)
                    if (lastSpan > 4f && current > 4f) scene.zoomBy(lastSpan / current)
                    lastSpan = current
                } else if (sculpting && scene.tool.editsMesh) {
                    val dx = event.x - lastSculptX
                    val dy = event.y - lastSculptY
                    if (dx * dx + dy * dy > 9f) {
                        lastSculptX = event.x
                        lastSculptY = event.y
                        scene.sculptAt(event.x, event.y)
                    }
                } else {
                    val dx = event.x - lastX
                    val dy = event.y - lastY
                    if (dx * dx + dy * dy > 16f) moved = true
                    scene.rotate(dx * 0.0085f, dy * 0.0085f)
                    lastX = event.x
                    lastY = event.y
                }
            }

            MotionEvent.ACTION_UP -> {
                val tapDx = event.x - downX
                val tapDy = event.y - downY
                if (scene.measureMode && !sculpting && !moved && tapDx * tapDx + tapDy * tapDy < 144f) {
                    val x = event.x
                    val y = event.y
                    queueEvent { scene.measureAt(x, y) }
                }
                lastSpan = 0f
                sculpting = false
            }

            MotionEvent.ACTION_CANCEL -> {
                lastSpan = 0f
                sculpting = false
            }
        }
        return true
    }

    private fun span(event: MotionEvent): Float {
        if (event.pointerCount < 2) return 0f
        val dx = event.getX(0) - event.getX(1)
        val dy = event.getY(0) - event.getY(1)
        return kotlin.math.sqrt(dx * dx + dy * dy)
    }
}
