package cz.pnote

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import java.io.File
import kotlin.math.max

/** Vlastní pozadí: obrázek z telefonu se zkopíruje do soukromé složky aplikace. */
object Backgrounds {

    private fun file(ctx: Context) = File(ctx.filesDir, "background")

    /** Zkopíruje vybraný obrázek; vrací false, když to není čitelný obrázek. */
    fun import(ctx: Context, uri: Uri): Boolean {
        val tmp = File(ctx.filesDir, "background.tmp")
        ctx.contentResolver.openInputStream(uri)?.use { input ->
            tmp.outputStream().use { input.copyTo(it) }
        } ?: return false
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(tmp.path, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) {
            tmp.delete()
            return false
        }
        val dst = file(ctx)
        dst.delete()
        return tmp.renameTo(dst)
    }

    fun clear(ctx: Context) {
        file(ctx).delete()
    }

    /** Načte obrázek zmenšený zhruba na velikost displeje a otočený podle EXIF. */
    fun load(ctx: Context): Bitmap? {
        val f = file(ctx)
        if (!f.exists()) return null
        return try {
            val dm = ctx.resources.displayMetrics
            val target = max(dm.widthPixels, dm.heightPixels)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.path, bounds)
            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= target) sample *= 2
            val bmp = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
                ?: return null
            val deg = when (ExifInterface(f.path).getAttributeInt(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
            )) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
            if (deg == 0f) bmp
            else Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(deg) }, true)
        } catch (e: Exception) {
            null
        }
    }
}
