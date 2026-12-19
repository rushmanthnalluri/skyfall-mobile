package dev.skyfall.portal.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract.CommonDataKinds.Phone as ContactPhone
import android.telephony.PhoneNumberUtils
import android.telephony.SmsManager

/** Recipient selection and approval are session-local. Neither the planner nor RPC can invoke this. */
internal data class Recipient(val name: String, val number: String) {
    fun spoken() = listOf(name, number.toList().joinToString(" ")).filter(String::isNotEmpty).joinToString(", ")
}

internal data class Delivery(val step: Step, val to: Recipient, val direct: Boolean) {
    val sms get() = step.op == Op.MESSAGE
    val confirmation get() = when {
        !direct && !sms -> "confirm dialer"
        !direct -> "confirm draft"
        sms -> "confirm message"
        else -> "confirm call"
    }
    fun prompt(): String {
        val action = when {
            direct && sms -> "Send SMS to"
            direct -> "Call"
            sms -> "Open a message draft for"
            else -> "Open the dialer for"
        }
        val body = if (sms) ". Message. " + step.value.substringAfter('\n') else ""
        return "$action ${to.spoken()}$body. Say $confirmation or cancel."
    }
}

/** A selection never sends anything. Only a matching, unexpired phrase consumes a reviewed delivery. */
internal class RecipientReview(private val clock: () -> Long) {
    private var options = emptyList<Delivery>()
    private var deadline = 0L
    val waiting get() = options.isNotEmpty()
    fun clear() { options = emptyList() }
    fun begin(deliveries: List<Delivery>): String {
        if (deliveries.isEmpty()) throw VoiceProblem("No exact contact. Try the full name or phone number.")
        if (deliveries.size > 5) throw VoiceProblem("Too many matches. Say the phone number instead.")
        options = deliveries
        deadline = clock() + 90_000
        return prompt()
    }
    fun prompt() = options.singleOrNull()?.prompt() ?: options.mapIndexed { i, item ->
        "Option ${i+1}. ${item.to.spoken()}."
    }.joinToString(" ") + " Say choose and a number, or cancel."

    /** Spelling doesn't select or approve a delivery and must not extend its expiry. */
    fun spellName(): String {
        if (!waiting || clock() >= deadline) {
            clear()
            throw VoiceProblem("Request expired. Start again.")
        }
        val selected = options.singleOrNull() ?: return "Choose one option before asking to spell the name."
        val name = selected.to.name
        if (name.isBlank()) return "You chose a spoken number, not a saved contact name."
        return "Contact name: ${SpokenCommands.spellNameForReadback(name)}. Say ${selected.confirmation} or cancel."
    }

    fun answer(command: String): Delivery? {
        if (!waiting || clock() >= deadline) {
            clear()
            throw VoiceProblem("Request expired. Start again.")
        }
        if (options.size > 1) {
            if (command.startsWith("choose ")) {
                val number = SpokenCommands.index(command.removePrefix("choose "))
                if (number != null && number in 1..options.size) options = listOf(options[number - 1])
            }
            return null
        }
        val selected = options.single()
        if (command != selected.confirmation) return null
        clear()
        return selected
    }
}

internal object Communication {
    const val CONTACTS = "voiceContacts"
    const val CALLS = "voiceCalls"
    const val MESSAGES = "voiceMessages"

    fun allowed(context: Context, key: String, permission: String) =
        Profile.prefs(context).getBoolean(key, false) &&
            context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun lookup(context: Context, name: String): List<Recipient> {
        SpokenCommands.number(name)?.let { return listOf(Recipient("", it)) }
        if (!allowed(context, CONTACTS, Manifest.permission.READ_CONTACTS)) {
            throw VoiceProblem("Enable contact names in Voice settings, or say the number.")
        }
        val results = mutableListOf<Recipient>()
        val columns = arrayOf(ContactPhone.DISPLAY_NAME, ContactPhone.NUMBER)
        context.contentResolver.query(ContactPhone.CONTENT_URI, columns,
            "${ContactPhone.DISPLAY_NAME} = ? COLLATE NOCASE", arrayOf(name), null)?.use {
            while (it.moveToNext()) {
                val phone = SpokenCommands.number(it.getString(1).orEmpty()) ?: continue
                val display = it.getString(0).orEmpty()
                if (normalize(display) == name && results.none { row -> row.number == phone }) {
                    results.add(Recipient(display, phone))
                    if (results.size > 5) break
                }
            }
        }
        return results
    }

    @Suppress("DEPRECATION")
    private fun directAllowed(context: Context, op: Op, number: String): Boolean {
        if (number.count(Char::isDigit) < 7) return false
        val optedIn = when (op) {
            Op.DIAL -> allowed(context, CALLS, Manifest.permission.CALL_PHONE)
            Op.MESSAGE -> allowed(context, MESSAGES, Manifest.permission.SEND_SMS)
            else -> false
        }
        return optedIn && runCatching { !PhoneNumberUtils.isEmergencyNumber(number) }.getOrDefault(false)
    }

    fun prepare(context: Context, step: Step): List<Delivery> {
        require(step.op in communicationActions)
        return lookup(context, step.value.substringBefore('\n')).map {
            Delivery(step, it, directAllowed(context, step.op, it.number))
        }
    }

    @Suppress("DEPRECATION")
    @android.annotation.SuppressLint("MissingPermission")
    fun dispatch(context: Context, delivery: Delivery): String {
        val number = delivery.to.number
        val body = delivery.step.value.substringAfter('\n')
        if (delivery.direct && !directAllowed(context, delivery.step.op, number)) {
            throw VoiceProblem("Permission changed. Cancelled.")
        }
        if (delivery.sms && delivery.direct) {
            val sms = if (Build.VERSION.SDK_INT >= 31) context.getSystemService(SmsManager::class.java)
                else SmsManager.getDefault()
            if (sms == null) throw VoiceProblem("SMS service unavailable.")
            if (Build.VERSION.SDK_INT >= 30 && android.telephony.SubscriptionManager.getDefaultSmsSubscriptionId() < 0) {
                throw VoiceProblem("Set a default SMS SIM or use a message draft.")
            }
            val parts = sms.divideMessage(body)
            sms.sendMultipartTextMessage(number, null, parts, null, null)
            return "SMS submitted. Delivery is not verified."
        }
        val intent = when {
            delivery.sms -> Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null))
                .putExtra("sms_body", body)
            else -> Intent(if (delivery.direct) Intent.ACTION_CALL else Intent.ACTION_DIAL,
                Uri.fromParts("tel", number, null))
        }
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return when {
            delivery.direct -> "Call requested."
            delivery.sms -> "Draft opened. Review it, then say tap send."
            else -> "Dialer opened. Check the number, then say tap call."
        }
    }
}
