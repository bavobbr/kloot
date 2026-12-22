package dev.bavon.orbit

import android.os.Bundle

import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontFamily
import android.view.WindowManager
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.*


class MainActivity : ComponentActivity() {
    private fun allowScreenshots(allowed: Boolean) {
        if (allowed) window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val settings = getSharedPreferences("settings", MODE_PRIVATE)
        val initial = settings.getBoolean("allowScreenshots", false)
        allowScreenshots(initial)
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        }

        CloudInbox.select(applicationContext, intent.data?.lastPathSegment)
        CloudInbox.register(applicationContext)
        setContent {
            MaterialTheme {
                var showSettings by rememberSaveable { mutableStateOf(false) }
                var allowed by remember { mutableStateOf(initial) }
                if (showSettings) {
                    BackHandler { showSettings = false }
                    ScreenshotSettings(allowed, { enabled ->
                        allowScreenshots(enabled)
                        settings.edit().putBoolean("allowScreenshots", enabled).apply()
                        allowed = enabled
                    }, { showSettings = false })
                } else {
                    Inbox { showSettings = true }
                }
            }
        }
    }
}

@Composable
private fun ScreenshotSettings(allowed: Boolean, change: (Boolean) -> Unit, close: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        Column(Modifier.fillMaxWidth(.80f).verticalScroll(rememberScrollState()).padding(vertical = 36.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Settings", color = Color.White, fontSize = 17.sp)
            ToggleChip(
                checked = allowed,
                onCheckedChange = change,
                label = { Text("Allow screenshots", fontSize = 13.sp) },
                toggleControl = { Switch(checked = allowed) },
                modifier = Modifier.fillMaxWidth()
            )
            Text("When on, screenshots and recordings can include questions and commands.",
                color = Color.LightGray, fontSize = 12.sp, textAlign = TextAlign.Center)
            Chip(onClick = close, label = { Text("Done") })
        }
    }
}

@Composable
private fun SettingsButton(open: () -> Unit) {
    Chip(onClick = open, label = { Text("Settings") }, colors = ChipDefaults.secondaryChipColors())
}

@Composable
private fun Inbox(openSettings: () -> Unit) {
    val mint = Color(0xFF81F1CF)
    val pending by InboxState.active.collectAsState()

    val last by InboxState.last.collectAsState()
    val cloud by CloudInbox.status.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val current = pending
    val q = current?.data

    fun reply(choice: String) {
        current?.let { CloudInbox.answer(context, it.tag, choice) }
    }
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        key(current?.tag) {
        Column(Modifier.fillMaxWidth(.77f).verticalScroll(rememberScrollState())
            .padding(vertical = if (current != null) 44.dp else 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)) {

            Text(q?.getString("computer") ?: "KLOOT",
                color = mint, fontSize = 11.sp, letterSpacing = 1.sp)
            if (current?.command == true) {
                val data = current.data
                Text("Run " + data.getString("shell") + "?", fontSize = 16.sp, color = Color.White)
                Text(data.getString("directory"), color = Color.LightGray, fontSize = 12.sp,
                    textAlign = TextAlign.Center)
                Text(data.getString("command"), fontFamily = FontFamily.Monospace, color = Color.White,
                    fontSize = 15.sp, textAlign = TextAlign.Start, modifier = Modifier.fillMaxWidth())
                Button(onClick = { reply("allow-once") }, modifier = Modifier.fillMaxWidth().height(48.dp),
                    colors = ButtonDefaults.buttonColors(backgroundColor = mint)) {
                    Text("Allow once", color = Color.Black)
                }
                Button(onClick = { reply("deny") }, modifier = Modifier.fillMaxWidth().height(48.dp),
                    colors = ButtonDefaults.buttonColors(backgroundColor = Color(0xFF702C32))) {
                    Text("Deny", color = Color.White)
                }
                Button(onClick = { reply("defer") }, modifier = Modifier.fillMaxWidth().height(48.dp),
                    colors = ButtonDefaults.buttonColors(backgroundColor = Color(0xFF202729))) {
                    Text("On laptop", color = Color.White)
                }
                SettingsButton(openSettings)
                return@Column
            }
            q?.optString("project")?.takeIf { it.isNotBlank() }?.let {
                Text(it, color = Color.LightGray, fontSize = 12.sp, textAlign = TextAlign.Center)
            }
            Text(q?.getString("question") ?: "No pending questions", color = Color.White, fontSize = 16.sp,
                textAlign = TextAlign.Center)
            if (q != null) {
                val options = q.optJSONArray("options")
                // Older clients send only their suggested answer.
                repeat(options?.length() ?: 1) { i ->
                    val option = options?.getJSONObject(i)
                    val recommended = option?.optBoolean("recommended") ?: true
                    val foreground = if (recommended) Color.Black else Color.White
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                            .background(if (recommended) Color(0xFF75E8A6) else Color(0xFF303940))
                            .clickable(role = androidx.compose.ui.semantics.Role.Button) {
                                reply(if (option == null) "accept" else "pick-$i")
                            }
                            .heightIn(min = 48.dp).padding(horizontal = 10.dp, vertical = 7.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        if (recommended) Text("Recommended", color = foreground, fontSize = 11.sp)
                        Text(option?.getString("label") ?: q.getString("suggestion"),
                            color = foreground, fontSize = 15.sp, textAlign = TextAlign.Center)
                        (option ?: q).optString("description").takeIf { it.isNotBlank() }?.let {
                            Text(it, color = foreground.copy(alpha = .85f), fontSize = 12.sp,
                                textAlign = TextAlign.Center)
                        }
                    }
                }
                Button(onClick = { reply("defer") }, modifier = Modifier.fillMaxWidth(.86f).height(48.dp),
                    colors = ButtonDefaults.buttonColors(backgroundColor = Color(0xFF202729))) {
                    Text("On laptop", color = Color.White)
                }
            } else {
                if (cloud.isNotBlank()) Text(cloud, color = mint, fontSize = 12.sp)
                if (last.isNotEmpty()) Text(last, color = Color.LightGray, fontSize = 12.sp,
                    textAlign = TextAlign.Center)

            }
            SettingsButton(openSettings)
        }
        }
    }
}
