// Open Source Software under the Apache License, Version 2.0
// Part of the yt-msd phone client (mkd.ytmsd.phone).
//
// The window a person holds up to a desktop's screen: the phone's own camera, and the reading of what it sees.
package mkd.ytmsd.phone

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.Image
import android.media.ImageReader
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min

/**
 * The window that reads a desktop's code.
 *
 * It is the phone's camera and nothing else: no camera framework, no picture saved, no network asked. The
 * camera is opened for one thing - to turn frames into characters - and the window is finished the moment a
 * frame has said what it was, so a camera light left burning is not something a person has to go looking for.
 *
 * The frames are read one after another rather than off a still picture because a code on a monitor is the
 * hardest thing a camera gets asked for: a screen's own pixels, a pane of glass, and a hand that never holds
 * still. Every frame is a fresh chance, and the person is told nothing until one of them pays off.
 */
class QrScannerActivity : ComponentActivity() {

    companion object {

        /** The characters the camera read - whatever they said. Only ever on a `RESULT_OK` intent. */
        const val EXTRA_TEXT = "dev.ytmsd.phone.extra.CODE_TEXT"

        /** Why there is nothing to read, in a sentence, for the person who pressed and got no code. */
        const val EXTRA_WORDS = "dev.ytmsd.phone.extra.CODE_WORDS"

        /**
         * A frame to read a code off: 640x480, which is more than enough to resolve a code drawn at a
         * desktop's own size from arm's length, and small enough that the phone can read frames at its full
         * rate. A bigger frame buys resolution the desk's distance does not need, and costs a decoder that
         * cannot keep up.
         */
        private val FRAME_SIZE = Size(640, 480)
    }

    private lateinit var frame: TextureView
    private lateinit var wordsLine: TextView

    /** The camera's own thread. The camera is not opened on the window's thread, and frames are not read on it. */
    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null
    private var reader: ImageReader? = null
    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var previewSurface: Surface? = null
    private val decoder = Executors.newSingleThreadExecutor()

    /** The camera this window opened, and whether it is on its way. Both keep a second open out of the phone. */
    private var cameraId: String? = null
    private var openingCamera = false

