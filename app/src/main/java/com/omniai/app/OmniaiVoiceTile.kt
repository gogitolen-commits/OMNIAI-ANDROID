package com.omniai.app

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi

/** Explicit user tap, no background microphone, no automatic action on tile binding. */
@RequiresApi(24)
class OmniaiVoiceTile : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            label = "OMNIAI vocal"
            state = Tile.STATE_INACTIVE
            if (Build.VERSION.SDK_INT >= 29) subtitle = "Ouvrir pour parler"
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        if (isLocked || isDeviceLocked(this)) unlockAndRun { openVoice() }
        else openVoice()
    }

    @Suppress("DEPRECATION")
    private fun openVoice() {
        if (isDeviceLocked(this)) return
        val intent = Intent(this, VoiceToolActivity::class.java)
            .putExtra("voice_home", true)
            .putExtra("voice_tile", true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 47, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        } else startActivityAndCollapse(intent)
    }
}
