package com.rota.assistant;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Quick Settings tile to summon Rota AI overlay over any screen with zero background battery drain. */
public final class RotaTileService extends TileService {
    @Override
    public void onStartListening() {
        super.onStartListening();
        Tile t = getQsTile();
        if (t != null) {
            t.setState(Tile.STATE_INACTIVE);
            t.setLabel("Rota AI");
            t.updateTile();
        }
    }

    @Override
    public void onClick() {
        super.onClick();
        RotaAccessibilityService acc = RotaAccessibilityService.getInstance();
        if (acc != null) {
            acc.captureScreenForAssistant(null);
        }
        Intent i = new Intent(this, AssistOverlayActivity.class)
                .putExtra(WakeWordService.EXTRA_WAKE_TRIGGERED, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        if (Build.VERSION.SDK_INT >= 34) {
            PendingIntent pi = PendingIntent.getActivity(
                    this, 88, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            startActivityAndCollapse(pi);
        } else {
            startActivityAndCollapse(i);
        }
    }
}
