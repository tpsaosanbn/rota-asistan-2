package com.rota.assistant;

import android.Manifest;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import java.util.List;

/** Resumes WakeWordService and restores scheduled reminders after device reboot. */
public final class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (SecureKeyStore.isWakeEnabled(context)
                && context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            WakeWordService.startService(context);
        }

        // Reschedule future reminders
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) return;

        long now = System.currentTimeMillis();
        List<ChatStorage.Plan> plans = ChatStorage.loadPlans(context);
        for (ChatStorage.Plan p : plans) {
            if (p.at <= now + 5000) continue;
            Intent i = new Intent(context, ReminderReceiver.class)
                    .putExtra("title", p.title)
                    .putExtra("plan_id", p.id);
            PendingIntent pi = PendingIntent.getBroadcast(
                    context,
                    p.id,
                    i,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            try {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, p.at, pi);
            } catch (Exception ignored) {}
        }
    }
}
