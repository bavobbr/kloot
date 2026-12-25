package dev.bavon.orbit

import android.app.*
import android.content.*
import android.net.Uri
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

private fun doublePulse(pulse: Duration, pause: Duration) =
    longArrayOf(0L, pulse.inWholeMilliseconds, pause.inWholeMilliseconds, pulse.inWholeMilliseconds)



private const val CHANNEL = "questions"
private const val ALERT = 1
private val Context.manager get() = getSystemService(NotificationManager::class.java)

// Keep the full set together. Never offer a subset or shorten a label.
private fun Question.quickChoices(): Map<String, String> {
    if (data.optBoolean("wrapUp")) return emptyMap()
    if (command || Build.VERSION.SDK_INT < 31 || data.getString("question").length > 120) return emptyMap()
    val options = data.optJSONArray("options") ?: return emptyMap()
    if (options.length() !in 2..3) return emptyMap()
    val actions = linkedMapOf<String, String>()
    val labels = mutableSetOf("on laptop", "open app", "block", "review")
    for (i in 0 until options.length()) {
        val option = options.getJSONObject(i)
        val label = option.getString("label")
        if (label.length > 20 || label.any { it.isISOControl() } ||
            option.optString("description").length > 80 || !labels.add(label.lowercase())) return emptyMap()
        actions["pick-$i"] = if (option.optBoolean("recommended")) "★ $label" else label
    }
    if (options.length() == 2) actions["defer"] = "On laptop"
    return actions
}

class QuickAnswerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val path = intent.data?.pathSegments ?: return
        if (path.size != 2) return
        val (tag, choice) = path
        val app = context.applicationContext
        val question = CloudInbox.restore(app, tag) ?: return
        if (choice !in question.quickChoices()) return
        val result = goAsync()
        CloudInbox.answer(app, tag, choice) { result.finish() }
    }
}

internal fun showQuestion(ctx: Context, pending: Question) {
        val id = pending.tag
        val remainingMillis = pending.expires - System.currentTimeMillis()
        check(remainingMillis > 0)
        val manager = ctx.manager
        check(manager.areNotificationsEnabled())
        manager.createNotificationChannel(NotificationChannel(
            CHANNEL, "Claude questions", NotificationManager.IMPORTANCE_HIGH
        ).apply {
            setSound(null, null)
            enableVibration(true)
            vibrationPattern = doublePulse(170.milliseconds, 100.milliseconds)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        })
        check(manager.getNotificationChannel(CHANNEL).importance != NotificationManager.IMPORTANCE_NONE)


        val open = Intent(ctx, MainActivity::class.java).apply {
            data = Uri.parse("kloot://review/$id")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        val view = PendingIntent.getActivity(ctx, 0, open, PendingIntent.FLAG_IMMUTABLE)
        // Never put shell, directory, arguments or project into notification extras.
        val text = when {
            pending.command -> "Review a command"
            pending.data.optBoolean("wrapUp") -> "Review a follow-up question"
            else -> pending.data.getString("question")
        }
        val redacted = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_question)
            .setContentTitle("Kloot").setContentText("Review a pending request")
            .setLocalOnly(true).build()
        val notification = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_question)
            .setContentTitle("Kloot").setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setPublicVersion(redacted)
            .setContentIntent(view)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setLocalOnly(true).setAllowSystemGeneratedContextualActions(false)
            .setTimeoutAfter(remainingMillis)
        val choices = pending.quickChoices()
        if (choices.isEmpty() || Build.VERSION.SDK_INT < 31) {
            notification.addAction(Notification.Action.Builder(null, "Review", view).build())
        } else {
            for ((choice, label) in choices) {
                val intent = Intent(ctx, QuickAnswerReceiver::class.java).apply {
                    data = Uri.Builder().scheme("kloot").authority("answer")
                        .appendPath(id).appendPath(choice).build()
                }
                val reply = PendingIntent.getBroadcast(ctx, 0, intent, PendingIntent.FLAG_IMMUTABLE)
                notification.addAction(Notification.Action.Builder(null, label, reply)
                    .setAuthenticationRequired(true).build())
            }
        }
        manager.notify(id, ALERT, notification.build())
        // Some Wear OS builds present the card without playing the channel pattern.
        // Keep notification audio usage so platform vibration limits still apply.
        runCatching {
            val channel = manager.getNotificationChannel(CHANNEL)
            if (channel.importance >= NotificationManager.IMPORTANCE_DEFAULT &&
                channel.shouldVibrate() &&
                manager.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL &&
                ctx.getSystemService(AudioManager::class.java).ringerMode != AudioManager.RINGER_MODE_SILENT) {
                val effect = VibrationEffect.createWaveform(doublePulse(320.milliseconds, 160.milliseconds), -1)
                val audio = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build()
                @Suppress("DEPRECATION")
                ctx.getSystemService(Vibrator::class.java).vibrate(effect, audio)
            }
        }
    }
