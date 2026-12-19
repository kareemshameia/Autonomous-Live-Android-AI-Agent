package com.skydroid.agent.engine

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Zero-UI (<500ms) Android Intent Fast Path.
 * Avoids slow launcher navigation for app launching, WhatsApp drafting, safe URIs, and alarms.
 */
class IntentFastPath(private val context: Context) {

    fun launchApp(query: String): JSONObject {
        val clean = query.trim()
        if (clean.isBlank()) {
            return result(false, "Missing app query.")
        }
        val pm = context.packageManager

        // Exact package match first
        pm.getLaunchIntentForPackage(clean)?.let { intent ->
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            return result(true, "Launched package $clean")
        }

        // Fuzzy match across all launchable apps
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(mainIntent, PackageManager.MATCH_ALL)
        val lower = clean.lowercase()

        val bestMatch = apps.firstOrNull {
            it.loadLabel(pm).toString().equals(clean, ignoreCase = true)
        } ?: apps.firstOrNull {
            val label = it.loadLabel(pm).toString().lowercase()
            val pkg = it.activityInfo.packageName.lowercase()
            label.contains(lower) || pkg.contains(lower)
        }

        if (bestMatch == null) {
            return result(false, "No installed launchable app matching '$clean'.")
        }

        val pkgName = bestMatch.activityInfo.packageName
        val launch = pm.getLaunchIntentForPackage(pkgName)
            ?: return result(false, "App '$pkgName' has no launch intent.")
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launch)
        return result(true, "Launched ${bestMatch.loadLabel(pm)} ($pkgName)")
    }

    /**
     * Resolves a contact phone number via ContactsContract (when READ_CONTACTS is granted)
     * or uses a raw phone number, and opens WhatsApp with a pre-filled draft via https://wa.me/...
     * Strictly NEVER auto-sends.
     */
    fun openWhatsAppDraft(contactName: String, message: String): JSONObject {
        val trimmedContact = contactName.trim()
        if (trimmedContact.isBlank()) {
            return result(false, "Missing contact_name or phone number.")
        }

        val phoneDigits = if (trimmedContact.count { it.isDigit() } >= 7) {
            trimmedContact.filter { it.isDigit() }
        } else {
            resolveContactPhone(trimmedContact)?.filter { it.isDigit() }
        }

        if (phoneDigits.isNullOrBlank()) {
            val hasPerm = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_CONTACTS
            ) == PackageManager.PERMISSION_GRANTED
            val msg = if (!hasPerm) {
                "Could not resolve '$trimmedContact'. Grant optional Contacts permission or pass a phone number."
            } else {
                "Contact '$trimmedContact' not found in Contacts."
            }
            return result(false, msg)
        }

        val encodedText = URLEncoder.encode(message, Charsets.UTF_8.name())
        val uri = Uri.parse("https://wa.me/$phoneDigits?text=$encodedText")
        val intent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            result(
                true,
                "Opened WhatsApp draft for '$trimmedContact'. Message is pre-filled and NOT auto-sent; ask user before clicking Send."
            )
        } catch (e: Exception) {
            result(false, "Failed launching WhatsApp link: ${e.message}")
        }
    }

    fun openSafeUri(rawUri: String): JSONObject {
        val trimmed = rawUri.trim()
        val parsed = try {
            Uri.parse(trimmed)
        } catch (_: Exception) {
            return result(false, "Malformed URI.")
        }
        val scheme = parsed.scheme?.lowercase().orEmpty()
        if (scheme !in ALLOWED_URI_SCHEMES) {
            return result(false, "Blocked disallowed URI scheme '$scheme'. Allowed: $ALLOWED_URI_SCHEMES")
        }
        return try {
            val intent = Intent(Intent.ACTION_VIEW, parsed).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            result(true, "Opened URI ($scheme)")
        } catch (e: Exception) {
            result(false, "No app available to handle URI: ${e.message}")
        }
    }

    fun setAlarm(hour: Int, minute: Int, label: String): JSONObject {
        val safeHour = hour.coerceIn(0, 23)
        val safeMinute = minute.coerceIn(0, 59)
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, safeHour)
            putExtra(AlarmClock.EXTRA_MINUTES, safeMinute)
            if (label.isNotBlank()) {
                putExtra(AlarmClock.EXTRA_MESSAGE, label)
            }
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            result(true, "Opened Clock to set alarm for %02d:%02d".format(safeHour, safeMinute))
        } catch (e: Exception) {
            result(false, "Unable to open Clock alarm intent: ${e.message}")
        }
    }

    private fun resolveContactPhone(query: String): String? {
        if (ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_CONTACTS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }

        val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        val selection = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?"
        val selectionArgs = arrayOf("%$query%")

        context.contentResolver.query(uri, projection, selection, selectionArgs, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                return cursor.getString(1)
            }
        }
        return null
    }

    private fun result(ok: Boolean, message: String): JSONObject =
        JSONObject().put("ok", ok).put("message", message)

    companion object {
        private val ALLOWED_URI_SCHEMES = setOf("https", "http", "mailto", "tel", "geo")
    }
}
