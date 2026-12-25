package dev.bavon.orbit

import android.app.NotificationManager
import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.tasks.await
import org.json.JSONObject
import kotlin.time.Duration.Companion.milliseconds

internal class Question(val id: String, val data: JSONObject, val expires: Long, val client: String) {
    val tag = if (client.isEmpty()) id else "$client.$id"
    val answer = CompletableDeferred<String>()
    val command = data.has("shell")
}

internal object InboxState {
    val active = MutableStateFlow<Question?>(null)
    val last = MutableStateFlow("")
}

class CloudMessages : FirebaseMessagingService() {
    override fun onNewToken(token: String) = CloudInbox.register(applicationContext)
    override fun onMessageReceived(message: RemoteMessage) {
        message.data["dismiss"]?.let {
            CloudInbox.dismiss(applicationContext, message.data["client"].orEmpty(), it)
            return
        }
        val packet = message.data["kloot"] ?: message.data["wrapUp"] ?: return
        CloudInbox.receive(applicationContext, message.data["client"].orEmpty(), packet)
    }
}

internal object CloudInbox {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val status = MutableStateFlow("")
    private fun prefs(c: Context) = c.getSharedPreferences("cloud", Context.MODE_PRIVATE)
    private val pending = linkedMapOf<String,Question>()
    private fun clientInfo(c: Context, client: String): List<String> {
        require(client.matches(Regex("[a-f0-9]{32}")))
        val info = File(c.filesDir,"client-$client").readLines()
        require(info.size == 2 && info.first().matches(Regex("[A-Za-z0-9._-]{1,32}")))
        return info
    }
    @Synchronized private fun envelope(c: Context, client: String = ""): CloudEnvelope {
        if (client.isNotEmpty()) return CloudEnvelope(clientInfo(c,client)[1])
        val keyFile = File(c.filesDir, "cloud.key")
        if (!keyFile.exists()) {
            val legacy = File(c.filesDir, "pairing.txt")
            val key = if (legacy.exists()) legacy.readLines()[1] else {
                val bytes = ByteArray(32)
                java.security.SecureRandom().nextBytes(bytes)
                java.util.Base64.getEncoder().encodeToString(bytes)
            }
            CloudEnvelope(key)
            val temp = File(c.filesDir, "cloud.key.tmp")
            temp.writeText(key)
            check(temp.renameTo(keyFile))
        }
        return CloudEnvelope(keyFile.readText())
    }

    fun register(c: Context) {
        if (FirebaseApp.getApps(c).isEmpty()) return
        status.value = "Connecting to cloud"
        scope.launch {
            runCatching {
                val enc = envelope(c)
                val auth = FirebaseAuth.getInstance()
                val user = auth.currentUser ?: auth.signInAnonymously().await().user!!
                File(c.filesDir, "cloud-uid.txt").writeText(user.uid)
                val token = FirebaseMessaging.getInstance().token.await()
                FirebaseFirestore.getInstance().collection("watches").document(user.uid)
                    .set(mapOf("sealed" to enc.seal("token", token))).await()
                val clients = c.filesDir.list().orEmpty().filter { it.matches(Regex("client-[a-f0-9]{32}")) }
                for (file in clients) {
                    val client = file.removePrefix("client-")
                    val key = runCatching { envelope(c,client) }.getOrNull() ?: continue
                    FirebaseFirestore.getInstance().document("watches/${user.uid}/clients/$client")
                        .set(mapOf("sealed" to key.seal("token",token))).await()
                }
            }.onSuccess { status.value = "Cloud ready" }
                .onFailure { status.value = "Cloud setup pending" }
        }
    }

    private fun decode(c: Context, client: String, packet: String): Question {
        val (id, time, body) = envelope(c,client).open("question", packet).split('|', limit = 3)
        require(UUID.fromString(id).toString() == id)
        val expiry = time.toLong()
        require(expiry - System.currentTimeMillis() in 1..RequestWindow.WITH_CLOCK_SKEW.toMillis())
        val data = JSONObject(body)
        if (data.has("shell")) {
            require(data.getString("shell") in setOf("Bash","PowerShell"))
            require(data.getString("command").matches(Regex("[ -~]{1,64}")))
            require(data.getString("directory").matches(Regex("[ -~]{1,120}")))
        } else {
            require(data.getString("question").isNotBlank())
            if (data.has("options")) {
                val options = data.getJSONArray("options")
                if (data.optBoolean("wrapUp")) require(options.length() in 1..4)
                else require(options.length() >= 2)
                for (i in 0 until options.length()) {
                    require(options.getJSONObject(i).getString("label").isNotBlank())
                }
            } else require(data.getString("suggestion").isNotBlank())
        }
        data.put("computer", if (client.isEmpty()) "Legacy" else clientInfo(c,client)[0])
        return Question(id, data, expiry, client)
    }

