package dev.skyfall.portal.sms

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Telephony
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import androidx.core.content.ContextCompat
import dev.skyfall.portal.config.ConfigStore
import dev.skyfall.portal.events.DeviceEvent
import dev.skyfall.portal.events.DeviceEventBus
import dev.skyfall.portal.events.DeviceEventType
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class SmsSendRecord(
    val messageId: String,
    val phoneNumber: String,
    var state: String,
    val partCount: Int,
    var sentParts: Int,
    var deliveredParts: Int,
    val createdAt: Long,
    var updatedAt: Long,
    val subscriptionId: Int?,
    val simSlot: Int?,
    var errorCode: Int? = null,
    var errorMessage: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("message_id", messageId)
        put("phone_number", phoneNumber)
        put("state", state)
        put("part_count", partCount)
        put("sent_parts", sentParts)
        put("delivered_parts", deliveredParts)
        put("created_at", createdAt)
        put("updated_at", updatedAt)
        if (subscriptionId != null) put("subscription_id", subscriptionId)
        if (simSlot != null) put("sim_slot", simSlot)
        if (errorCode != null) put("error_code", errorCode)
        if (errorMessage != null) put("error_message", errorMessage)
    }
}

/**
 * Policy-gated SMS gateway supporting send, delivery state tracking, SIM subscription inspection,
 * and inbox/sent reading when explicitly enabled in Skyfall Settings.
 */
object SmsBridge {

    internal val records = ConcurrentHashMap<String, SmsSendRecord>()
    private val pendingCounter = AtomicInteger(5000)

    fun isGatewayEnabledError(): String = "SMS gateway is disabled in Skyfall settings"

    @SuppressLint("MissingPermission")
    fun capabilities(context: Context): JSONObject {
        val sendGranted = hasPermission(context, Manifest.permission.SEND_SMS)
        val readGranted = hasPermission(context, Manifest.permission.READ_SMS)
        val receiveGranted = hasPermission(context, Manifest.permission.RECEIVE_SMS)
        val phoneStateGranted = hasPermission(context, Manifest.permission.READ_PHONE_STATE)
        val hasTelephony = context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)

        val subsJson = JSONArray()
        if (phoneStateGranted) {
            val sm = context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as? SubscriptionManager
            @Suppress("DEPRECATION")
            val activeSubs = runCatching { sm?.activeSubscriptionInfoList }.getOrNull().orEmpty()
            for (sub in activeSubs) {
                subsJson.put(
                    JSONObject().apply {
                        put("subscription_id", sub.subscriptionId)
                        put("sim_slot", sub.simSlotIndex)
                        put("display_name", sub.displayName?.toString().orEmpty())
                        put("carrier_name", sub.carrierName?.toString().orEmpty())
                    },
                )
            }
        }

