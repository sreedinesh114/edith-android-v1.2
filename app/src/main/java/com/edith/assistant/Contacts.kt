package com.edith.assistant

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract

object Contacts {
    data class Hit(val name: String, val number: String)

    private fun granted(ctx: Context) =
        ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /** Finds a contact by (spoken) name, or accepts a typed phone number. */
    fun find(ctx: Context, query: String): Hit? {
        val q = query.lowercase().trim()
        if (Regex("^\\+?[\\d\\s-]{6,}$").matches(q)) return Hit(query.trim(), q.replace(Regex("[^+\\d]"), ""))
        if (!granted(ctx) || q.isEmpty()) return null
        var best: Hit? = null
        var bestScore = 0
        val cursor = ctx.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
            null, null, null
        )
        cursor?.use { c ->
            while (c.moveToNext()) {
                val n = c.getString(0) ?: continue
                val num = c.getString(1) ?: continue
                val ln = n.lowercase()
                val score = when {
                    ln == q -> 100
                    ln.startsWith(q) -> 80
                    ln.split(" ").any { it == q } -> 70
                    ln.contains(q) -> 50
                    else -> 0
                }
                if (score > bestScore) {
                    best = Hit(n, num)
                    bestScore = score
                }
            }
        }
        return best
    }

    /** Name of the person who owns [number], or null. */
    fun nameFor(ctx: Context, number: String?): String? {
        if (number.isNullOrBlank() || !granted(ctx)) return null
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        ctx.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) return c.getString(0)
        }
        return null
    }

    /** E-mail address of the contact whose name best matches [query], or null. */
    fun email(ctx: Context, query: String): String? {
        val q = query.lowercase().trim()
        if (!granted(ctx) || q.isEmpty()) return null
        var best: String? = null
        var bestScore = 0
        val cursor = ctx.contentResolver.query(
            ContactsContract.CommonDataKinds.Email.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Email.DISPLAY_NAME, ContactsContract.CommonDataKinds.Email.ADDRESS),
            null, null, null
        )
        cursor?.use { c ->
            while (c.moveToNext()) {
                val n = (c.getString(0) ?: continue).lowercase()
                val a = c.getString(1) ?: continue
                val score = when {
                    n == q -> 100
                    n.startsWith(q) -> 80
                    n.split(" ").any { it == q } -> 70
                    n.contains(q) -> 50
                    else -> 0
                }
                if (score > bestScore) { best = a; bestScore = score }
            }
        }
        return best
    }
}
