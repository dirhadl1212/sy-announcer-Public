package kr.sy.announcer.caller

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** 상단바를 내리면 보이는 빠른 설정 버튼 — 어느 화면에서든 한 번 눌러 기록 */
class MissedTile : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        show()
    }

    override fun onClick() {
        super.onClick()
        MissedLog.add(this)
        show()
    }

    private fun show() {
        val t = qsTile ?: return
        t.label = "못 받은 손님 +1"
        if (Build.VERSION.SDK_INT >= 29) t.subtitle = "오늘 ${MissedLog.today(this)}대"
        t.state = Tile.STATE_ACTIVE
        t.updateTile()
    }
}
