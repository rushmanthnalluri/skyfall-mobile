package dev.skyfall.portal.triggers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import android.provider.Telephony
import dev.skyfall.portal.events.DeviceEvent
import dev.skyfall.portal.events.DeviceEventBus
import dev.skyfall.portal.events.DeviceEventType
import org.json.JSONObject
import java.util.UUID

class TriggerAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TriggerScheduler.ACTION_FIRE_TRIGGER) return
        val ruleId = intent.getStringExtra(TriggerScheduler.EXTRA_RULE_ID) ?: return
        TriggerEngine.init(context)
        TriggerEngine.fireScheduledRule(ruleId)
    }
}

class TriggerBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == Intent.ACTION_LOCKED_BOOT_COMPLETED
        ) {
            TriggerEngine.init(context)
            TriggerScheduler.rescheduleAll(context, TriggerEngine.listRules())
        }
    }
}

class TriggerSmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        if (messages.isEmpty()) return

        val sender = messages[0].displayOriginatingAddress.orEmpty()
        val body = messages.joinToString("") { it.displayMessageBody.orEmpty() }
        val receivedAt = messages[0].timestampMillis
        val subId = intent.getIntExtra("subscription", -1).takeIf { it >= 0 }
        val slot = intent.getIntExtra("slot", -1).takeIf { it >= 0 }
        val contactName = lookupContactName(context, sender)

        val payload = JSONObject().apply {
            put("phone_number", sender)
            put("message", body)
            put("message_id", UUID.randomUUID().toString())
            put("received_at", receivedAt)
            subId?.let { put("subscription_id", it) }
            slot?.let { put("sim_slot", it) }
            contactName?.let { put("contact_name", it) }
        }
        DeviceEventBus.publish(DeviceEvent(DeviceEventType.SMS_RECEIVED, System.currentTimeMillis(), payload))
    }

    private fun lookupContactName(context: Context, phone: String): String? {
        if (phone.isBlank()) return null
        return runCatching {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(phone))
            context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()
    }
}
