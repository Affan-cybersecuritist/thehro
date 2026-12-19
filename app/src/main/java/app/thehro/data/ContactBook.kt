package app.thehro.data

import android.content.Context
import android.provider.ContactsContract

/** When each contact first appeared in the address book, as Thehro saw it. Keys only (last 10 digits or the name), kept on the phone. */
object ContactBook {
    private const val PREFS = "thehro_contact_age"
    private const val REFRESH_MS = 10 * 60_000L

    /** Records contacts added since the last look. The first look marks everyone already saved as "before Thehro" (0). */
    @Synchronized
    fun refresh(context: Context, now: Long = System.currentTimeMillis(), force: Boolean = false) {
        if (context.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!force && now - prefs.getLong("_refreshed_at", 0) < REFRESH_MS) return
        val first = !prefs.contains("_refreshed_at")
        val edit = prefs.edit()
        runCatching {
            context.contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME), null, null, null)?.use { c ->
                while (c.moveToNext()) listOfNotNull(c.getString(0), c.getString(1)).filter { it.isNotBlank() }.forEach {
                    val key = "k:" + MessageInbox.senderKey(it)
                    if (!prefs.contains(key)) edit.putLong(key, if (first) 0L else now)
                }
            }
        }
        edit.putLong("_refreshed_at", now).apply()
    }

    /** 0 when saved before Thehro was set up, the time it was first seen otherwise, null when not in the address book. */
    fun firstSeen(context: Context, sender: String): Long? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return listOfNotNull(MessageInbox.phoneNumber(sender), MessageInbox.senderKey(sender))
            .mapNotNull { k -> "k:$k".takeIf(prefs::contains)?.let { prefs.getLong(it, 0) } }.minOrNull()
    }
}
