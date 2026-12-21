package dev.bavon.orbit

import android.app.*
import android.content.*
import android.net.Uri
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.VibrationEffect
import android.os.Vibrator



private const val CHANNEL = "questions"
private const val ALERT = 1
private val Context.manager get() = getSystemService(NotificationManager::class.java)
internal fun showQuestion(ctx: Context, pending: Question) {
        val id = pending.tag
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


        val open = Intent(ctx, MainActivity::class.java).apply {
            data = Uri.parse("kloot://review/$id")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        val view = PendingIntent.getActivity(ctx, 0, open, PendingIntent.FLAG_IMMUTABLE)
        // Never put shell, directory, arguments or project into notification extras.
        val text = if (pending.command) "Review a command" else pending.data.getString("question")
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
            .setTimeoutAfter(remaining)
            .addAction(Notification.Action.Builder(null, "Review", view).build())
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
