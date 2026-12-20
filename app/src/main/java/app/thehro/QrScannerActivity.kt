package app.thehro

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Button
import android.view.Gravity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.content.res.ColorStateList
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import app.thehro.core.Upi
import java.util.concurrent.Executors

class QrScannerActivity : ComponentActivity() {
    override fun attachBaseContext(base: android.content.Context) = super.attachBaseContext(Lang.wrap(base))
    private val executor = Executors.newSingleThreadExecutor()
    @Volatile private var resultHandled = false
    private var scanStatusView: TextView? = null
    private var rebindCamera: (() -> Unit)? = null
    private val imagePicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) rebindCamera?.invoke()
        if (uri == null || resultHandled) return@registerForActivityResult
        runCatching { InputImage.fromFilePath(this, uri) }
            .onSuccess { selectedImage ->
                BarcodeScanning.getClient().process(selectedImage)
                    .addOnSuccessListener { codes ->
                        val validRaw = codes.mapNotNull { it.rawValue }.firstOrNull { raw ->
                            app.thehro.data.WebLink.isLink(raw) || runCatching { Upi.parse(android.net.Uri.parse(raw)) }.getOrNull() != null
                        }
                        val raw = validRaw
                        if (raw != null) {
                            resultHandled = true
                            setResult(Activity.RESULT_OK, intent.apply { data = android.net.Uri.parse(raw); putExtra("from_image", true) })
                            finish()
                        } else {
                            // Same plain warning as the camera: a website QR is how fake payment pages are reached.
                            val web = codes.any { it.rawValue?.startsWith("http", ignoreCase = true) == true }
                            scanStatusView?.text = getString(when { codes.any { isAutoPay(it.rawValue) } -> R.string.qr_autopay; web -> R.string.qr_web_link; else -> R.string.qr_none_in_image })
                            rebindCamera?.invoke()
                        }
                    }
                    .addOnFailureListener {
                        scanStatusView?.text = getString(R.string.qr_unreadable)
                        rebindCamera?.invoke()
                    }
            }
            .onFailure {
                Toast.makeText(this, getString(R.string.qr_open_failed), Toast.LENGTH_LONG).show()
                rebindCamera?.invoke()
            }
    }

    // A UPI AutoPay mandate or collect QR lets the other side take money again and again; a shop never needs one.
    private fun isAutoPay(raw: String?) = raw != null && Regex("^upi://(?:mandate|collect)\\b", RegexOption.IGNORE_CASE).containsMatchIn(raw.trim())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), 7)
        } else startCamera()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (requestCode == 7 && results.firstOrNull() == PackageManager.PERMISSION_GRANTED) startCamera()
        else { Toast.makeText(this, getString(R.string.qr_camera_needed), Toast.LENGTH_LONG).show(); finish() }
    }

    private fun startCamera() {
        val previewView = PreviewView(this)
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            val provider = providerFuture.get()
            val root = FrameLayout(this)
            root.setBackgroundColor(Color.BLACK)
            root.addView(previewView, FrameLayout.LayoutParams(-1, -1))
            val dp = resources.displayMetrics.density
            val navy = Color.rgb(20, 33, 61)
            val pill = { color: Int -> GradientDrawable().apply { setColor(color); cornerRadius = 28 * dp } }
            root.addView(ScanOverlay(this), FrameLayout.LayoutParams(-1, -1))
            val top = android.widget.LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding((16 * dp).toInt(), (40 * dp).toInt(), (16 * dp).toInt(), 0)
            }
            val roundButton = { label: String, desc: String -> TextView(this).apply {
                text = label; contentDescription = desc; setTextColor(Color.WHITE); textSize = 20f; gravity = Gravity.CENTER
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x66000000) }
                layoutParams = android.widget.LinearLayout.LayoutParams((48 * dp).toInt(), (48 * dp).toInt())
            } }
            val close = roundButton("✕", getString(R.string.qr_close)).apply { setOnClickListener { finish() } }
            val title = TextView(this).apply {
                text = getString(R.string.qr_title); setTextColor(Color.WHITE); textSize = 19f; gravity = Gravity.CENTER
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                layoutParams = android.widget.LinearLayout.LayoutParams(0, -2, 1f)
            }
            val torch = android.widget.ImageView(this).apply {
                setImageResource(R.drawable.ic_torch); setColorFilter(Color.WHITE); contentDescription = getString(R.string.qr_torch_on)
                val pad = (12 * dp).toInt(); setPadding(pad, pad, pad, pad)
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x66000000) }
                layoutParams = android.widget.LinearLayout.LayoutParams((48 * dp).toInt(), (48 * dp).toInt())
            }
            top.addView(close); top.addView(title); top.addView(torch)
            root.addView(top, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
            val bottom = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding((24 * dp).toInt(), 0, (24 * dp).toInt(), (40 * dp).toInt())
            }
            val scanStatus = TextView(this).apply {
                text = getString(R.string.qr_point)
                setTextColor(Color.WHITE); textSize = 15f; gravity = Gravity.CENTER
                setPadding((18 * dp).toInt(), (12 * dp).toInt(), (18 * dp).toInt(), (12 * dp).toInt())
                background = GradientDrawable().apply { setColor(0x99000000.toInt()); cornerRadius = 16 * dp }
            }
            scanStatusView = scanStatus
            val importImage = TextView(this).apply {
                text = getString(R.string.qr_gallery); setTextColor(navy); textSize = 16f; gravity = Gravity.CENTER
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                background = pill(Color.WHITE)
                setPadding((28 * dp).toInt(), (16 * dp).toInt(), (28 * dp).toInt(), (16 * dp).toInt())
                // The photo picker only half-covers the scanner, so the camera would keep running behind it.
                setOnClickListener { provider.unbindAll(); imagePicker.launch("image/*") }
            }
            bottom.addView(scanStatus)
            bottom.addView(importImage, android.widget.LinearLayout.LayoutParams(-2, -2).apply { topMargin = (16 * dp).toInt() })
            bottom.addView(TextView(this).apply {
                text = getString(R.string.qr_also_signin); setTextColor(0xB3FFFFFF.toInt()); textSize = 12f; gravity = Gravity.CENTER
                setPadding(0, (10 * dp).toInt(), 0, 0)
            })
            root.addView(bottom, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
            // Edge to edge on Android 15: keep the close/torch row and the gallery button clear of the status and navigation bars.
            androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
                val bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
                top.setPadding(top.paddingLeft, (16 * dp).toInt() + bars.top, top.paddingRight, 0)
                bottom.setPadding(bottom.paddingLeft, 0, bottom.paddingRight, (24 * dp).toInt() + bars.bottom)
                insets
            }
            setContentView(root)
            val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
            val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
            val scanner = BarcodeScanning.getClient()
            analysis.setAnalyzer(executor) { proxy ->
                val image = proxy.image
                if (image == null) { proxy.close(); return@setAnalyzer }
                scanner.process(InputImage.fromMediaImage(image, proxy.imageInfo.rotationDegrees))
                    .addOnSuccessListener { codes ->
                        val raw = codes.mapNotNull { it.rawValue }.firstOrNull { value ->
                            app.thehro.data.WebLink.isLink(value) || runCatching { Upi.parse(android.net.Uri.parse(value)) }.getOrNull() != null
                        }
                        if (raw != null && !resultHandled) {
                            resultHandled = true
                            val uri = android.net.Uri.parse(raw)
                            setResult(Activity.RESULT_OK, intent.apply { data = uri }); finish()
                        } else if (codes.any { it.rawValue != null } && !resultHandled) {
                            // A QR that opens a website is how fake payment pages are reached: say so plainly.
                            val web = codes.any { it.rawValue?.startsWith("http", ignoreCase = true) == true }
                            runOnUiThread { scanStatus.text = getString(when { codes.any { isAutoPay(it.rawValue) } -> R.string.qr_autopay; web -> R.string.qr_web_link; else -> R.string.qr_not_upi }) }
                        }
                    }
                    .addOnCompleteListener { proxy.close() }
            }
            var torchOn = false
            var camera: androidx.camera.core.Camera? = null
            torch.setOnClickListener {
                torchOn = !torchOn; camera?.cameraControl?.enableTorch(torchOn)
                torch.contentDescription = getString(if (torchOn) R.string.qr_torch_off else R.string.qr_torch_on)
                (torch.background as GradientDrawable).setColor(if (torchOn) Color.rgb(242, 169, 0) else 0x66000000)
            }
            rebindCamera = {
                provider.unbindAll(); torchOn = false; (torch.background as GradientDrawable).setColor(0x66000000)
                camera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                torch.visibility = if (camera?.cameraInfo?.hasFlashUnit() == true) android.view.View.VISIBLE else android.view.View.INVISIBLE
            }
            rebindCamera?.invoke()
        }, ContextCompat.getMainExecutor(this))
    }

    override fun onDestroy() { executor.shutdown(); super.onDestroy() }
}

