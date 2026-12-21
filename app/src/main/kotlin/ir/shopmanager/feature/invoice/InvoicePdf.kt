package ir.shopmanager.feature.invoice

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.core.content.res.ResourcesCompat
import ir.shopmanager.R
import ir.shopmanager.core.common.JalaliDate
import ir.shopmanager.core.common.formatMoney
import ir.shopmanager.core.common.toPersianDigits
import ir.shopmanager.core.model.OrderDetail
import ir.shopmanager.core.model.OrderLine
import kotlinx.datetime.Instant
import java.io.File
import java.io.FileOutputStream

/**
 * Minimal A4 invoice PDF (595x842 pt at 72dpi) drawn with the platform PDF canvas.
 *
 * Persian text is drawn as complete logical strings and left to the platform text
 * pipeline (Minikin/HarfBuzz) for shaping and bidi reordering; [Canvas.drawText] on
 * Android 8+ handles Arabic script. Vazirmatn is used when its resource is available,
 * otherwise the default typeface. The layout is RTL: first column on the right.
 */
object InvoicePdf {

    const val PAGE_WIDTH = 595
    const val PAGE_HEIGHT = 842
    private const val MARGIN = 40f
    private const val FOOTER_SPACE = 70f

    /** Writes the invoice to [dir]/invoice-<orderId>.pdf and returns the file. */
    fun write(
        context: Context,
        order: OrderDetail,
        storeName: String,
        currency: String,
        dir: File = File(context.cacheDir, "invoices"),
    ): File {
        dir.mkdirs()
        val file = File(dir, "invoice-${order.id}.pdf")
        val typeface = vazirmatn(context)
        val orderCurrency = order.currency.ifBlank { currency.ifBlank { "IRT" } }
        val document = PdfDocument()
        var page: PdfDocument.Page? = null
        var pageNumber = 1
        var y = 0f

        fun startPage() {
            page = document.startPage(PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber++).create())
            y = MARGIN
        }

        fun finishPage() {
            page?.let { document.finishPage(it); page = null }
        }

