package com.example.comms

import android.Manifest
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CalendarContract
import android.provider.CallLog
import android.provider.ContactsContract
import android.provider.Telephony
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import com.example.automation.ActionOutcome

data class ContactEntry(
    val id: String,
    val name: String,
    val phoneNumber: String
)

data class CallLogSummary(
    val number: String,
    val name: String,
    val typeLabel: String,
    val timestamp: Long
)

data class SmsSummary(
    val address: String,
    val body: String,
    val timestamp: Long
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

    fun getRecentCalls(missedOnly: Boolean = false): List<CallLogSummary> {
        if (!hasPermission(Manifest.permission.READ_CALL_LOG)) return emptyList()
        val list = mutableListOf<CallLogSummary>()
        val selection = if (missedOnly) "${CallLog.Calls.TYPE} = ?" else null
        val args = if (missedOnly) arrayOf(CallLog.Calls.MISSED_TYPE.toString()) else null
        resolver.query(
            CallLog.Calls.CONTENT_URI,
            arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.TYPE, CallLog.Calls.DATE),
            selection,
            args,
            "${CallLog.Calls.DATE} DESC"
        )?.use { cursor ->
            val numIdx = cursor.getColumnIndex(CallLog.Calls.NUMBER)
            val nameIdx = cursor.getColumnIndex(CallLog.Calls.CACHED_NAME)
            val typeIdx = cursor.getColumnIndex(CallLog.Calls.TYPE)
            val dateIdx = cursor.getColumnIndex(CallLog.Calls.DATE)
            while (cursor.moveToNext() && list.size < 20) {
                val type = when (cursor.getInt(typeIdx)) {
                    CallLog.Calls.INCOMING_TYPE -> "Incoming"
                    CallLog.Calls.OUTGOING_TYPE -> "Outgoing"
                    CallLog.Calls.MISSED_TYPE -> "Missed"
                    else -> "Call"
                }
                list.add(
                    CallLogSummary(
                        number = cursor.getString(numIdx).orEmpty(),
                        name = cursor.getString(nameIdx).orEmpty(),
                        typeLabel = type,
                        timestamp = cursor.getLong(dateIdx)
                    )
                )
            }
        }
        return list
    }

    fun readRecentSms(): List<SmsSummary> {
        if (!hasPermission(Manifest.permission.READ_SMS)) return emptyList()
        val list = mutableListOf<SmsSummary>()
        resolver.query(
            Telephony.Sms.Inbox.CONTENT_URI,
            arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
            null,
            null,
            "${Telephony.Sms.DATE} DESC"
        )?.use { cursor ->
            val addrIdx = cursor.getColumnIndex(Telephony.Sms.ADDRESS)
            val bodyIdx = cursor.getColumnIndex(Telephony.Sms.BODY)
            val dateIdx = cursor.getColumnIndex(Telephony.Sms.DATE)
            while (cursor.moveToNext() && list.size < 15) {
                list.add(
                    SmsSummary(
                        address = cursor.getString(addrIdx).orEmpty(),
                        body = cursor.getString(bodyIdx).orEmpty(),
                        timestamp = cursor.getLong(dateIdx)
                    )
                )
            }
        }
        return list
    }

    fun sendSmsAfterConfirmation(target: String, message: String): ActionOutcome {
        val number = resolveNumber(target) ?: target
        if (hasPermission(Manifest.permission.SEND_SMS) && message.isNotBlank()) {
            return try {
                @Suppress("DEPRECATION")
                val smsMgr = SmsManager.getDefault()
                smsMgr.sendTextMessage(number, null, message, null, null)
                ActionOutcome(true, "SMS dispatched to $number.")
            } catch (e: Exception) {
                openSmsComposer(number, message)
            }
        }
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
