package pl.angielski.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/** Wszystkie dane aplikacji zapisane na telefonie. */
class Store(context: Context) {
    private val p = context.getSharedPreferences("angielski", Context.MODE_PRIVATE)

    var apiKey: String
        get() = p.getString("apiKey", "") ?: ""
        set(v) = p.edit().putString("apiKey", v.trim()).apply()

    var model: String
        get() {
            val m = p.getString("model", DEFAULT_MODEL) ?: DEFAULT_MODEL
            return if (m.isBlank() || m in OLD_MODELS) DEFAULT_MODEL else m
        }
        set(v) = p.edit().putString("model", v.trim().ifEmpty { DEFAULT_MODEL }).apply()

    var level: String
        get() = p.getString("level", "") ?: ""
        set(v) = p.edit().putString("level", v).apply()

    var reminderHour: Int
        get() = p.getInt("reminderHour", 19)
        set(v) = p.edit().putInt("reminderHour", v).apply()

    var lastLessonDate: String
        get() = p.getString("lastLessonDate", "") ?: ""
        set(v) = p.edit().putString("lastLessonDate", v).apply()

    var streak: Int
        get() = p.getInt("streak", 0)
        set(v) = p.edit().putInt("streak", v).apply()

    var reviewDoneDate: String
        get() = p.getString("reviewDoneDate", "") ?: ""
        set(v) = p.edit().putString("reviewDoneDate", v).apply()

    var askedNotifications: Boolean
        get() = p.getBoolean("askedNotifications", false)
        set(v) = p.edit().putBoolean("askedNotifications", v).apply()

    fun today(): String = LocalDate.now().toString()

    fun lessonDoneToday(): Boolean = lastLessonDate == today()

    /** Seria dni: liczona przy pokazywaniu, żeby przerwa ją zerowała. */
    fun currentStreak(): Int {
        if (lastLessonDate.isEmpty()) return 0
        val last = LocalDate.parse(lastLessonDate)
        val now = LocalDate.now()
        return if (last == now || last == now.minusDays(1)) streak else 0
    }

    fun markLessonDone() {
        val t = today()
        if (lastLessonDate == t) return
        val yesterday = LocalDate.now().minusDays(1).toString()
        streak = if (lastLessonDate == yesterday) streak + 1 else 1
        lastLessonDate = t
    }

    // ---- poprawki ----
    fun corrections(): MutableList<JSONObject> {
        val arr = JSONArray(p.getString("corrections", "[]"))
        return MutableList(arr.length()) { arr.getJSONObject(it) }
    }

    fun addCorrections(list: List<JSONObject>) {
        val all = corrections()
        all.addAll(list)
        val trimmed = all.takeLast(200)
        p.edit().putString("corrections", JSONArray(trimmed).toString()).apply()
    }

    /** Do 3 poprawek z ostatniej lekcji przed dzisiejszym dniem. */
    fun reviewItems(): List<JSONObject> {
        if (reviewDoneDate == today()) return emptyList()
        val t = today()
        val older = corrections().filter { it.optString("date") < t }
        if (older.isEmpty()) return emptyList()
        val lastDate = older.maxOf { it.optString("date") }
        return older.filter { it.optString("date") == lastDate }.shuffled().take(3)
    }

    // ---- dopasowanie poziomu ----
    /** Zapisuje odsetek błędów; zwraca nowy poziom, jeśli należy go podnieść. */
    fun recordErrorRate(rate: Double): String? {
        val arr = JSONArray(p.getString("rates", "[]"))
        val list = MutableList(arr.length()) { arr.getDouble(it) }
        list.add(rate)
        val last = list.takeLast(3)
        p.edit().putString("rates", JSONArray(last).toString()).apply()
        if (last.size == 3 && last.all { it < 0.15 }) {
            val i = LEVELS.indexOf(level)
            if (i >= 0 && i < LEVELS.size - 1) {
                level = LEVELS[i + 1]
                p.edit().putString("rates", "[]").apply()
                return level
            }
        }
        return null
    }

    companion object {
        const val DEFAULT_MODEL = "gemini-3.5-flash-lite"
        val OLD_MODELS = setOf("gemini-2.5-flash", "gemini-2.5-flash-lite", "gemini-2.0-flash")
        val LEVELS = listOf("A2", "B1", "B2", "C1")
    }
}
