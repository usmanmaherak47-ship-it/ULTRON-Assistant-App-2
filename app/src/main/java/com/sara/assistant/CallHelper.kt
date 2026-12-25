package com.sara.assistant

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract

/** Smart Call & Contact Helper: Play-compliant contact lookup, dialer (ACTION_DIAL) aur SMS draft (ACTION_SENDTO). */
object CallHelper {
    data class Contact(val name: String, val number: String)

    fun hasContactsPerm(ctx: Context): Boolean =
        ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    fun searchContacts(ctx: Context, query: String, limit: Int = 20): List<Contact> {
        if (!hasContactsPerm(ctx)) return emptyList()
        val out = ArrayList<Contact>()
        val seen = HashSet<String>()
        val q = query.trim()
        val selection = if (q.isEmpty()) null else
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ? OR ${ContactsContract.CommonDataKinds.Phone.NUMBER} LIKE ?"
        val args = if (q.isEmpty()) null else arrayOf("%$q%", "%$q%")
        val cur = try {
            ctx.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
                selection, args, "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
            )
        } catch (_: Throwable) { null } ?: return emptyList()
        cur.use {
            while (it.moveToNext() && out.size < limit) {
                val nm = it.getString(0)?.trim().orEmpty()
                val num = it.getString(1)?.trim().orEmpty()
                if (nm.isEmpty() || num.isEmpty()) continue
                val key = nm.lowercase() + "|" + num.filter { ch -> ch.isDigit() }
                if (seen.add(key)) out.add(Contact(nm, num))
            }
        }
        return out
    }

    fun resolveNumber(ctx: Context, nameOrNumber: String): Pair<String, String>? {
        val raw = nameOrNumber.trim()
        if (raw.isEmpty()) return null
        if (raw.none { it.isLetter() } && raw.count { it.isDigit() } >= 3) return raw to raw
        val hits = searchContacts(ctx, raw, 5)
        val exact = hits.firstOrNull { it.name.equals(raw, true) } ?: hits.firstOrNull() ?: return null
        return exact.name to exact.number
    }

    fun dial(ctx: Context, nameOrNumber: String): String {
        val target = resolveNumber(ctx, nameOrNumber)
            ?: return if (!hasContactsPerm(ctx)) "Contacts permission allow karo ya seedha number do."
            else "'$nameOrNumber' contact mein nahi mila."
        return try {
            val i = Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(target.second)))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
            Memory.journal("call", "Dialer khola: ${target.first} (${target.second})")
            "Dialer khol diya: ${target.first} (${target.second}). Call button dabao."
        } catch (e: Throwable) {
            "Dialer nahi khul saka: ${e.message}"
        }
    }

    fun smsDraft(ctx: Context, nameOrNumber: String, body: String): String {
        val target = resolveNumber(ctx, nameOrNumber)
            ?: return if (!hasContactsPerm(ctx)) "Contacts permission allow karo ya seedha number do."
            else "'$nameOrNumber' contact mein nahi mila."
        return try {
            val i = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(target.second))).apply {
                putExtra("sms_body", body)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(i)
            Memory.journal("sms", "SMS draft: ${target.first}")
            "SMS draft khol diya: ${target.first} (${target.second}). Review karke Send dabao."
        } catch (e: Throwable) {
            "SMS app nahi khul saki: ${e.message}"
        }
    }

    fun searchText(ctx: Context, query: String): String {
        if (!hasContactsPerm(ctx)) return "Contacts permission OFF hai (Settings > Permissions mein ON karo)."
        val hits = searchContacts(ctx, query, 10)
        if (hits.isEmpty()) return "'$query' ke naam se koi contact nahi mila."
        return hits.joinToString("\n") { "• ${it.name}: ${it.number}" }
    }
}
