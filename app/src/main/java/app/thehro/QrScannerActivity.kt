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
                            scanStatusView?.text = "No UPI payment QR or sign-in code in that image. Nothing was opened; choose another image or scan with the camera."
                            rebindCamera?.invoke()
                        }
                    }
                    .addOnFailureListener {
                        scanStatusView?.text = "Couldn’t read that image. Try another QR image or use the camera."
                        rebindCamera?.invoke()
                    }
            }
            .onFailure {
                Toast.makeText(this, "Couldn’t open that image.", Toast.LENGTH_LONG).show()
                rebindCamera?.invoke()
            }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), 7)
        } else startCamera()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (requestCode == 7 && results.firstOrNull() == PackageManager.PERMISSION_GRANTED) startCamera()
        else { Toast.makeText(this, "Camera permission is needed to scan a UPI QR", Toast.LENGTH_LONG).show(); finish() }
    }

    private fun startCamera() {
        val previewView = PreviewView(this)
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            val provider = providerFuture.get()
            val root = FrameLayout(this)
            root.setBackgroundColor(Color.BLACK)
            root.addView(previewView, FrameLayout.LayoutParams(-1, -1))
            val instruction = TextView(this).apply {
                text = "Center the QR code inside the camera view"
                setTextColor(Color.WHITE)
                textSize = 16f
                setPadding(36, 28, 36, 28)
                setBackgroundColor(0xCC1B2A4A.toInt())
                gravity = Gravity.CENTER
            }
            root.addView(instruction, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
            val scanStatus = TextView(this).apply {
                text = "Scan a UPI payment QR, or the sign-in code on your computer."
                setTextColor(Color.WHITE)
                textSize = 14f
                setPadding(28, 18, 28, 18)
                setBackgroundColor(0xCC1B2A4A.toInt())
                gravity = Gravity.CENTER
            }
            scanStatusView = scanStatus
            root.addView(scanStatus, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { bottomMargin = (92 * resources.displayMetrics.density).toInt() })
            val reticle = TextView(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    setColor(Color.TRANSPARENT)
                    setStroke((3 * resources.displayMetrics.density).toInt(), Color.rgb(242, 169, 0))
                    cornerRadius = 22 * resources.displayMetrics.density
                }
                contentDescription = "QR aiming frame"
            }
            val reticleSize = (264 * resources.displayMetrics.density).toInt()
            root.addView(reticle, FrameLayout.LayoutParams(reticleSize, reticleSize, Gravity.CENTER))
            val importImage = Button(this).apply {
                text = "Choose QR image"
                isAllCaps = false
                textSize = 15f
                setTextColor(Color.WHITE)
                backgroundTintList = ColorStateList.valueOf(Color.rgb(36, 55, 94))
                // The photo picker only half-covers the scanner, so the camera would keep running behind it.
                setOnClickListener { provider.unbindAll(); imagePicker.launch("image/*") }
            }
            root.addView(importImage, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = (92 * resources.displayMetrics.density).toInt() })
            val close = Button(this).apply {
                text = "Close scanner"
                isAllCaps = false
                textSize = 16f
                setTextColor(Color.WHITE)
                backgroundTintList = ColorStateList.valueOf(Color.rgb(27, 42, 74))
                setOnClickListener { finish() }
            }
            root.addView(close, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = 36 })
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
                            runOnUiThread { scanStatus.text = "Not a UPI payment QR. Nothing was opened. Try another code or close the scanner." }
                        }
                    }
                    .addOnCompleteListener { proxy.close() }
            }
            rebindCamera = { provider.unbindAll(); provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis) }
            rebindCamera?.invoke()
        }, ContextCompat.getMainExecutor(this))
    }

    override fun onDestroy() { executor.shutdown(); super.onDestroy() }
}