        return JSONObject().apply {
            put("gateway_enabled", ConfigStore.smsGatewayEnabled)
            put("telephony_supported", hasTelephony)
            put("send_sms_granted", sendGranted)
            put("read_sms_granted", readGranted)
            put("receive_sms_granted", receiveGranted)
            put("read_phone_state_granted", phoneStateGranted)
            put("active_subscriptions", subsJson)
        }
    }

    @SuppressLint("MissingPermission")
    fun send(
        context: Context,
        phoneNumber: String,
        message: String,
        messageId: String? = null,
        subscriptionId: Int? = null,
        simSlot: Int? = null,
        deliveryReport: Boolean = false,
    ): JSONObject {
        requireGatewayEnabled()
        if (!hasPermission(context, Manifest.permission.SEND_SMS)) {
            throw SecurityException("SEND_SMS permission not granted")
        }
        val target = phoneNumber.trim()
        if (target.isEmpty()) throw IllegalArgumentException("phone_number is required")
        if (message.isEmpty()) throw IllegalArgumentException("message is required")

        val resolvedSubId = resolveSubscriptionId(context, subscriptionId, simSlot)
        val smsManager = obtainSmsManager(context, resolvedSubId)
        val parts = smsManager.divideMessage(message)
        val msgId = messageId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val record = SmsSendRecord(
            messageId = msgId,
            phoneNumber = target,
            state = "QUEUED",
            partCount = parts.size,
            sentParts = 0,
            deliveredParts = 0,
            createdAt = now,
            updatedAt = now,
            subscriptionId = resolvedSubId,
            simSlot = simSlot,
        )
        records[msgId] = record
        emitSendStateEvent(record)

        val sentIntents = ArrayList<PendingIntent>(parts.size)
        val deliveryIntents = if (deliveryReport) ArrayList<PendingIntent>(parts.size) else null

        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_IMMUTABLE else 0

        for (i in parts.indices) {
            val sentIntent = Intent(context, SmsSendStatusReceiver::class.java).apply {
                action = ACTION_SMS_SENT
                putExtra(EXTRA_MESSAGE_ID, msgId)
                putExtra(EXTRA_PART_INDEX, i)
            }
            sentIntents.add(PendingIntent.getBroadcast(context, pendingCounter.incrementAndGet(), sentIntent, piFlags))

            if (deliveryReport) {
                val delIntent = Intent(context, SmsSendStatusReceiver::class.java).apply {
                    action = ACTION_SMS_DELIVERED
                    putExtra(EXTRA_MESSAGE_ID, msgId)
                    putExtra(EXTRA_PART_INDEX, i)
                }
                deliveryIntents?.add(
                    PendingIntent.getBroadcast(context, pendingCounter.incrementAndGet(), delIntent, piFlags),
                )
            }
        }

        smsManager.sendMultipartTextMessage(target, null, parts, sentIntents, deliveryIntents)
        record.state = "SENDING"
        record.updatedAt = System.currentTimeMillis()
        emitSendStateEvent(record)
        return record.toJson()
    }

    fun status(messageId: String): JSONObject {
        requireGatewayEnabled()
        val rec = records[messageId]
            ?: throw IllegalArgumentException("Unknown message_id: $messageId")
        return rec.toJson()
    }

    fun listMessages(
        context: Context,
        box: String = "inbox",
        limit: Int = 25,
        sinceMs: Long? = null,
        phoneNumber: String? = null,
    ): JSONObject {
        requireGatewayEnabled()
        if (!hasPermission(context, Manifest.permission.READ_SMS)) {
            throw SecurityException("READ_SMS permission not granted")
        }
        val uri = when (box.lowercase()) {
            "inbox" -> Telephony.Sms.Inbox.CONTENT_URI
            "sent" -> Telephony.Sms.Sent.CONTENT_URI
            "draft" -> Telephony.Sms.Draft.CONTENT_URI
            "outbox" -> Telephony.Sms.Outbox.CONTENT_URI
            else -> Telephony.Sms.CONTENT_URI
        }
        val safeLimit = limit.coerceIn(1, 200)
        val selectionParts = mutableListOf<String>()
        val selectionArgs = mutableListOf<String>()
        if (sinceMs != null && sinceMs > 0L) {
            selectionParts.add("${Telephony.Sms.DATE} >= ?")
            selectionArgs.add(sinceMs.toString())
        }
        if (!phoneNumber.isNullOrBlank()) {
            selectionParts.add("${Telephony.Sms.ADDRESS} LIKE ?")
            selectionArgs.add("%${phoneNumber.trim()}%")
        }
        val selection = if (selectionParts.isEmpty()) null else selectionParts.joinToString(" AND ")
        val args = if (selectionArgs.isEmpty()) null else selectionArgs.toTypedArray()

        val items = JSONArray()
        context.contentResolver.query(
            uri,
            arrayOf(Telephony.Sms._ID, Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE, Telephony.Sms.TYPE, Telephony.Sms.READ),
            selection,
            args,
            "${Telephony.Sms.DATE} DESC",
        )?.use { cursor ->
            var count = 0
            while (cursor.moveToNext() && count < safeLimit) {
                items.put(
                    JSONObject().apply {
                        put("sms_id", cursor.getLong(0).toString())
                        put("phone_number", cursor.getString(1).orEmpty())
                        put("message", cursor.getString(2).orEmpty())
                        put("timestamp", cursor.getLong(3))
                        put("type", cursor.getInt(4))
                        put("read", cursor.getInt(5) == 1)
                    },
                )
                count++
            }
        }
        return JSONObject().put("box", box).put("messages", items)
    }

    fun getMessage(context: Context, smsId: String): JSONObject {
        requireGatewayEnabled()
        if (!hasPermission(context, Manifest.permission.READ_SMS)) {
            throw SecurityException("READ_SMS permission not granted")
        }
        val uri = Uri.withAppendedPath(Telephony.Sms.CONTENT_URI, smsId)
        context.contentResolver.query(
            uri,
            arrayOf(Telephony.Sms._ID, Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE, Telephony.Sms.TYPE, Telephony.Sms.READ),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                return JSONObject().apply {
                    put("sms_id", cursor.getLong(0).toString())
                    put("phone_number", cursor.getString(1).orEmpty())
                    put("message", cursor.getString(2).orEmpty())
                    put("timestamp", cursor.getLong(3))
                    put("type", cursor.getInt(4))
                    put("read", cursor.getInt(5) == 1)
                }
            }
        }
        throw IllegalArgumentException("SMS not found: $smsId")
    }

    internal fun onPartResult(messageId: String, isDelivery: Boolean, resultCode: Int) {
        val record = records[messageId] ?: return
        synchronized(record) {
            record.updatedAt = System.currentTimeMillis()
            if (!isDelivery) {
                if (resultCode == Activity.RESULT_OK) {
                    record.sentParts++
                    if (record.sentParts >= record.partCount && record.state != "DELIVERED") {
                        record.state = "SENT"
                    }
                } else {
                    record.state = "FAILED"
                    record.errorCode = resultCode
                    record.errorMessage = "SmsManager failure code=$resultCode"
                }
            } else if (resultCode == Activity.RESULT_OK) {
                record.deliveredParts++
                if (record.deliveredParts >= record.partCount) {
                    record.state = "DELIVERED"
                }
            }
            emitSendStateEvent(record)
        }
    }

    private fun emitSendStateEvent(record: SmsSendRecord) {
        DeviceEventBus.publish(
            DeviceEvent(
                DeviceEventType.SMS_SEND_STATE_CHANGED,
                record.updatedAt,
                record.toJson(),
            ),
        )
    }

    @SuppressLint("MissingPermission")
    private fun resolveSubscriptionId(context: Context, subId: Int?, simSlot: Int?): Int? {
        if (subId != null) return subId
        if (simSlot != null && hasPermission(context, Manifest.permission.READ_PHONE_STATE)) {
            val sm = context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as? SubscriptionManager
            @Suppress("DEPRECATION")
            val match = sm?.activeSubscriptionInfoList?.firstOrNull { it.simSlotIndex == simSlot }
            if (match != null) return match.subscriptionId
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun obtainSmsManager(context: Context, subscriptionId: Int?): SmsManager {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val base = context.getSystemService(SmsManager::class.java) ?: SmsManager.getDefault()
            if (subscriptionId != null) base.createForSubscriptionId(subscriptionId) else base
        } else {
            if (subscriptionId != null) SmsManager.getSmsManagerForSubscriptionId(subscriptionId) else SmsManager.getDefault()
        }
    }

    private fun requireGatewayEnabled() {
        if (!ConfigStore.smsGatewayEnabled) {
            throw IllegalStateException(isGatewayEnabledError())
        }
    }

    private fun hasPermission(context: Context, perm: String): Boolean {
        return ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
    }

    const val ACTION_SMS_SENT = "dev.skyfall.portal.SMS_SENT"
    const val ACTION_SMS_DELIVERED = "dev.skyfall.portal.SMS_DELIVERED"
    const val EXTRA_MESSAGE_ID = "message_id"
    const val EXTRA_PART_INDEX = "part_index"
}

class SmsSendStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val messageId = intent.getStringExtra(SmsBridge.EXTRA_MESSAGE_ID) ?: return
        val isDelivery = intent.action == SmsBridge.ACTION_SMS_DELIVERED
        SmsBridge.onPartResult(messageId, isDelivery, resultCode)
    }
}
