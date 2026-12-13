package com.kosher.btdialer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/** איש קשר שנשמר בנגן */
data class Contact(
    val id: String,
    var name: String,
    var number: String,
    var favorite: Boolean = false,
    var ringtone: String? = null
)

object Contacts {
    private const val PREF = "contacts"
    private var cache: MutableList<Contact>? = null

    private fun load(ctx: Context): MutableList<Contact> {
        cache?.let { return it }
        val s = ctx.getSharedPreferences(PREF, 0).getString("list", null)
        val list = mutableListOf<Contact>()
        if (s != null) runCatching {
            val a = JSONArray(s)
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                list += Contact(
                    o.getString("id"), o.getString("name"), o.getString("number"),
                    o.optBoolean("fav"), o.optString("ring").ifEmpty { null })
            }
        }
        cache = list
        return list
    }

    private fun persist(ctx: Context) {
        val a = JSONArray()
        load(ctx).forEach {
            a.put(JSONObject().put("id", it.id).put("name", it.name).put("number", it.number)
                .put("fav", it.favorite).put("ring", it.ringtone ?: ""))
        }
        ctx.getSharedPreferences(PREF, 0).edit().putString("list", a.toString()).apply()
    }

    fun all(ctx: Context): List<Contact> = load(ctx).sortedBy { it.name }
    fun favorites(ctx: Context): List<Contact> = all(ctx).filter { it.favorite }
    fun get(ctx: Context, id: String): Contact? = load(ctx).firstOrNull { it.id == id }

    fun save(ctx: Context, c: Contact) {
        val list = load(ctx)
        val i = list.indexOfFirst { it.id == c.id }
        if (i >= 0) list[i] = c else list += c
        persist(ctx)
    }

    fun delete(ctx: Context, id: String) {
        load(ctx).removeAll { it.id == id }
        persist(ctx)
        PhotoUtil.delete(ctx, id)
    }

    private fun key(n: String) = n.filter { it.isDigit() }.takeLast(9)

    fun findByNumber(ctx: Context, number: String?): Contact? {
        val k = key(number ?: return null)
        if (k.length < 5) return null
        return load(ctx).firstOrNull { key(it.number) == k }
    }

    /** תמונה עגולה של איש הקשר, או עיגול צבעוני עם האות הראשונה */
    fun avatar(ctx: Context, c: Contact?, fallback: String, sizePx: Int): Bitmap {
        val photo = c?.let { PhotoUtil.load(ctx, it.id) }
        return if (photo != null) PhotoUtil.circle(photo, sizePx)
        else PhotoUtil.initials(c?.name ?: fallback, sizePx)
    }
}

object PhotoUtil {
    private fun dir(ctx: Context) = File(ctx.filesDir, "photos").apply { mkdirs() }
    private fun file(ctx: Context, id: String) = File(dir(ctx), "$id.jpg")

    fun save(ctx: Context, id: String, bmp: Bitmap) {
        val sq = squareCrop(bmp, 512)
        FileOutputStream(file(ctx, id)).use { sq.compress(Bitmap.CompressFormat.JPEG, 90, it) }
    }

    fun load(ctx: Context, id: String): Bitmap? =
        file(ctx, id).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }

    fun delete(ctx: Context, id: String) { file(ctx, id).delete() }

    /** טעינת תמונה מהגלריה בגודל סביר ובכיוון הנכון */
    fun fromUri(ctx: Context, uri: Uri): Bitmap? = runCatching {
        val cr = ctx.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 600 && bounds.outHeight / (sample * 2) >= 600) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            ?: return null
        var rotation = 0
        if (Build.VERSION.SDK_INT >= 24) {
            cr.openInputStream(uri)?.use {
                val exif = android.media.ExifInterface(it)
                rotation = when (exif.getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)) {
                    android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            }
        }
        if (rotation == 0) bmp
        else Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height,
            Matrix().apply { postRotate(rotation.toFloat()) }, true)
    }.getOrNull()

    private fun squareCrop(b: Bitmap, size: Int): Bitmap {
        val s = minOf(b.width, b.height)
        val sq = Bitmap.createBitmap(b, (b.width - s) / 2, (b.height - s) / 2, s, s)
        return Bitmap.createScaledBitmap(sq, size, size, true)
    }

    fun circle(src: Bitmap, size: Int): Bitmap {
        val scaled = squareCrop(src, size)
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = BitmapShader(scaled, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
        Canvas(out).drawCircle(size / 2f, size / 2f, size / 2f, p)
        return out
    }

    private val palette = intArrayOf(
        0xFF2EC4B6.toInt(), 0xFF4D7CFE.toInt(), 0xFF9B5DE5.toInt(),
        0xFFF15BB5.toInt(), 0xFFFF9F1C.toInt(), 0xFF00BBF9.toInt())

    fun initials(name: String, size: Int): Bitmap {
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = palette[((name.hashCode() % palette.size) + palette.size) % palette.size]
        c.drawCircle(size / 2f, size / 2f, size / 2f, p)
        val first = name.trim().firstOrNull()
        val letter = if (first == null || first.isDigit() || first == '+') "☎" else first.toString()
        p.color = Color.WHITE
        p.textSize = size * 0.42f
        p.typeface = Typeface.DEFAULT_BOLD
        p.textAlign = Paint.Align.CENTER
        val y = size / 2f - (p.descent() + p.ascent()) / 2
        c.drawText(letter, size / 2f, y, p)
        return out
    }
}
