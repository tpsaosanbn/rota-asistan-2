package com.rota.assistant;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import java.util.Calendar;

public final class ReminderReceiver extends BroadcastReceiver {
    public static final String CHANNEL = "rota_reminders_v2";
    public static final String CHANNEL_NOTE_URGENT = "rota_notes_urgent_v5";

    @Override
    public void onReceive(Context context, Intent intent) {
        String title = intent.getStringExtra("title");
        if (title == null || title.trim().isEmpty()) {
            title = "Rota hatırlatması";
        }
        int planId = intent.getIntExtra("plan_id", 0);
        String repeat = intent.getStringExtra("repeat");
        int hour = intent.getIntExtra("hour", -1);
        int minute = intent.getIntExtra("minute", -1);
        boolean isNote = intent.getBooleanExtra("is_note", false);
        String noteId = intent.getStringExtra("note_id");

        if (isNote && noteId != null && !noteId.isEmpty()) {
            scheduleNextInDayNote(context, noteId, planId, title);
        } else if (ChatStorage.REPEAT_DAILY.equals(repeat) && planId != 0 && hour >= 0 && minute >= 0) {
            scheduleNextDailyOccurrence(context, planId, title, hour, minute);
        } else if (planId != 0) {
            ChatStorage.deletePlan(context, planId);
        }

        NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) return;

        ensureChannels(manager);
        String targetChannel = isNote ? CHANNEL_NOTE_URGENT : CHANNEL;

        Intent open = new Intent(context, MainActivity.class).putExtra("open_tab", 1);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(
                context,
                planId != 0 ? planId : 101,
                open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(context, targetChannel)
                : new Notification.Builder(context);

        Notification notification = builder
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle(isNote ? "📌 Önemli Not (Gün İçi Hatırlatma)"
                        : (ChatStorage.REPEAT_DAILY.equals(repeat) ? "🔁 Rota · Günlük Plan" : "⏰ Rota Hatırlatıyor"))
                .setContentText(title)
                .setStyle(new Notification.BigTextStyle().bigText(title))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setCategory(isNote ? Notification.CATEGORY_ALARM : Notification.CATEGORY_REMINDER)
                .build();

        manager.notify((int) (System.currentTimeMillis() & 0x7fffffff), notification);
    }

    private void ensureChannels(NotificationManager manager) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationChannel ch = new NotificationChannel(
                CHANNEL, "Rota Plan Hatırlatıcıları", NotificationManager.IMPORTANCE_HIGH);
        ch.setDescription("Zamanlanmış plan ve günlük tekrarlı hatırlatıcılar");
        ch.enableVibration(true);
        ch.setSound(
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build());
        manager.createNotificationChannel(ch);

        Uri alarmSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
        if (alarmSound == null) alarmSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
        if (alarmSound == null) alarmSound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);

        NotificationChannel urgentNote = new NotificationChannel(
                CHANNEL_NOTE_URGENT, "Önemli Notlar (Yüksek Sesli)", NotificationManager.IMPORTANCE_HIGH);
        urgentNote.setDescription("Gün içinde daha belirgin ve sesli çalan not hatırlatmaları");
        urgentNote.enableVibration(true);
        urgentNote.setVibrationPattern(new long[]{0, 450, 180, 450, 180, 650});
        urgentNote.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        urgentNote.setSound(
                alarmSound,
                new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build());
        manager.createNotificationChannel(urgentNote);
    }

    public static void scheduleExactPlanAlarm(Context context, ChatStorage.Plan plan) {
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) return;

        Intent i = new Intent(context, ReminderReceiver.class)
                .putExtra("title", plan.title)
                .putExtra("plan_id", plan.id)
                .putExtra("repeat", plan.repeat)
                .putExtra("hour", plan.hour)
                .putExtra("minute", plan.minute)
                .putExtra("is_note", false);
        PendingIntent pi = PendingIntent.getBroadcast(
                context, plan.id, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        try {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, plan.at, pi);
        } catch (Exception ignored) {}
    }

    public static void scheduleNoteReminder(Context context, ChatStorage.Note note, long triggerAt) {
        if (note == null || note.reminderId == 0) return;
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) return;

        Intent i = new Intent(context, ReminderReceiver.class)
                .putExtra("title", note.text)
                .putExtra("plan_id", note.reminderId)
                .putExtra("is_note", true)
                .putExtra("note_id", note.id);
        PendingIntent pi = PendingIntent.getBroadcast(
                context, note.reminderId, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        try {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi);
        } catch (Exception ignored) {}
    }

    private static void scheduleNextDailyOccurrence(Context context, int id, String title, int hour, int minute) {
        Calendar cal = Calendar.getInstance();
        cal.add(Calendar.DAY_OF_YEAR, 1);
        cal.set(Calendar.HOUR_OF_DAY, hour);
        cal.set(Calendar.MINUTE, minute);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        long nextAt = cal.getTimeInMillis();
        ChatStorage.Plan nextPlan = new ChatStorage.Plan(id, title, nextAt, ChatStorage.REPEAT_DAILY, hour, minute);
        ChatStorage.addOrUpdatePlan(context, nextPlan);
        scheduleExactPlanAlarm(context, nextPlan);
    }

    private static void scheduleNextInDayNote(Context context, String noteId, int remId, String title) {
        Calendar cal = Calendar.getInstance();
        cal.add(Calendar.HOUR_OF_DAY, 3);
        int h = cal.get(Calendar.HOUR_OF_DAY);
        if (h >= 22 || h < 8) {
            if (h >= 22) cal.add(Calendar.DAY_OF_YEAR, 1);
            cal.set(Calendar.HOUR_OF_DAY, 9);
            cal.set(Calendar.MINUTE, 0);
        }
        long nextAt = cal.getTimeInMillis();
        ChatStorage.updateNoteSchedule(context, noteId, true, remId, nextAt);
        ChatStorage.Note dummy = new ChatStorage.Note(noteId, title, 0L, remId, true, nextAt);
        scheduleNoteReminder(context, dummy, nextAt);
    }
}