        try {
            startPage()
            y = drawHeader(page!!.canvas, order, storeName, typeface)
            y = drawTableHeader(page!!.canvas, y, typeface)
            for (line in order.lines) {
                if (y > PAGE_HEIGHT - MARGIN - FOOTER_SPACE) {
                    finishPage()
                    startPage()
                    y = drawTableHeader(page!!.canvas, MARGIN, typeface)
                }
                y = drawLine(page!!.canvas, line, orderCurrency, y, typeface)
            }
            drawTotal(page!!.canvas, order, orderCurrency, y, typeface)
            drawFooter(page!!.canvas, typeface)
            finishPage()
            FileOutputStream(file).use { document.writeTo(it) }
        } finally {
            finishPage()
            document.close()
        }
        return file
    }

    /** Vazirmatn from res/font when present; the default typeface is the fallback. */
    fun vazirmatn(context: Context): Typeface =
        runCatching { ResourcesCompat.getFont(context, R.font.vazirmatn_regular) }
            .getOrNull() ?: Typeface.DEFAULT

    private fun paint(typeface: Typeface, size: Float, bold: Boolean = false, color: Int = Color.BLACK): Paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.typeface = if (bold) Typeface.create(typeface, Typeface.BOLD) else typeface
            textSize = size
            this.color = color
        }

    private fun drawHeader(canvas: Canvas, order: OrderDetail, storeName: String, typeface: Typeface): Float {
        val title = paint(typeface, 22f, bold = true)
        val heading = paint(typeface, 13f, bold = true)
        val body = paint(typeface, 11f)
        val muted = paint(typeface, 10f, color = Color.DKGRAY)

        var y = MARGIN + 20f
        drawRight(canvas, "فاکتور فروش", title, y)
        if (storeName.isNotBlank()) drawRight(canvas, storeName, heading, y + 22f)
        y += 40f
        canvas.drawLine(MARGIN, y, PAGE_WIDTH - MARGIN, y, rulePaint())
        y += 22f
        drawRight(canvas, "شماره سفارش: ${toPersianDigitsText(order.number)}", body, y)
        drawLeft(canvas, "تاریخ: ${jalaliDateText(order.dateCreated)}", body, y)
        y += 18f
        drawRight(canvas, "شناسه سفارش: ${order.id.toPersianDigits()}", muted, y)
        drawLeft(canvas, "وضعیت: ${orderStatusLabelFa(order.status)}", muted, y)
        return y + 26f
    }

    private fun drawTableHeader(canvas: Canvas, y: Float, typeface: Typeface): Float {
        val heading = paint(typeface, 12f, bold = true)
        canvas.drawRect(MARGIN, y - 13f, PAGE_WIDTH - MARGIN, y + 6f, Paint().apply { color = Color.rgb(238, 238, 238) })
        drawRight(canvas, "شرح کالا", heading, y)
        drawCentered(canvas, "تعداد", heading, y)
        drawLeft(canvas, "مبلغ", heading, y)
        return y + 20f
    }

    private fun drawLine(canvas: Canvas, line: OrderLine, currency: String, y: Float, typeface: Typeface): Float {
        val body = paint(typeface, 11f)
        val nameWidth = PAGE_WIDTH / 2f
        drawRight(canvas, fit(line.name, body, nameWidth), body, y, nameWidth)
        drawCentered(canvas, line.quantity.toPersianDigits(), body, y)
        drawLeft(canvas, formatMoney(line.total, currency), body, y)
        canvas.drawLine(MARGIN, y + 5f, PAGE_WIDTH - MARGIN, y + 5f, rulePaint())
        return y + 19f
    }

    private fun drawTotal(canvas: Canvas, order: OrderDetail, currency: String, y: Float, typeface: Typeface) {
        val total = paint(typeface, 13f, bold = true)
        drawLeft(canvas, "جمع کل: ${formatMoney(order.total, currency)}", total, y + 22f)
    }

    private fun drawFooter(canvas: Canvas, typeface: Typeface) {
        val muted = paint(typeface, 10f, color = Color.DKGRAY)
        val y = PAGE_HEIGHT - MARGIN
        canvas.drawLine(MARGIN, y - 20f, PAGE_WIDTH - MARGIN, y - 20f, rulePaint())
        drawCentered(canvas, "این فاکتور توسط اپلیکیشن مدیر فروشگاه صادر شده است.", muted, y)
    }

    private fun rulePaint(): Paint = Paint().apply { color = Color.LTGRAY; strokeWidth = 1f }

    private fun drawRight(canvas: Canvas, text: String, paint: Paint, y: Float, maxWidth: Float? = null) {
        val value = if (maxWidth == null) text else fit(text, paint, maxWidth)
        canvas.drawText(value, PAGE_WIDTH - MARGIN - paint.measureText(value), y, paint)
    }

    private fun drawLeft(canvas: Canvas, text: String, paint: Paint, y: Float) {
        canvas.drawText(text, MARGIN, y, paint)
    }

    private fun drawCentered(canvas: Canvas, text: String, paint: Paint, y: Float) {
        canvas.drawText(text, (PAGE_WIDTH - paint.measureText(text)) / 2f, y, paint)
    }

    /** Truncates with an ellipsis so long product names never overlap the next column. */
    private fun fit(text: String, paint: Paint, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        var end = text.length - 1
        while (end > 0 && paint.measureText(text.substring(0, end) + "…") > maxWidth) end--
        return text.substring(0, end).trimEnd() + "…"
    }
}

/** Persian label for a WooCommerce order status. */
internal fun orderStatusLabelFa(status: String): String = when (status.lowercase()) {
    "pending" -> "در انتظار پرداخت"
    "processing" -> "در حال آماده‌سازی"
    "on-hold" -> "معلق"
    "completed" -> "تکمیل‌شده"
    "cancelled" -> "لغو‌شده"
    "refunded" -> "مسترد‌شده"
    "failed" -> "ناموفق"
    "checkout-draft" -> "پیش‌نویس"
    else -> status.ifBlank { "نامشخص" }
}

/**
 * Renders a WooCommerce date as a Jalali date with Persian digits.
 * WooCommerce sometimes omits the timezone offset, which is then treated as UTC.
 */
internal fun jalaliDateText(raw: String): String {
    if (raw.isBlank()) return "—"
    val trimmed = raw.trim()
    val normalized = when {
        trimmed.length == 10 -> "${trimmed}T00:00:00Z"
        trimmed.endsWith("Z") || Regex("[+-]\\d{2}:?\\d{2}$").containsMatchIn(trimmed) -> trimmed
        else -> "${trimmed}Z"
    }
    val instant = runCatching { Instant.parse(normalized) }.getOrNull() ?: return raw
    val date = JalaliDate.fromInstant(instant)
    return toPersianDigitsText("${date.year}/${date.month}/${date.day}")
}

/** Digits to Persian ones; [Long.toPersianDigits] also groups thousands, which is wrong for order numbers. */
internal fun toPersianDigitsText(text: String): String =
    text.map { c -> if (c in '0'..'9') '۰' + (c - '0') else c }.joinToString("")
