package com.lumenforge.elk.system

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.glance.Button
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.lumenforge.elk.MainActivity
import com.lumenforge.elk.ble.BlePermissionGuard
import com.lumenforge.elk.service.LumenForegroundService

class LumenQuickTileService : TileService() {
    override fun onStartListening() {
        qsTile?.apply {
            state = if (LumenForegroundService.liveInstance != null) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            label = "LumenForge"
            updateTile()
        }
    }

    override fun onClick() {
        val started = if (BlePermissionGuard.hasConnectPermission(this)) {
            val serviceIntent = Intent(this, LumenForegroundService::class.java)
                .setAction(LumenForegroundService.ACTION_TOGGLE_POWER)
            runCatching {
                ContextCompat.startForegroundService(this, serviceIntent)
                true
            }.getOrDefault(false)
        } else {
            false
        }

        if (!started) {
            val launch = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pi = PendingIntent.getActivity(this, 7, launch, PendingIntent.FLAG_IMMUTABLE)
                startActivityAndCollapse(pi)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(launch)
            }
        }
        onStartListening()
    }
}

private val KEY_WIDGET_ACTION = ActionParameters.Key<String>("action")
private val KEY_WIDGET_COLOR = ActionParameters.Key<Int>("color")

class WidgetCommandCallback : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        if (!BlePermissionGuard.hasConnectPermission(context)) {
            val launch = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launch)
            return
        }
        val action = parameters[KEY_WIDGET_ACTION] ?: LumenForegroundService.ACTION_TOGGLE_POWER
        val intent = Intent(context, LumenForegroundService::class.java).setAction(action)
        parameters[KEY_WIDGET_COLOR]?.let { intent.putExtra(LumenForegroundService.EXTRA_COLOR_HEX, it) }
        runCatching { ContextCompat.startForegroundService(context, intent) }
    }
}

class LumenGlanceWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent { WidgetUi() }
    }

    @Composable
    private fun WidgetUi() {
        Row(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(Color(0xFF14171F))
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Lumen",
                style = TextStyle(color = ColorProvider(Color.White))
            )
            Spacer(GlanceModifier.width(8.dp))
            Button(
                text = "Power",
                onClick = actionRunCallback<WidgetCommandCallback>(
                    actionParametersOf(KEY_WIDGET_ACTION to LumenForegroundService.ACTION_TOGGLE_POWER)
                )
            )
            Spacer(GlanceModifier.width(6.dp))
            Button(
                text = "Warm",
                onClick = actionRunCallback<WidgetCommandCallback>(
                    actionParametersOf(
                        KEY_WIDGET_ACTION to LumenForegroundService.ACTION_PRESET_COLOR,
                        KEY_WIDGET_COLOR to 0xFFB46B
                    )
                )
            )
            Spacer(GlanceModifier.width(6.dp))
            Button(
                text = "Cyber",
                onClick = actionRunCallback<WidgetCommandCallback>(
                    actionParametersOf(
                        KEY_WIDGET_ACTION to LumenForegroundService.ACTION_PRESET_COLOR,
                        KEY_WIDGET_COLOR to 0xFF0077
                    )
                )
            )
        }
    }
}

class LumenWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = LumenGlanceWidget()
}

data class OemBatteryGuidance(
    val manufacturer: String,
    val isAggressiveOem: Boolean,
    val isIgnoringOptimizations: Boolean,
    val instructions: String
)

object OemBatteryGuard {
    fun inspect(context: Context): OemBatteryGuidance {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val ignoring = pm.isIgnoringBatteryOptimizations(context.packageName)
        val mfg = Build.MANUFACTURER.orEmpty()
        val lower = mfg.lowercase()
        val (aggressive, guide) = when {
            lower.contains("samsung") -> true to
                "One UI may suspend background BLE after ~20 min: open Battery -> Background usage limits -> remove LumenForge from Sleeping & Deep sleeping apps."
            lower.contains("xiaomi") || lower.contains("redmi") || lower.contains("poco") -> true to
                "MIUI/HyperOS can terminate BLE after ~5 min screen-off: enable Autostart and set Battery Saver to 'No restrictions'."
            lower.contains("oneplus") || lower.contains("oppo") || lower.contains("realme") -> true to
                "OxygenOS/ColorOS restricts background BLE: allow Auto-launch and Foreground activity in App Battery Management."
            lower.contains("vivo") || lower.contains("huawei") || lower.contains("honor") -> true to
                "Enable Background Power Consumption / Protected App access for uninterrupted music sync."
            else -> false to "Standard Android Doze: setting Battery to 'Unrestricted' keeps screen-off music sync reliable."
        }
        return OemBatteryGuidance(mfg.ifBlank { "Android" }, aggressive, ignoring, guide)
    }

    fun openBatterySettings(context: Context) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
