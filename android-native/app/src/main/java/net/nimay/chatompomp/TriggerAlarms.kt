package net.nimay.chatompomp

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.Calendar

/**
 * Fase 16d: tidstriggere skal treffe på minuttet, ikke innenfor et kvarters vindu.
 *
 * Hver rutine med `type = "time"` får en alarm på neste klokkeslett. Når
 * SCHEDULE_EXACT_ALARM er innvilget brukes setExactAndAllowWhileIdle; ellers faller
 * vi tilbake til en inexakt alarm (som WorkManager-sjekken fortsatt backer opp).
 */
object TriggerAlarms {
    const val ACTION = "net.nimay.chatompomp.EXACT_TRIGGER"
    private const val TAG = "OmpTriggerAlarm"
    private const val REQUEST_BASE = 4200

    fun canExact(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val manager = context.getSystemService(AlarmManager::class.java) ?: return false
        return manager.canScheduleExactAlarms()
    }

    /** Next time this trigger is due, strictly after [now]. */
    fun nextAt(trigger: Trigger, now: Long): Long? {
        if (trigger.type != "time") return null
        val calendar = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            set(Calendar.HOUR_OF_DAY, trigger.hour.coerceIn(0, 23))
            set(Calendar.MINUTE, trigger.minute.coerceIn(0, 59))
        }
        repeat(8) {
            val weekend = calendar.get(Calendar.DAY_OF_WEEK) == Calendar.SATURDAY ||
                calendar.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY
            if (calendar.timeInMillis > now && !(trigger.weekdays && weekend)) return calendar.timeInMillis
            calendar.add(Calendar.DAY_OF_YEAR, 1)
        }
        return null
    }

    fun rescheduleAll(context: Context) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val routines = runCatching { RoutineStore(context).load() }.getOrDefault(emptyList())
        val exact = canExact(context)
        for (routine in routines) {
            val at = nextAt(routine.trigger, System.currentTimeMillis()) ?: continue
            val pending = pending(context, routine.id)
            runCatching {
                if (exact) {
                    manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
                } else {
                    // Fallback: Android kan fortsatt velge å skyve alarmen noen minutter.
                    manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
                }
                Log.i(TAG, "planla ${routine.id} ${if (exact) "eksakt" else "inexakt"} på $at")
            }.onFailure { Log.w(TAG, "kunne ikke planlegge ${routine.id}: ${it.message}") }
        }
        // WorkManager-sjekken blir stående som sikkerhetsnett for sted/skift og for
        // enheter der eksakte alarmer er avslått.
        TriggerScheduler.schedule(context)
    }

    fun cancel(context: Context, routineId: String) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        runCatching { manager.cancel(pending(context, routineId)) }
    }

    private fun pending(context: Context, routineId: String): PendingIntent {
        val intent = Intent(context, TriggerAlarmReceiver::class.java).apply {
            action = ACTION
            putExtra("routineId", routineId)
        }
        return PendingIntent.getBroadcast(
            context,
            REQUEST_BASE + (routineId.hashCode() and 0xFFFF),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}

/** Mottar den eksakte alarmen og kjører den samme sjekken som den periodiske workeren. */
class TriggerAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TriggerAlarms.ACTION) return
        val routineId = intent.getStringExtra("routineId").orEmpty()
        Log.i("OmpTriggerAlarm", "alarm utløst for $routineId")
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                TriggerCheck.run(context)
            } finally {
                TriggerAlarms.rescheduleAll(context)
                pending.finish()
            }
        }
    }
}