    /** Whether a result has been given. One code, one answer, however many frames arrive afterwards. */
    private val answered = AtomicBoolean(false)

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)

        frame = TextureView(this).apply {
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
                    fitFrame()
                    openCamera()
                }

                override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {
                    fitFrame()
                }

                override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean = true
                override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {}
            }
        }

        wordsLine = TextView(this).apply {
            text = "Hold the phone so the code on the desktop's screen is inside this window."
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(32, 32, 32, 8)
        }
        val cancel = Button(this).apply {
            text = "Cancel"
            setOnClickListener { answer(null, null) }
        }
        val below = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(wordsLine)
            addView(cancel)
        }

        val root = FrameLayout(this)
        root.addView(frame, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
        ))
        root.addView(below, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM,
        ))
        setContentView(root)
    }

    /**
     * Stand the camera up again.
     * The phone hands a stopped window back its surface, and a window that does not go back to its camera
     * after a phone call is a window showing a still picture of nothing.
     */
    override fun onStart() {
        super.onStart()
        if (frame.isAvailable) openCamera()
    }

    /** The camera goes back to the phone as soon as this window is out of sight, and stops when it is closed. */
    override fun onStop() {
        shutCamera()
        super.onStop()
    }

    override fun onDestroy() {
        shutCamera()
        decoder.shutdownNow()
        super.onDestroy()
    }

    /** Let go of everything the phone lent, in the order that lets the phone take it back. */
    private fun shutCamera() {
        openingCamera = false
        try {
            session?.close()
        } catch (_: Exception) {
        }
        session = null
        try {
            camera?.close()
        } catch (_: Exception) {
        }
        camera = null
        try {
            previewSurface?.release()
        } catch (_: Exception) {
        }
        previewSurface = null
        try {
            reader?.close()
        } catch (_: Exception) {
        }
        reader = null
        cameraThread?.quitSafely()
        cameraThread = null
        cameraHandler = null
        cameraId = null
    }

    /** The camera to read a desktop's screen with: the back-facing one, or whichever one the phone has. */
    private fun chooseCamera(manager: CameraManager): String? = try {
        val ids = manager.cameraIdList
        ids.firstOrNull { id ->
            manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) ==
                CameraCharacteristics.LENS_FACING_BACK
        } ?: ids.firstOrNull()
    } catch (_: Exception) {
        null
    }

    /** What the chosen camera said about itself, or nothing at all when the phone would not say. */
    private fun characteristics(): CameraCharacteristics? = try {
        cameraId?.let { id ->
            (getSystemService(Context.CAMERA_SERVICE) as? CameraManager)?.getCameraCharacteristics(id)
        }
    } catch (_: Exception) {
        null
    }

    /**
     * Open the phone's camera, if the phone will lend it.
     * Every way this can fail is said out loud to the window that asked, because "nothing happened" over a
     * black rectangle is the one answer a person cannot do anything about.
     */
    private fun openCamera() {
        if (answered.get() || camera != null || openingCamera || cameraThread != null) return
        val manager = getSystemService(Context.CAMERA_SERVICE) as? CameraManager
        if (manager == null) {
            answer(null, "This phone would not give the app its camera.")
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            answer(null, "This phone would not let the app use its camera. Type the code, or press Scan.")
            return
        }
        val id = chooseCamera(manager)
        if (id == null) {
            answer(null, "This phone has no camera to point at a screen. Type the code, or press Scan.")
            return
        }
        cameraId = id
        val thread = HandlerThread("yt-msd-camera").apply { start() }
        cameraThread = thread
        cameraHandler = Handler(thread.looper)
        openingCamera = true
        try {
            manager.openCamera(id, object : CameraDevice.StateCallback() {

                override fun onOpened(device: CameraDevice) {
                    openingCamera = false
                    camera = device
                    startReading(device)
                }

                override fun onDisconnected(device: CameraDevice) {
                    openingCamera = false
                    try {
                        device.close()
                    } catch (_: Exception) {
                    }
                    answer(null, "The phone took its camera back before a code could be read.")
                }

                override fun onError(device: CameraDevice, error: Int) {
                    openingCamera = false
                    try {
                        device.close()
                    } catch (_: Exception) {
                    }
                    answer(null, if (error == CameraDevice.StateCallback.ERROR_CAMERA_IN_USE)
                        "Something else on this phone is using its camera already."
                    else
                        "The phone's camera would not open (error $error).")
                }
            }, cameraHandler)
        } catch (_: SecurityException) {
            openingCamera = false
            answer(null, "This phone would not let the app use its camera. Type the code, or press Scan.")
        } catch (_: Exception) {
            openingCamera = false
            answer(null, "The phone's camera would not open.")
        }
    }

    /** Put the camera's frame to both the window and the reader, and start the frames coming. */
    private fun startReading(device: CameraDevice) {
        val texture = frame.surfaceTexture
        if (texture == null) {
            answer(null, "The phone's screen would not take the camera's picture.")
            return
        }
        val frames = ImageReader.newInstance(FRAME_SIZE.width, FRAME_SIZE.height, ImageFormat.YUV_420_888, 2)
            .apply { setOnImageAvailableListener({ frameReady(it) }, cameraHandler) }
        reader = frames
        val screen = Surface(texture)
        previewSurface = screen
        val request = try {
            device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(screen)
                addTarget(frames.surface)
                // Focus keeps chasing the desktop's screen while a hand moves, where the phone's camera has a
                // mode for that. A camera without one is left wherever it was last fixed - which is why the
                // line under the picture tells a person to move the phone rather than to wait for it.
                characteristics()?.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)?.let { modes ->
                    val wanted = when {
                        modes.contains(CameraCharacteristics.CONTROL_AF_MODE_CONTINUOUS_PICTURE) ->
                            CameraCharacteristics.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                        modes.contains(CameraCharacteristics.CONTROL_AF_MODE_AUTO) ->
                            CameraCharacteristics.CONTROL_AF_MODE_AUTO
                        else -> null
                    }
                    wanted?.let { set(CaptureRequest.CONTROL_AF_MODE, it) }
                }
            }
        } catch (_: Exception) {
            answer(null, "The phone's camera would not take a picture.")
            return
        }
        try {
            @Suppress("DEPRECATION")
            device.createCaptureSession(listOf(screen, frames.surface),
                object : CameraCaptureSession.StateCallback() {

                    override fun onConfigured(standing: CameraCaptureSession) {
                        session = standing
                        try {
                            standing.setRepeatingRequest(request.build(), null, cameraHandler)
                        } catch (_: Exception) {
                            answer(null, "The phone's camera would not keep showing its picture.")
                        }
                    }

                    override fun onConfigureFailed(standing: CameraCaptureSession) {
                        answer(null, "The phone's camera would not take the shape this window asked for.")
                    }
                }, cameraHandler)
        } catch (_: Exception) {
            answer(null, "The phone's camera would not take the shape this window asked for.")
        }
    }

    /**
     * Turn the camera's picture upright, and big enough to fill this window.
     *
     * The phone stretches the camera's frame into whatever shape the window is, which for a landscape frame in
     * an upright window means sideways and squashed. The camera says how far it turned the world itself
     * (`SENSOR_ORIENTATION`); this undoes that turn, fills the window with what is left, and crops what hangs
     * over the edges.
     *
     * None of it is needed in order to *read* a code - the reading is done off the camera's own frame, and a
     * code read sideways is the same code - so a camera that says nothing about itself is given a crooked
     * preview rather than a window that will not open.
     */
    private fun fitFrame() {
        val width = frame.width.toFloat()
        val height = frame.height.toFloat()
        if (width <= 0f || height <= 0f) return
        val turn = characteristics()?.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: return
        val turned = turn == 90 || turn == 270
        val frameWidth = if (turned) FRAME_SIZE.height.toFloat() else FRAME_SIZE.width.toFloat()
        val frameHeight = if (turned) FRAME_SIZE.width.toFloat() else FRAME_SIZE.height.toFloat()
        val cover = max(width / frameWidth, height / frameHeight)
        val shape = Matrix()
        shape.setScale(FRAME_SIZE.width / width, FRAME_SIZE.height / height) // undo the phone's own stretch
        shape.postTranslate(-FRAME_SIZE.width / 2f, -FRAME_SIZE.height / 2f) // the frame's centre to the origin
        shape.postRotate(turn.toFloat())                                     // upright
        shape.postScale(cover, cover)                                        // big enough to cover the window
        shape.postTranslate(width / 2f, height / 2f)                         // and centred in it
        frame.setTransform(shape)
    }

    /** One frame off the camera. Most hold no code at all, which is not a fault to report. */
    private fun frameReady(from: ImageReader) {
        val image = try {
            from.acquireLatestImage()
        } catch (_: Exception) {
            null
        } ?: return
        if (answered.get()) {
            try {
                image.close()
            } catch (_: Exception) {
            }
            return
        }
        try {
            decoder.submit {
                val text = readFrame(image) // reads the frame, and hands it back to the phone
                if (text != null) answer(text, null)
            }
        } catch (_: Exception) {
            // The decoder went down with the window. This frame is the last one that was still on its way.
            try {
                image.close()
            } catch (_: Exception) {
            }
        }
    }

    /** The characters on one frame of the camera, or nothing at all when the frame holds none of them. */
    private fun readFrame(image: Image): String? = try {
        val plane = image.planes[0]
        val buffer = plane.buffer
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)
        // The frame is the camera's own brightness grid - one byte to a pixel, and the phone's own length to a
        // row, which can be longer than the picture it holds.
        val row = plane.rowStride
        val grid = PlanarYUVLuminanceSource(
            bytes, row, image.height, 0, 0, min(image.width, row), image.height, false,
        )
        MultiFormatReader().decode(
            BinaryBitmap(HybridBinarizer(grid)),
            mapOf(
                DecodeHintType.TRY_HARDER to true,
                DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
            ),
        ).text
    } catch (_: Exception) {
        null // "nothing in this frame" is this function's most common answer by a wide margin.
    } finally {
        try {
            image.close()
        } catch (_: Exception) {
        }
    }

    /**
     * Hand the answer back to the window that opened this one - once, whatever else is happening.
     * A code read twice in the same second is one code, and a person who pressed Cancel is not owed a reading
     * they did not wait for.
     */
    private fun answer(text: String?, words: String?) {
        if (!answered.compareAndSet(false, true)) return
        words?.let { said -> runOnUiThread { wordsLine.text = said } }
        val data = Intent().apply {
            text?.let { putExtra(EXTRA_TEXT, it) }
            words?.let { putExtra(EXTRA_WORDS, it) }
        }
        setResult(if (text != null) RESULT_OK else RESULT_CANCELED, data)
        finish()
    }
}




