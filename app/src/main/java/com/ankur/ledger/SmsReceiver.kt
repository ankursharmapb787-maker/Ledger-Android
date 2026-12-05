package com.ankur.ledger

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject

/** Fires for every incoming SMS; bank messages become transactions instantly. */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        // Long SMS arrive in several parts; join them per sender.
        val bySender = LinkedHashMap<String, StringBuilder>()
        var at = System.currentTimeMillis()
        for (p in parts) {
            if (p == null) continue
            bySender.getOrPut(p.originatingAddress ?: "") { StringBuilder() }.append(p.messageBody ?: "")
            at = p.timestampMillis
        }
        val pending = goAsync()
        Thread {
            try {
                for ((sender, body) in bySender) {
                    val tx = SmsParser.parse(body.toString(), sender, at) ?: continue
                    val id = Db.get(ctx).insert(tx)
                    if (id > 0 && Prefs(ctx).notify) Notifier.show(ctx, tx.copy(id = id))
                }
                ctx.sendBroadcast(Intent(ACTION_CHANGED).setPackage(ctx.packageName))
            } finally {
                pending.finish()
            }
        }.start()
    }

    companion object {
        const val ACTION_CHANGED = "com.ankur.ledger.CHANGED"
    }
}

object Notifier {
    private const val CH = "tx"

    fun show(ctx: Context, t: Tx) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CH) == null) {
            nm.createNotificationChannel(NotificationChannel(CH, "New transactions", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val p = Prefs(ctx)
        val other = Money.other(t.cur)
        val open = Intent(ctx, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_EDIT, t.id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pi = PendingIntent.getActivity(ctx, t.id.toInt(), open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val sign = if (t.type == "inc") "+" else "−"
        val n = Notification.Builder(ctx, CH)
            .setSmallIcon(android.R.drawable.ic_menu_agenda)
            .setContentTitle("$sign${Money.fmt(t.amt, t.cur)} · ${t.note}")
            .setContentText("${t.cat} · ≈ ${Money.fmt(Money.conv(t.amt, t.cur, other, p.rate), other)} · tap to edit")
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        try { nm.notify(t.id.toInt(), n) } catch (_: SecurityException) { }
    }
}

object Rates {
    /** Fetches today's AED→INR rate. Returns null when offline. Call off the main thread. */
    fun fetchAedInr(): Double? = try {
        val c = URL("https://open.er-api.com/v6/latest/AED").openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 8000
        val txt = c.inputStream.bufferedReader().use { it.readText() }
        c.disconnect()
        JSONObject(txt).getJSONObject("rates").getDouble("INR").takeIf { it in 10.0..60.0 }
    } catch (e: Exception) { null }
}