/** Dims everything but a rounded square window, with gold corner brackets and a moving scan line. */
private class ScanOverlay(context: android.content.Context) : android.view.View(context) {
    private val dp = resources.displayMetrics.density
    private val scrim = android.graphics.Paint().apply { color = 0x8C000000.toInt() }
    private val clear = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR) }
    private val corner = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(242, 169, 0); style = android.graphics.Paint.Style.STROKE; strokeWidth = 5 * dp; strokeCap = android.graphics.Paint.Cap.ROUND
    }
    private val line = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0xCCF2A900.toInt(); strokeWidth = 2 * dp }
    private val box = android.graphics.RectF()
    private val start = System.currentTimeMillis()
    init { setLayerType(LAYER_TYPE_HARDWARE, null) }

    override fun onDraw(canvas: android.graphics.Canvas) {
        val side = minOf(width, height) * .68f
        box.set((width - side) / 2, (height - side) / 2 - 24 * dp, (width + side) / 2, (height + side) / 2 - 24 * dp)
        val r = 24 * dp
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrim)
        canvas.drawRoundRect(box, r, r, clear)
        val len = 36 * dp
        with(box) {
            canvas.drawLine(left, top + len, left, top + r, corner); canvas.drawLine(left + r, top, left + len, top, corner)
            canvas.drawArc(left, top, left + 2 * r, top + 2 * r, 180f, 90f, false, corner)
            canvas.drawLine(right, top + len, right, top + r, corner); canvas.drawLine(right - r, top, right - len, top, corner)
            canvas.drawArc(right - 2 * r, top, right, top + 2 * r, 270f, 90f, false, corner)
            canvas.drawLine(left, bottom - len, left, bottom - r, corner); canvas.drawLine(left + r, bottom, left + len, bottom, corner)
            canvas.drawArc(left, bottom - 2 * r, left + 2 * r, bottom, 90f, 90f, false, corner)
            canvas.drawLine(right, bottom - len, right, bottom - r, corner); canvas.drawLine(right - r, bottom, right - len, bottom, corner)
            canvas.drawArc(right - 2 * r, bottom - 2 * r, right, bottom, 0f, 90f, false, corner)
        }
        // Respect "remove animations": a still line in the middle.
        val still = android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        val t = if (still) .5f else ((System.currentTimeMillis() - start) % 2400) / 2400f
        val y = box.top + r + (box.height() - 2 * r) * (if (t < .5f) t * 2 else 2 - t * 2)
        canvas.drawLine(box.left + 18 * dp, y, box.right - 18 * dp, y, line)
        if (!still) postInvalidateOnAnimation()
    }
}
