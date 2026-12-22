package ir.shopmanager.feature.chat

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ir.shopmanager.core.common.toPersianDigits
import ir.shopmanager.agent.session.StoredAttachment
import ir.shopmanager.data.local.AttachmentPolicy
import ir.shopmanager.data.local.AttachmentRef

/** Longest side of an image thumbnail shown inside a bubble. */
private const val THUMBNAIL_MAX_DP = 160

/**
 * Hint shown above the composer while an image is queued. Model metadata does not say whether
 * the selected model accepts images, so this only warns; it never claims a capability.
 */
internal const val IMAGE_VISION_HINT_FA =
    "عکس فقط به مدل‌های دارای قابلیت بینایی ارسال می‌شود؛ اگر مدل تصویر را نبیند، نام مدل را بررسی کنید."

/** True when at least one queued attachment is an image, so [IMAGE_VISION_HINT_FA] applies. */
internal fun hasImageAttachment(items: List<AttachmentRef>): Boolean = items.any { it.isImageAttachment() }

/** True when the attachment is an image and travels as binary content instead of text. */
internal fun AttachmentRef.isImageAttachment(): Boolean = kind == AttachmentRef.Kind.Image

/**
 * Unobtrusive one-line hint above the composer while an image is queued: images only reach
 * vision-capable models, and the model list does not reliably say which ones are.
 */
@Composable
fun ImageVisionHint(items: List<AttachmentRef>, modifier: Modifier = Modifier) {
    if (!hasImageAttachment(items)) return
    Text(
        text = IMAGE_VISION_HINT_FA,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp),
    )
}

/**
 * True when the attachment is readable as text. Anything that is neither text nor an image is
 * sent by name only, so binary files are never pasted into the prompt.
 */
internal fun AttachmentRef.isTextAttachment(): Boolean = kind == AttachmentRef.Kind.Text

/**
 * Rebuilds a display-only ref from the metadata persisted with a message. The kind is derived
 * from the MIME type exactly like the store does, so reopened sessions show the same chips.
 */
internal fun StoredAttachment.toAttachmentRef(): AttachmentRef = AttachmentRef(
    id = id,
    fileName = fileName,
    mimeType = mimeType,
    sizeBytes = sizeBytes,
    localPath = localPath,
    kind = AttachmentPolicy.kindOf(mimeType),
)

/**
 * Pending attachments above the composer: one small card per file with a type icon, the
 * ellipsized name, the size and a remove action. Scrolls horizontally when it overflows.
 */
@Composable
fun AttachmentChips(
    items: List<AttachmentRef>,
    onRemove: (AttachmentRef) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items.forEach { ref ->
            Card(
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Row(
                    modifier = Modifier.padding(start = 8.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = attachmentIcon(ref),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(6.dp))
                    Column(Modifier.width(120.dp)) {
                        Text(
                            text = ref.fileName,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = formatFileSize(ref.sizeBytes),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(
                        onClick = { onRemove(ref) },
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "حذف پیوست",
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Attachments of one sent user message. Images are decoded to a bounded thumbnail with
 * [BitmapFactory.decodeFile]; text files show only their icon and name.
 */
@Composable
fun AttachmentBubble(items: List<AttachmentRef>, modifier: Modifier = Modifier) {
    if (items.isEmpty()) return
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items.forEach { ref ->
            val thumbnail = if (ref.isImageAttachment()) rememberThumbnail(ref) else null
            if (thumbnail != null) {
                val ratio = thumbnail.width.toFloat() / thumbnail.height.toFloat()
                val width = if (ratio >= 1f) THUMBNAIL_MAX_DP.dp else (THUMBNAIL_MAX_DP * ratio).dp
                val height = if (ratio >= 1f) (THUMBNAIL_MAX_DP / ratio).dp else THUMBNAIL_MAX_DP.dp
                Image(
                    bitmap = thumbnail,
                    contentDescription = ref.fileName,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .size(width, height)
                        .clip(RoundedCornerShape(12.dp)),
                )
            } else {
                FileChip(ref = ref, showSize = false)
            }
        }
    }
}

/** Entry point for attaching media to the next message: «عکس» opens images, «فایل» any file. */
@Composable
fun AttachmentPickerBar(
    onPickImage: () -> Unit,
    onPickFile: () -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        TextButton(
            onClick = onPickImage,
            enabled = enabled,
            contentPadding = PaddingValues(horizontal = 8.dp),
        ) {
            Icon(Icons.Filled.Image, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text("عکس", style = MaterialTheme.typography.labelSmall)
        }
        TextButton(
            onClick = onPickFile,
            enabled = enabled,
            contentPadding = PaddingValues(horizontal = 8.dp),
        ) {
            Icon(Icons.Filled.AttachFile, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text("فایل", style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun FileChip(ref: AttachmentRef, showSize: Boolean = true) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = attachmentIcon(ref),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(6.dp))
            Column(Modifier.width(120.dp)) {
                Text(
                    text = ref.fileName,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (showSize) {
                    Text(
                        text = formatFileSize(ref.sizeBytes),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun rememberThumbnail(ref: AttachmentRef): ImageBitmap? {
    val maxPx = with(LocalDensity.current) { THUMBNAIL_MAX_DP.dp.roundToPx() }
    return remember(ref.localPath, maxPx) { decodeThumbnail(ref.localPath, maxPx)?.asImageBitmap() }
}

/**
 * Decodes the file subsampled so neither side exceeds [maxPx], keeping large photos from
 * inflating the bitmap in memory just to be drawn at 160dp.
 */
private fun decodeThumbnail(path: String, maxPx: Int): Bitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
    var sample = 1
    while (bounds.outWidth / sample > maxPx || bounds.outHeight / sample > maxPx) sample *= 2
    BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
}.getOrNull()

private fun attachmentIcon(ref: AttachmentRef): ImageVector =
    if (ref.isImageAttachment()) Icons.Filled.Image else Icons.Filled.Description

/** «۱۲ کیلوبایت»-style size label for attachment cards. */
internal fun formatFileSize(bytes: Long): String = when {
    bytes < 1024 -> "${bytes.toPersianDigits()} بایت"
    bytes < 1024 * 1024 -> "${(bytes / 1024).toPersianDigits()} کیلوبایت"
    else -> {
        // One decimal for megabytes, with a Persian decimal separator and digits.
        val tenths = bytes / (1024 * 1024 / 10)
        val whole = tenths / 10
        val fraction = tenths % 10
        val number = if (fraction == 0L) "$whole" else "$whole٫$fraction"
        number.map { c -> if (c in '0'..'9') '۰' + (c - '0') else c }.joinToString("") + " مگابایت"
    }
}
