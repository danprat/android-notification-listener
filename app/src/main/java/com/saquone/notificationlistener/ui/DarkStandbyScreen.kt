package com.saquone.notificationlistener.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

/**
 * Layar Siaga Gelap — fallback mandiri tanpa charger & tanpa ADB.
 *
 * Menjaga jendela tetap menyala (`FLAG_KEEP_SCREEN_ON`) pada kecerahan minimum (~1%) dengan latar
 * hitam pekat `#000000`, sehingga Android/OEM tidak pernah masuk Deep Doze dan Google Play Services
 * tidak mengirim *doze bit* ke server FCM (penting untuk aplikasi merchant yang push-nya
 * `priority=NORMAL` seperti Mitra Bukalapak).
 *
 * Posisi teks bergeser perlahan tiap menit untuk menghindari burn-in pada layar OLED. Ketuk 2x
 * atau tekan Kembali untuk keluar dan memulihkan kecerahan normal.
 */
@Composable
fun DarkStandbyScreen(state: UiState, onExit: () -> Unit) {
  val context = LocalContext.current
  val view = LocalView.current

  DisposableEffect(view) {
    val window = context.findActivity()?.window
    val previousBrightness = window?.attributes?.screenBrightness ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
    val insetsController = window?.let { WindowCompat.getInsetsController(it, view) }

    if (window != null) {
      window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
      window.attributes =
        WindowManager.LayoutParams().apply {
          copyFrom(window.attributes)
          screenBrightness = MIN_BRIGHTNESS
        }
    }
    insetsController?.apply {
      systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
      hide(WindowInsetsCompat.Type.systemBars())
    }

    onDispose {
      if (window != null) {
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes =
          WindowManager.LayoutParams().apply {
            copyFrom(window.attributes)
            screenBrightness = previousBrightness
          }
      }
      insetsController?.show(WindowInsetsCompat.Type.systemBars())
    }
  }

  var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
  var shiftStep by remember { mutableIntStateOf(0) }

  LaunchedEffect(Unit) {
    while (true) {
      delay(CLOCK_TICK_MS)
      nowMillis = System.currentTimeMillis()
      shiftStep = (shiftStep + 1) % SHIFT_OFFSETS.size
    }
  }

  val (dx, dy) = SHIFT_OFFSETS[shiftStep]
  val lastPayment = state.events.firstOrNull { it.amount != null }

  Box(
    modifier =
      Modifier.fillMaxSize()
        .background(Color.Black)
        .pointerInput(Unit) { detectTapGestures(onDoubleTap = { onExit() }) }
        .padding(32.dp),
    contentAlignment = Alignment.Center,
  ) {
    Column(
      modifier = Modifier.offset(x = dx.dp, y = dy.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Text(
        text = CLOCK_FORMAT.format(Date(nowMillis)),
        style = MaterialTheme.typography.displayMedium,
        color = DIM_PRIMARY,
      )
      Text(
        text = "Mode Siaga · Layar Gelap",
        style = MaterialTheme.typography.titleSmall,
        color = DIM_SECONDARY,
      )
      Text(
        text =
          buildString {
            append(if (state.listenerEnabled) "Listener aktif" else "Listener mati")
            append(" · ")
            append("${state.watchedCount} aplikasi")
            if (state.pendingCount > 0) {
              append(" · ${state.pendingCount} tertunda")
            }
          },
        style = MaterialTheme.typography.bodySmall,
        color = DIM_SECONDARY,
        textAlign = TextAlign.Center,
      )
      if (lastPayment?.amount != null) {
        val statusLabel = if (lastPayment.verified) "terverifikasi" else lastPayment.status
        Text(
          text =
            "Terakhir: Rp %,d · %s (%s)".format(
              lastPayment.amount,
              statusLabel,
              CLOCK_FORMAT.format(Date(lastPayment.postedAt)),
            ),
          style = MaterialTheme.typography.bodySmall,
          color = DIM_TERTIARY,
          textAlign = TextAlign.Center,
        )
      }
    }

    Text(
      text = "Ketuk 2x untuk keluar",
      style = MaterialTheme.typography.labelSmall,
      color = DIM_TERTIARY,
      modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp),
    )
  }
}

private tailrec fun Context.findActivity(): Activity? =
  when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
  }

private const val MIN_BRIGHTNESS = 0.01f
private const val CLOCK_TICK_MS = 30_000L
private val DIM_PRIMARY = Color(0xFF5A5A5A)
private val DIM_SECONDARY = Color(0xFF424242)
private val DIM_TERTIARY = Color(0xFF303030)
private val CLOCK_FORMAT = SimpleDateFormat("HH:mm", Locale.forLanguageTag("id-ID"))
private val SHIFT_OFFSETS = listOf(0 to 0, 12 to -16, -14 to -8, 10 to 14, -12 to 12, 0 to -12)
