package com.folio.pdf

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.*
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.math.min

class MainActivity : Activity() {
    private data class PdfPage(val bitmap: Bitmap, var ocrText: String = "")
    private val pages = mutableListOf<PdfPage>()
    private lateinit var pageInfo: TextView
    private lateinit var preview: ImageView
    private lateinit var status: TextView
    private var current = 0

    private val photoPicker = registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isNullOrEmpty()) return@registerForActivityResult
        AlertDialog.Builder(this)
            .setTitle("Convert photos to PDF?")
            .setMessage("Keep each original photo as a PDF page and recognize its text with OCR?")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Convert") { _, _ -> importPhotos(uris) }
            .show()
    }
    private val pdfPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) openPdf(uri)
    }
    private val savePicker = registerForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) exportPdf(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(22, 28, 22, 18)
            setBackgroundColor(Color.rgb(9, 11, 18))
        }
        val title = TextView(this).apply {
            text = "FOLIO PDF"
            textSize = 26f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
        }
        val subtitle = TextView(this).apply {
            text = "Your documents. Your workspace."
            textSize = 13f; setTextColor(Color.LTGRAY)
        }
        root.addView(title); root.addView(subtitle)
        root.addView(space(18))
        root.addView(actionButton("＋  Photos → PDF") { photoPicker.launch("image/*") })
        root.addView(actionButton("▤  Open existing PDF") { pdfPicker.launch(arrayOf("application/pdf")) })
        root.addView(space(12))
        preview = ImageView(this).apply {
            background = rounded(Color.rgb(24, 28, 40), 18)
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
            minimumHeight = 300
            setPadding(8, 8, 8, 8)
        }
        root.addView(preview, LinearLayout.LayoutParams(-1, 0, 1f))
        pageInfo = TextView(this).apply {
            text = "No document open"
            setTextColor(Color.LTGRAY); gravity = Gravity.CENTER; setPadding(0, 10, 0, 10)
        }
        root.addView(pageInfo)
        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row1.addView(smallButton("‹ Prev") { if (current > 0) { current--; refresh() } }, weight())
        row1.addView(smallButton("Next ›") { if (current < pages.lastIndex) { current++; refresh() } }, weight())
        row1.addView(smallButton("＋ Page") { addBlankPage() }, weight())
        root.addView(row1)
        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row2.addView(smallButton("Add text") { addText() }, weight())
        row2.addView(smallButton("Delete") { deletePage() }, weight())
        row2.addView(smallButton("Move ↑") { movePageUp() }, weight())
        root.addView(row2)
        root.addView(actionButton("Export PDF") { if (pages.isNotEmpty()) savePicker.launch("Folio_document.pdf") else toast("Open or create a document first") })
        status = TextView(this).apply { text = "Files stay on your device."; textSize = 11f; setTextColor(Color.GRAY); gravity = Gravity.CENTER; setPadding(0, 8, 0, 0) }
        root.addView(status)
        setContentView(root)
    }

    private fun space(h: Int) = View(this).apply { layoutParams = LinearLayout.LayoutParams(1, h) }
    private fun weight() = LinearLayout.LayoutParams(0, 48, 1f).apply { setMargins(3, 3, 3, 3) }
    private fun rounded(color: Int, radius: Int) = android.graphics.drawable.GradientDrawable().apply { setColor(color); cornerRadius = radius.toFloat() }
    private fun actionButton(label: String, click: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; textSize = 15f; setTextColor(Color.WHITE)
        background = rounded(Color.rgb(92, 70, 180), 14); setOnClickListener { click() }
        layoutParams = LinearLayout.LayoutParams(-1, 52).apply { setMargins(0, 5, 0, 5) }
    }
    private fun smallButton(label: String, click: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; textSize = 12f; setTextColor(Color.WHITE)
        background = rounded(Color.rgb(34, 39, 55), 12); setOnClickListener { click() }
    }

    private fun importPhotos(uris: List<Uri>) {
        pages.clear(); current = 0
        status.text = "Importing photos and recognizing text…"
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        var completed = 0
        fun finishOne() {
            completed++
            if (completed == uris.size) {
                status.text = "Import complete. OCR text recognized where possible."
                recognizer.close()
                refresh()
            }
        }
        uris.forEach { uri ->
            try {
                val bitmap = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                if (bitmap == null) { finishOne(); return@forEach }
                val page = PdfPage(bitmap)
                pages.add(page)
                recognizer.process(InputImage.fromBitmap(bitmap, 0))
                    .addOnSuccessListener { result -> page.ocrText = result.text; finishOne() }
                    .addOnFailureListener { finishOne() }
            } catch (_: Exception) { finishOne() }
        }
        refresh()
    }

    private fun openPdf(uri: Uri) {
        try {
            val pfd = contentResolver.openFileDescriptor(uri, "r") ?: return
            val renderer = PdfRenderer(pfd)
            pages.clear()
            for (i in 0 until renderer.pageCount) {
                val page = renderer.openPage(i)
                val scale = min(1200f / page.width, 1600f / page.height).coerceAtMost(2f)
                val bitmap = Bitmap.createBitmap((page.width * scale).toInt().coerceAtLeast(1), (page.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                pages.add(PdfPage(bitmap))
                page.close()
            }
            renderer.close(); pfd.close()
            current = 0; status.text = "PDF opened. Editing is page-based; export creates a flattened copy."
            refresh()
        } catch (e: Exception) { toast("Could not open this PDF: ${e.message}") }
    }

    private fun addBlankPage() {
        val bmp = Bitmap.createBitmap(1240, 1754, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        pages.add((current + 1).coerceAtMost(pages.size), PdfPage(bmp))
        current = (current + 1).coerceAtMost(pages.lastIndex); refresh()
    }
    private fun deletePage() {
        if (pages.isEmpty()) return
        pages.removeAt(current)
        current = current.coerceAtMost(pages.lastIndex); refresh()
    }
    private fun movePageUp() {
        if (current <= 0) return
        val p = pages.removeAt(current); pages.add(current - 1, p); current--; refresh()
    }
    private fun addText() {
        if (pages.isEmpty()) { toast("Open a PDF first"); return }
        val input = EditText(this).apply { hint = "Enter text to place on this page" }
        AlertDialog.Builder(this).setTitle("Add text to page").setView(input)
            .setNegativeButton("Cancel", null).setPositiveButton("Add") { _, _ ->
                val text = input.text.toString()
                if (text.isNotBlank()) {
                    val bitmap = pages[current].bitmap.copy(Bitmap.Config.ARGB_8888, true)
                    Canvas(bitmap).drawText(text, 70f, 120f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.BLACK; textSize = 42f; typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
                    })
                    pages[current] = pages[current].copy(bitmap = bitmap)
                    refresh()
                }
            }.show()
    }

    private fun refresh() {
        if (pages.isEmpty()) {
            preview.setImageDrawable(null); pageInfo.text = "No document open"; return
        }
        current = current.coerceIn(0, pages.lastIndex)
        preview.setImageBitmap(pages[current].bitmap)
        pageInfo.text = "Page ${current + 1} of ${pages.size}"
    }

    private fun exportPdf(uri: Uri) {
        try {
            val doc = PdfDocument()
            pages.forEachIndexed { index, p ->
                val pageInfo = PdfDocument.PageInfo.Builder(595, 842, index + 1).create()
                val page = doc.startPage(pageInfo)
                page.canvas.drawColor(Color.WHITE)
                page.canvas.drawBitmap(p.bitmap, null, Rect(0, 0, 595, 842), Paint(Paint.FILTER_BITMAP_FLAG))
                doc.finishPage(page)
            }
            contentResolver.openOutputStream(uri)?.use { doc.writeTo(it) }
            doc.close()
            status.text = "PDF exported successfully."
            toast("PDF saved")
        } catch (e: Exception) { toast("Export failed: ${e.message}") }
    }
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
}