    private fun track(c: Context, q: Question) {
        scope.launch {
            delay((q.expires - System.currentTimeMillis()).coerceAtLeast(0).milliseconds)
            clear(c, q)
        }
    }

    // Remember dismissals too, since FCM can deliver them before the question.
    private fun remember(c: Context, id: String, expires: Long, packet: String? = null) {
        val saved = prefs(c)
        val seen = saved.getStringSet("seen", emptySet()).orEmpty()
        val recent = seen.filter { saved.getLong(it, 0) > System.currentTimeMillis() }
        val edit = saved.edit()
        (seen - recent.toSet()).forEach { edit.remove(it) }
        if (packet != null) edit.putString("packet:$id", packet)
        edit.putStringSet("seen", recent.toSet() + id).putLong(id,expires).commit()
    }

    @Synchronized fun dismiss(c: Context, client: String, packet: String) {
        val (id, expires) = runCatching {
            val (key, time) = envelope(c,client).open("dismiss", packet).split('|', limit = 2)
            require(UUID.fromString(key).toString() == key)
            val end = time.toLong()
            require(end - System.currentTimeMillis() in 1..RequestWindow.WITH_CLOCK_SKEW.toMillis())
            key to end
        }.getOrNull() ?: return
        val tag = if (client.isEmpty()) id else "$client.$id"
        remember(c,tag,expires)
        val q = restore(c,tag)
        if (q != null) {
            q.answer.complete("dismiss")
            clear(c,q)
            InboxState.last.value = "Closed on laptop"
        } else {
            c.getSystemService(NotificationManager::class.java).cancel(tag,1)
        }
    }

    @Synchronized fun receive(c: Context, client: String, packet: String) {
        val q = runCatching { decode(c,client,packet) }.getOrNull() ?: return
        if (q.tag in prefs(c).getStringSet("seen", emptySet()).orEmpty()) return
        remember(c,q.tag,q.expires,packet)
        pending[q.tag] = q
        InboxState.active.compareAndSet(null, q)
        track(c,q)
        runCatching { showQuestion(c, q) }.onFailure { clear(c,q) }
    }

    @Synchronized fun restore(c: Context, tag: String? = null): Question? {
        val saved = prefs(c)
        for (key in saved.all.keys.filter { it.startsWith("packet:") }) {
            val name = key.removePrefix("packet:")
            if (pending.containsKey(name)) continue
            val q = runCatching { decode(c,name.substringBefore('.',""),saved.getString(key,null)!!) }.getOrNull()
            if (q == null || q.tag != name) saved.edit().remove(key).apply()
            else { pending[name] = q; track(c,q) }
        }
        return if (tag != null) pending[tag] else pending.values.firstOrNull()
    }

    @Synchronized fun select(c: Context, tag: String?) {
        InboxState.active.value = restore(c,tag)
    }

    @Synchronized private fun clear(c: Context, q: Question) {
        if (pending.remove(q.tag) !== q) return
        InboxState.active.compareAndSet(q,null)
        prefs(c).edit().remove("packet:${q.tag}").commit()
        c.getSystemService(NotificationManager::class.java).cancel(q.tag,1)
    }

    @Synchronized fun answer(c: Context, id: String, choice: String, finished: () -> Unit = {}) {
        val q = restore(c,id)
        val options = q?.data?.optJSONArray("options")
        val valid = when {
            q?.command == true -> choice in listOf("allow-once","deny","defer")
            options != null -> choice == "defer" || (0 until options.length()).any { choice == "pick-$it" }
            else -> choice == "accept" || choice == "defer"
        }
        if (q == null || q.tag != id || System.currentTimeMillis() >= q.expires ||
            !valid || c.getSystemService(android.app.KeyguardManager::class.java).isDeviceLocked ||
            !q.answer.complete(choice)) {
            finished()
            return
        }
        scope.launch {
            try {
                val uid = FirebaseAuth.getInstance().currentUser!!.uid
                val value = envelope(c,q.client).seal("reply", "${q.id}|$choice")
                val path = if (q.client.isEmpty()) "watches/$uid/replies/latest"
                    else "watches/$uid/clients/${q.client}/replies/${q.id}"
                withTimeout(8000.milliseconds) {
                    FirebaseFirestore.getInstance().document(path)
                        .set(mapOf("sealed" to value)).await()
                }
                InboxState.last.value = "Reply sent"
            } catch (_: Exception) {
                InboxState.last.value = "Check laptop"
            } finally {
                try { clear(c,q) } finally { finished() }
            }
        }
    }
}
