package com.cleo.cleos.data

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import kotlin.math.roundToInt

/** Render only selected pages, one at a time. The caller owns the resulting unsent files. */
internal suspend fun ImageStore.renderPdfPages(file: File, numbers: List<Int>, output: MutableList<MessageImage>) {
    if (numbers.isEmpty()) return
    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
        PdfRenderer(fd).use { renderer ->
            for (number in numbers) {
                currentCoroutineContext().ensureActive()
                renderer.openPage(number - 1).use { page ->
                    val scale = 1800f / maxOf(page.width, page.height).coerceAtLeast(1)
                    val w = (page.width * scale).roundToInt().coerceIn(1, 1800)
                    val h = (page.height * scale).roundToInt().coerceIn(1, 1800)
                    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    try {
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bitmap.setHasAlpha(false)
                        output += MessageImage(save(bitmap, "chat-pdf-"), w, h, pdfPage = number)
                    } finally { bitmap.recycle() }
                }
            }
        }
    }
}
