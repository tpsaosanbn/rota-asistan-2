package com.rota.assistant;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import java.util.Calendar;
import java.util.List;

/** Resumes optional services and restores one-shot/daily plans & urgent note alarms after reboot. */
public final class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (SecureKeyStore.isWakeEnabled(context)
                && context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            WakeWordService.startService(context);
        }
        if (SecureKeyStore.isFloatingOrbEnabled(context)) {
            FloatingOrbService.startService(context);
        }

        long now = System.currentTimeMillis();
        List<ChatStorage.Plan> plans = ChatStorage.loadPlans(context);
        for (ChatStorage.Plan p : plans) {
            if (p.isDaily() && p.at <= now + 5000) {
                Calendar cal = Calendar.getInstance();
                cal.set(Calendar.HOUR_OF_DAY, p.hour);
                cal.set(Calendar.MINUTE, p.minute);
                cal.set(Calendar.SECOND, 0);
                cal.set(Calendar.MILLISECOND, 0);
                if (cal.getTimeInMillis() <= now + 5000) {
                    cal.add(Calendar.DAY_OF_YEAR, 1);
                }
                ChatStorage.Plan rolled = new ChatStorage.Plan(
                        p.id, p.title, cal.getTimeInMillis(), ChatStorage.REPEAT_DAILY, p.hour, p.minute);
                ChatStorage.addOrUpdatePlan(context, rolled);
                ReminderReceiver.scheduleExactPlanAlarm(context, rolled);
            } else if (p.at > now + 5000) {
                ReminderReceiver.scheduleExactPlanAlarm(context, p);
            }
        }

        for (ChatStorage.Note n : ChatStorage.loadNotes(context)) {
            if (n.urgentInDay && n.reminderId != 0 && n.nextRemindAt > now + 5000) {
                ReminderReceiver.scheduleNoteReminder(context, n, n.nextRemindAt);
            }
        }
    }
}
