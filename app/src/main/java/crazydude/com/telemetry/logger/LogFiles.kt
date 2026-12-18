package crazydude.com.telemetry.logger

/**
 * The names of a raw log ("2026-11-02 15-57-26.tlm") and of the files made from it: its CSV
 * and its exports have the same name with another extension.
 */
object LogFiles {

    /** The name without its extension; a name without one is returned whole. */
    fun baseName(name: String): String {
        val dot = name.lastIndexOf('.')
        return if (dot > 0) name.substring(0, dot) else name
    }

    /** The extension with its dot (".tlm"), or "" for a name without one. */
    fun extension(name: String): String = name.substring(baseName(name).length)

    /** [name] with [extension] (".csv") in place of its own; never [name] itself. */
    fun withExtension(name: String, extension: String): String = baseName(name) + extension

    /** The CSV written next to a raw log. */
    fun csvOf(name: String): String = withExtension(name, ".csv")

    sealed class Rename {
        /** The log becomes [log], and its CSV, if it has one, [csv]. */
        data class To(val log: String, val csv: String) : Rename()
        data class Refused(val reason: String) : Rename()
    }

    /**
     * The new names of the log [current] and of its CSV for the name the user typed. The log
     * keeps its extension, whether it was typed or not. Nothing is renamed onto a file that
     * exists.
     *
     * @param exists whether a file of that name is in the log folder
     */
    fun rename(current: String, typed: String, exists: (String) -> Boolean): Rename {
        val extension = extension(current)
        var base = typed.trim()
        if (extension.isNotEmpty() && base.endsWith(extension, ignoreCase = true)) {
            base = base.dropLast(extension.length).trimEnd()
        }
        if (base.isEmpty() || base.all { it == '.' }) return Rename.Refused("Type a name")
        if (base.any { it == '/' || it == '\\' || it < ' ' }) return Rename.Refused("A name cannot contain / or \\")

        val log = base + extension
        val csv = csvOf(log)
        if (log == current) return Rename.Refused("The log already has this name")
        // the same name in other letter case is the same file on the phone's storage
        if (!log.equals(current, ignoreCase = true) && exists(log)) return Rename.Refused("$log already exists")
        val currentCsv = csvOf(current)
        if (exists(currentCsv) && !csv.equals(currentCsv, ignoreCase = true) && exists(csv)) {
            return Rename.Refused("$csv already exists")
        }
        return Rename.To(log, csv)
    }
}
