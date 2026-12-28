package ru.nighttimer.app

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

fun formatMs(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return String.format("%02d:%02d:%02d", h, m, s)
}

fun resolveRingtoneName(context: Context, uri: Uri?): String {
    return try {
        val ring = if (uri != null) RingtoneManager(context).getRingtone(uri) else null
        ring?.getTitle(context) ?: "Системный сигнал по умолчанию"
    } catch (e: Exception) {
        "Системный сигнал по умолчанию"
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { TimerScreen() }
    }
}

@Composable
fun TimerScreen() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("timer", Context.MODE_PRIVATE) }

    var state by remember { mutableStateOf(TimerService.STATE_IDLE) }
    var remaining by remember { mutableStateOf(0L) }
    var hours by remember { mutableStateOf(5) }
    var minutes by remember { mutableStateOf(0) }

    var ringtoneName by remember {
        mutableStateOf(resolveRingtoneName(context, prefs.getString("ringtone", null)?.let(Uri::parse)))
    }

    // Получение состояния таймера от сервиса
    DisposableEffect(Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                remaining = intent.getLongExtra(TimerService.EXTRA_REMAINING, 0)
                state = intent.getStringExtra(TimerService.EXTRA_STATE) ?: TimerService.STATE_IDLE
            }
        }
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter(TimerService.ACTION_STATE),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        onDispose { context.unregisterReceiver(receiver) }
    }

    // Обновление разрешения на поверхостное окно при возврате в приложение
    var canDraw by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) canDraw = Settings.canDrawOverlays(context)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Разрешение на уведомления (Android 13+)
    val notifPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // ── Выбор сигнала из звуков телефона ──
    val ringtonePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uri: Uri? = if (Build.VERSION.SDK_INT >= 33) {
            result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
        }
        if (uri != null) {
            prefs.edit().putString("ringtone", uri.toString()).apply()
            ringtoneName = resolveRingtoneName(context, uri)
        }
    }

    fun sendServiceAction(action: String) {
        val intent = Intent(context, TimerService::class.java).apply {
            this.action = action
            if (action == TimerService.ACTION_START) {
                val totalMs = ((hours * 60L) + minutes) * 60_000L
                putExtra(TimerService.EXTRA_DURATION, totalMs)
            }
        }
        ContextCompat.startForegroundService(context, intent)
    }

    // ── Интерфейс приложения ──
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF0F172A), Color(0xFF1E293B))
                )
            )
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = "Рекуррентный таймер",
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            modifier = Modifier.padding(top = 16.dp)
        )

        // Циферблат
        Card(
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(24.dp).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = if (state == TimerService.STATE_IDLE)
                        String.format("%02d:%02d:00", hours, minutes)
                    else
                        formatMs(remaining),
                    fontSize = 48.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = if (state == TimerService.STATE_RUNNING) Color(0xFF38BDF8) else Color.White,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = when (state) {
                        TimerService.STATE_RUNNING -> "Идёт отсчёт (с автоповтором)"
                        TimerService.STATE_PAUSED -> "На паузе"
                        else -> "Готов к запуску"
                    },
                    color = Color(0xFF94A3B8),
                    fontSize = 14.sp
                )
            }
        }

        // Настройка времени (доступна когда таймер остановлен)
        if (state == TimerService.STATE_IDLE) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedTextField(
                    value = hours.toString(),
                    onValueChange = { v -> hours = v.filter { it.isDigit() }.toIntOrNull()?.coerceIn(0, 23) ?: 0 },
                    label = { Text("Часы", color = Color(0xFF94A3B8)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    ),
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = minutes.toString(),
                    onValueChange = { v -> minutes = v.filter { it.isDigit() }.toIntOrNull()?.coerceIn(0, 59) ?: 0 },
                    label = { Text("Минуты", color = Color(0xFF94A3B8)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    ),
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Выбор мелодии и разрешение поверхостного окна
        Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = {
                    val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
                        putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_NOTIFICATION)
                        putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                    }
                    ringtonePicker.launch(intent)
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Сигнал: $ringtoneName", color = Color.White, maxLines = 1)
            }

            if (!canDraw) {
                Button(
                    onClick = {
                        val intent = Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:${context.packageName}")
                        )
                        context.startActivity(intent)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF59E0B)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Разрешить плавающее окно", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            }
        }

        // Кнопки управления
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)
        ) {
            if (state != TimerService.STATE_RUNNING) {
                Button(
                    onClick = {
                        if (hours > 0 || minutes > 0) sendServiceAction(TimerService.ACTION_START)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF22C55E)),
                    modifier = Modifier.weight(1f).height(54.dp)
                ) {
                    Text(
                        text = if (state == TimerService.STATE_PAUSED) "Продолжить" else "Старт",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.Black
                    )
                }
            } else {
                Button(
                    onClick = { sendServiceAction(TimerService.ACTION_PAUSE) },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEAB308)),
                    modifier = Modifier.weight(1f).height(54.dp)
                ) {
                    Text("Пауза", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.Black)
                }
            }

            if (state != TimerService.STATE_IDLE) {
                Button(
                    onClick = { sendServiceAction(TimerService.ACTION_STOP) },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444)),
                    modifier = Modifier.weight(1f).height(54.dp)
                ) {
                    Text("Стоп", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
            }
        }
    }
}
