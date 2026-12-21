package dev.bavon.orbit

import android.app.*
import android.content.*
import android.net.Uri
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator



private const val CHANNEL = "questions"
private const val ALERT = 1
private val Context.manager get() = getSystemService(NotificationManager::class.java)
internal fun showQuestion(ctx: Context, pending: Question) {
        val id = pending.tag
        val q = pending.data
        val remaining = pending.expires - System.currentTimeMillis()
        check(remaining > 0)
        val manager = ctx.manager
        check(manager.areNotificationsEnabled())
        manager.createNotificationChannel(NotificationChannel(
            CHANNEL, "Claude questions", NotificationManager.IMPORTANCE_HIGH
        ).apply {
            setSound(null, null)
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 170, 100, 170)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        })
        check(manager.getNotificationChannel(CHANNEL).importance != NotificationManager.IMPORTANCE_NONE)


        val suggestion = q.optString("suggestion")
        val title = listOf(q.getString("computer"), q.optString("project")).filter { it.isNotBlank() }.joinToString(" · ")
        val question = if (pending.command) "Review " + q.getString("shell") + " command" else q.getString("question")
        val details = listOf(question, q.optString("description")).filter { it.isNotBlank() }.joinToString("\n")
        fun action(choice: String, label: String): Notification.Action {
            val reply = Intent(ctx, ReplyReceiver::class.java).apply {
                action = choice
                data = Uri.parse("kloot://reply/$id")
                putExtra("label", suggestion)
            }
            val button = PendingIntent.getBroadcast(ctx, 0, reply,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT)
            return Notification.Action.Builder(null, label, button).apply {
                if (Build.VERSION.SDK_INT >= 31) setAuthenticationRequired(true)
            }.build()
        }
        val open = Intent(ctx, MainActivity::class.java).apply {
            data = Uri.parse("kloot://review/$id")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        val view = PendingIntent.getActivity(ctx, 0, open, PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_question)
            .setContentTitle(title).setContentText(question)
            .setStyle(Notification.BigTextStyle().bigText(details))
            .setContentIntent(view)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setLocalOnly(true).setAllowSystemGeneratedContextualActions(false)
            .setTimeoutAfter(remaining.coerceAtMost(45000L))
            .addAction(if (pending.command) Notification.Action.Builder(null, "Review", view).build()
                else action("accept", suggestion))
            .addAction(action("defer", "On laptop"))
            .build()
        manager.notify(id, ALERT, notification)
        // Some Wear OS builds present the card without playing the channel pattern.
        // Keep notification audio usage so platform vibration limits still apply.
        runCatching {
            val channel = manager.getNotificationChannel(CHANNEL)
            if (channel.importance >= NotificationManager.IMPORTANCE_DEFAULT &&
                channel.shouldVibrate() &&
                manager.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL &&
                ctx.getSystemService(AudioManager::class.java).ringerMode != AudioManager.RINGER_MODE_SILENT) {
                val effect = VibrationEffect.createWaveform(longArrayOf(0, 320, 160, 320), -1)
                val audio = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build()
                @Suppress("DEPRECATION")
                ctx.getSystemService(Vibrator::class.java).vibrate(effect, audio)
            }
        }
    }

class ReplyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.data?.lastPathSegment ?: return
        val choice = intent.action ?: return
        if (choice !in setOf("accept","defer")) return
        if (CloudInbox.restore(context,id)?.tag == id) {
            val pending = goAsync()
            CloudInbox.answer(context, id, choice) { pending.finish() }
        }
    }
}
