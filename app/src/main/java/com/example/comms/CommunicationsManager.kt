package com.example.comms

import android.Manifest
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CalendarContract
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import com.example.automation.ActionOutcome

data class ContactEntry(
    val id: String,
    val name: String,
    val phoneNumber: String
)

data class CalendarEventSummary(
    val id: Long,
    val title: String,
    val startMillis: Long,
    val endMillis: Long,
    val location: String
)

class CommunicationsManager(private val context: Context) {

    private val appContext = context.applicationContext
    private val resolver: ContentResolver = appContext.contentResolver

    fun hasPermission(permission: String): Boolean {
        return ContextCompat.checkSelfPermission(appContext, permission) == PackageManager.PERMISSION_GRANTED
    }

    fun lookupContacts(query: String): List<ContactEntry> {
        if (!hasPermission(Manifest.permission.READ_CONTACTS)) return emptyList()
        val list = mutableListOf<ContactEntry>()
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        val selection = if (query.isNotBlank()) {
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ? OR ${ContactsContract.CommonDataKinds.Phone.NUMBER} LIKE ?"
        } else null
        val args = if (query.isNotBlank()) arrayOf("%$query%", "%$query%") else null

        resolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            projection,
            selection,
            args,
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
        )?.use { cursor ->
            val idIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
            val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (cursor.moveToNext() && list.size < 25) {
                list.add(
                    ContactEntry(
                        id = cursor.getString(idIdx).orEmpty(),
                        name = cursor.getString(nameIdx).orEmpty(),
                        phoneNumber = cursor.getString(numIdx).orEmpty()
                    )
                )
            }
        }
        return list
    }

    fun launchCreateContact(name: String, phone: String): ActionOutcome {
        return try {
            val intent = Intent(ContactsContract.Intents.Insert.ACTION).apply {
                type = ContactsContract.RawContacts.CONTENT_TYPE
                putExtra(ContactsContract.Intents.Insert.NAME, name)
                putExtra(ContactsContract.Intents.Insert.PHONE, phone)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(intent)
            ActionOutcome(true, "Opened Contacts creator for $name.")
        } catch (e: Exception) {
            ActionOutcome(false, "Could not launch Contacts creator: ${e.localizedMessage}")
        }
    }

    fun initiateCallAfterConfirmation(numberOrName: String): ActionOutcome {
        val number = resolveNumber(numberOrName) ?: numberOrName
        if (hasPermission(Manifest.permission.CALL_PHONE)) {
            return try {
                val intent = Intent(Intent.ACTION_CALL).apply {
                    data = Uri.parse("tel:${Uri.encode(number)}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                appContext.startActivity(intent)
                ActionOutcome(true, "Initiating call to $number.")
            } catch (e: Exception) {
                ActionOutcome(false, "Call initiation failed: ${e.localizedMessage}")
            }
        }
        val dialIntent = Intent(Intent.ACTION_DIAL).apply {
            data = Uri.parse("tel:${Uri.encode(number)}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            appContext.startActivity(dialIntent)
            ActionOutcome(true, "Opened Dialer for $number (CALL_PHONE permission not granted for direct call).", openedSettingsOnly = true)
        } catch (e: Exception) {
            ActionOutcome(false, "Unable to open dialer: ${e.localizedMessage}")
        }
    }

    fun sendSmsAfterConfirmation(target: String, message: String): ActionOutcome {
        val number = resolveNumber(target) ?: target
        return openSmsComposer(number, message)
    }

    private fun openSmsComposer(number: String, message: String): ActionOutcome {
        return try {
            val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(number)}")).apply {
                putExtra("sms_body", message)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(intent)
            ActionOutcome(true, "Opened default SMS composer for $number.", openedSettingsOnly = true)
        } catch (e: Exception) {
            ActionOutcome(false, "Unable to launch SMS composer: ${e.localizedMessage}")
        }
    }

    fun launchWhatsApp(phoneOrQuery: String? = null, message: String? = null): ActionOutcome {
        return try {
            if (!phoneOrQuery.isNullOrBlank()) {
                val resolved = (resolveNumber(phoneOrQuery) ?: phoneOrQuery).filter { it.isDigit() || it == '+' }
                val uri = Uri.parse(
                    "https://wa.me/${resolved.removePrefix("+")}?text=${Uri.encode(message.orEmpty())}"
                )
                val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                appContext.startActivity(intent)
                ActionOutcome(true, "Opened WhatsApp chat workflow for $phoneOrQuery.")
            } else if (!message.isNullOrBlank()) {
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    setPackage("com.whatsapp")
                    putExtra(Intent.EXTRA_TEXT, message)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                appContext.startActivity(intent)
                ActionOutcome(true, "Opened WhatsApp share sheet.")
            } else {
                val launch = appContext.packageManager.getLaunchIntentForPackage("com.whatsapp")
                    ?: appContext.packageManager.getLaunchIntentForPackage("com.whatsapp.w4b")
                    ?: return ActionOutcome(false, "WhatsApp is not installed on this device.")
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                appContext.startActivity(launch)
                ActionOutcome(true, "Launched WhatsApp.")
            }
        } catch (e: Exception) {
            ActionOutcome(false, "WhatsApp workflow failed: ${e.localizedMessage}")
        }
    }

    fun getUpcomingCalendarEvents(): List<CalendarEventSummary> {
        if (!hasPermission(Manifest.permission.READ_CALENDAR)) return emptyList()
        val list = mutableListOf<CalendarEventSummary>()
        val now = System.currentTimeMillis()
        resolver.query(
            CalendarContract.Events.CONTENT_URI,
            arrayOf(
                CalendarContract.Events._ID,
                CalendarContract.Events.TITLE,
                CalendarContract.Events.DTSTART,
                CalendarContract.Events.DTEND,
                CalendarContract.Events.EVENT_LOCATION
            ),
            "${CalendarContract.Events.DTSTART} >= ?",
            arrayOf(now.toString()),
            "${CalendarContract.Events.DTSTART} ASC"
        )?.use { cursor ->
            val idIdx = cursor.getColumnIndex(CalendarContract.Events._ID)
            val titleIdx = cursor.getColumnIndex(CalendarContract.Events.TITLE)
            val startIdx = cursor.getColumnIndex(CalendarContract.Events.DTSTART)
            val endIdx = cursor.getColumnIndex(CalendarContract.Events.DTEND)
            val locIdx = cursor.getColumnIndex(CalendarContract.Events.EVENT_LOCATION)
            while (cursor.moveToNext() && list.size < 15) {
                list.add(
                    CalendarEventSummary(
                        id = cursor.getLong(idIdx),
                        title = cursor.getString(titleIdx).orEmpty(),
                        startMillis = cursor.getLong(startIdx),
                        endMillis = cursor.getLong(endIdx),
                        location = cursor.getString(locIdx).orEmpty()
                    )
                )
            }
        }
        return list
    }

    fun openCalendarInsertIntent(title: String, startMillis: Long): ActionOutcome {
        return try {
            val intent = Intent(Intent.ACTION_INSERT).apply {
                data = CalendarContract.Events.CONTENT_URI
                putExtra(CalendarContract.Events.TITLE, title)
                putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMillis)
                putExtra(CalendarContract.EXTRA_EVENT_END_TIME, startMillis + 3600_000L)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(intent)
            ActionOutcome(true, "Opened Calendar event creator for \"$title\".")
        } catch (e: Exception) {
            ActionOutcome(false, "Calendar app unavailable: ${e.localizedMessage}")
        }
    }

    private fun resolveNumber(target: String): String? {
        if (target.any { it.isDigit() } && target.count { it.isDigit() } >= 5) return target
        return lookupContacts(target).firstOrNull()?.phoneNumber
    }
}
