package com.suraengine.editor.console

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

enum class LogLevel {
    INFO,
    SUCCESS,
    WARNING,
    ERROR,
}

enum class LogCategory {
    ENGINE,
    SCENE,
    SCRIPT,
    PHYSICS,
    ASSETS,
    ANIMATION,
    BUILD,
    AI,
}

data class ConsoleEntry(
    val timestampMillis: Long,
    val level: LogLevel,
    val category: LogCategory,
    val message: String,
) {
    fun formattedTime(): String {
        val sdf = SimpleDateFormat("HH:mm:ss", Locale.US)
        return sdf.format(Date(timestampMillis))
    }

    fun formatLine(): String = "[${formattedTime()}] [${category.name}/${level.name}] $message"
}

class ConsoleLogger(
    private val maxEntries: Int = 1000,
) {
    private val lock = Any()
    private val entries = ArrayDeque<ConsoleEntry>()
    private val listeners = CopyOnWriteArrayList<(ConsoleEntry) -> Unit>()

    fun subscribe(listener: (ConsoleEntry) -> Unit): () -> Unit {
        listeners.add(listener)
        return { listeners.remove(listener) }
    }

    fun log(level: LogLevel, category: LogCategory, message: String) {
        val entry = ConsoleEntry(System.currentTimeMillis(), level, category, message)
        synchronized(lock) {
            entries.addLast(entry)
            while (entries.size > maxEntries) entries.removeFirst()
        }
        for (l in listeners) l(entry)
    }

    fun info(category: LogCategory, message: String) = log(LogLevel.INFO, category, message)
    fun success(category: LogCategory, message: String) = log(LogLevel.SUCCESS, category, message)
    fun warn(category: LogCategory, message: String) = log(LogLevel.WARNING, category, message)
    fun error(category: LogCategory, message: String) = log(LogLevel.ERROR, category, message)

    fun snapshot(
        category: LogCategory? = null,
        minLevel: LogLevel? = null,
        searchQuery: String = "",
    ): List<ConsoleEntry> {
        val q = searchQuery.trim().lowercase()
        val copy = synchronized(lock) { entries.toList() }
        return copy.filter { entry ->
            (category == null || entry.category == category) &&
                (minLevel == null || entry.level == minLevel) &&
                (q.isEmpty() || entry.message.lowercase().contains(q) || entry.category.name.lowercase().contains(q))
        }
    }

    fun clear(category: LogCategory? = null) {
        synchronized(lock) {
            if (category == null) {
                entries.clear()
            } else {
                val kept = entries.filter { it.category != category }
                entries.clear()
                entries.addAll(kept)
            }
        }
    }
}
