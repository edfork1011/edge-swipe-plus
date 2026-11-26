package me.edfork.ohoplus.tile

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import me.edfork.ohoplus.provider.ConfigProvider

class OhoQsTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        val current = ConfigProvider.loadConfig(this)
        ConfigProvider.saveConfig(this, current.copy(enabled = !current.enabled))
        refreshTile()
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val enabled = ConfigProvider.loadConfig(this).enabled
        tile.state = if (enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }
}
