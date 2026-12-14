package org.mobileofficefree.app

import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale

/**
 * One APK on the "gelistirme" pre-release, as version.json lists it: its file name there, the
 * build type ("debug" or "release"), the ABI ("arm64-v8a", "armeabi-v7a", "x86_64" or
 * "universal"), its size in bytes and its SHA-256 in lower-case hex.
 */
data class UpdateApk(val file: String, val buildType: String, val abi: String, val size: Long, val sha256: String)

/**
 * One entry of the change log (docs/degisiklikler.json, carried in version.json as "changes"):
 * when it was written ([at], epoch milliseconds), one line for people in Turkish and/or English,
 * and its kind ([KIND_NEW], [KIND_IMPROVED], [KIND_FIXED] or null).
 */
data class UpdateChange(val at: Long, val tr: String?, val en: String?, val kind: String?) {
    /** The line in [language] ("tr…" for Turkish, English otherwise), or in the other one. */
    fun text(language: String): String? =
        if (UpdateCore.isTurkish(language)) tr ?: en else en ?: tr

    companion object {
        const val KIND_NEW = "yeni"
        const val KIND_IMPROVED = "iyileştirme"
        const val KIND_FIXED = "düzeltme"
    }
}

/** One line of the "what's new" list in the person's language. */
data class ChangeLine(val kind: String?, val text: String)

/**
 * What the update sheet lists: [lines], newest first; [sinceInstalled] when they are exactly the
 * entries newer than the running build (false: the newest few, because the build time is unknown
 * or no entry is newer).
 */
data class ChangeSelection(val changes: List<UpdateChange>, val sinceInstalled: Boolean)

/** version.json of the pre-release (written by CI, `scripts/make_version_json.py`). */
data class UpdateManifest(
    val versionCode: Int,
    val versionName: String,
    val builtAt: String,
    /** What changed, by language ("tr", "en"); may be empty. */
    val notes: Map<String, String>,
    val apks: List<UpdateApk>,
    /** The change log, newest first; empty in older files. */
    val changes: List<UpdateChange> = emptyList(),
)

/**
 * The parts of the update check that need no Android: reading version.json, comparing versions,
 * choosing the APK for this build and checking a downloaded file (ADR-0007). Kept free of
 * Android classes so the JVM unit tests cover them.
 */
object UpdateCore {
    /** version.json is a few hundred bytes; anything larger than this is not read. */
    const val MAX_MANIFEST_BYTES = 64 * 1024

    /** No APK of this app is anywhere near this large; a bigger size in version.json is refused. */
    const val MAX_APK_BYTES = 400L * 1024 * 1024

    /** The automatic check runs at most once in this time. */
    const val CHECK_EVERY_MS = 24L * 60 * 60 * 1000

    /**
     * The first automatic check waits this long after the app's first start: a freshly installed
     * build is the newest one anyway, and the emulator tests (which clear the app's data) never
     * meet an update offer.
     */
    const val FIRST_CHECK_AFTER_MS = 60L * 60 * 1000

    private val fileName = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,120}\\.apk")
    private val hex64 = Regex("[0-9a-f]{64}")

    /** Reads version.json. Throws [IllegalArgumentException] when it is not a usable manifest. */
    fun parse(text: String): UpdateManifest {
        val root = MiniJson.parse(text) as? Map<*, *> ?: throw IllegalArgumentException("version.json is not an object")
        val code = (root["versionCode"] as? Number)?.toLong() ?: throw IllegalArgumentException("versionCode missing")
        require(code in 1..Int.MAX_VALUE) { "versionCode out of range" }
        val name = (root["versionName"] as? String)?.takeIf { it.isNotBlank() && it.length <= 64 } ?: throw IllegalArgumentException("versionName missing")
        val builtAt = (root["builtAt"] as? String).orEmpty().take(64)
        val notes = (root["notes"] as? Map<*, *>).orEmpty().mapNotNull { (k, v) ->
            val lang = k as? String ?: return@mapNotNull null
            val body = (v as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            lang.lowercase(Locale.ROOT) to body.take(4000)
        }.toMap()
        // Entries that do not look right are left out rather than failing the whole check.
        val apks = (root["apks"] as? List<*>).orEmpty().mapNotNull { entry ->
            val e = entry as? Map<*, *> ?: return@mapNotNull null
            val file = (e["file"] as? String)?.takeIf { fileName.matches(it) } ?: return@mapNotNull null
            val type = (e["buildType"] as? String)?.lowercase(Locale.ROOT)?.takeIf { it == "debug" || it == "release" } ?: return@mapNotNull null
            val abi = (e["abi"] as? String)?.takeIf { it.isNotBlank() && it.length <= 32 } ?: return@mapNotNull null
            val size = (e["size"] as? Number)?.toLong()?.takeIf { it in 1..MAX_APK_BYTES } ?: return@mapNotNull null
            val sha = (e["sha256"] as? String)?.lowercase(Locale.ROOT)?.takeIf { hex64.matches(it) } ?: return@mapNotNull null
            UpdateApk(file, type, abi, size, sha)
        }
        return UpdateManifest(code.toInt(), name, builtAt, notes, apks, parseChanges(root["changes"]))
    }

    /** At most this many change-log entries are read from version.json. */
    const val MAX_CHANGES = 100

    /** A change line longer than this is cut. */
    const val MAX_CHANGE_TEXT = 300

    /** Listed when no entry is newer than the running build (or its build time is unknown). */
    const val FALLBACK_CHANGES = 5

    /** Whether [language] (a locale's language code) is Turkish. */
    fun isTurkish(language: String): Boolean = language.lowercase(Locale.ROOT).startsWith("tr")

    /**
     * Reads "changes" (a list of {"at", "tr", "en", "kind"}); anything that is not such a list
     * gives none, and entries without a valid time or without any text are left out. Newest
     * first; entries of the same time keep their order.
     */
    fun parseChanges(value: Any?): List<UpdateChange> {
        val list = value as? List<*> ?: return emptyList()
        return list.asSequence().take(MAX_CHANGES * 2).mapNotNull { entry ->
            val e = entry as? Map<*, *> ?: return@mapNotNull null
            val at = parseTime(e["at"] as? String) ?: return@mapNotNull null
            val tr = changeText(e["tr"])
            val en = changeText(e["en"])
            if (tr == null && en == null) return@mapNotNull null
            UpdateChange(at, tr, en, changeKind(e["kind"] as? String))
        }.take(MAX_CHANGES).toList().sortedByDescending { it.at }
    }

    private fun changeText(value: Any?): String? {
        // One line: control characters and whitespace runs become one space.
        val text = (value as? String)?.replace(Regex("[\\p{Cntrl}\\s]+"), " ")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return if (text.length > MAX_CHANGE_TEXT) text.take(MAX_CHANGE_TEXT - 1).trimEnd() + "…" else text
    }

    /** "yeni", "iyileştirme", "düzeltme" (also without Turkish letters or in English), else null. */
    fun changeKind(value: String?): String? = when (value?.trim()?.lowercase(Locale.ROOT)) {
        "yeni", "new" -> UpdateChange.KIND_NEW
        "iyileştirme", "iyilestirme", "improvement", "improved" -> UpdateChange.KIND_IMPROVED
        "düzeltme", "duzeltme", "fix", "fixed" -> UpdateChange.KIND_FIXED
        else -> null
    }

    /**
     * An ISO date and time with a zone ("2026-12-12T20:38:50Z", "…+03:00") or an ISO date
     * ("2026-12-12", the end of that day in UTC) as epoch milliseconds; null when it is neither.
     */
    fun parseTime(text: String?): Long? {
        val t = text?.trim()?.takeIf { it.isNotEmpty() && it.length <= 40 } ?: return null
        return runCatching {
            if (t.length == 10) {
                java.time.LocalDate.parse(t).atTime(23, 59, 59).toInstant(java.time.ZoneOffset.UTC).toEpochMilli()
            } else {
                java.time.OffsetDateTime.parse(t).toInstant().toEpochMilli()
            }
        }.getOrNull()
    }

    /**
     * The entries an update brings to a build made at [builtAt] (epoch milliseconds, 0 when
     * unknown): those written after it, newest first. When the time is unknown or none is newer,
     * the newest [FALLBACK_CHANGES].
     */
    fun changesSince(changes: List<UpdateChange>, builtAt: Long): ChangeSelection {
        val sorted = changes.sortedByDescending { it.at }
        if (builtAt > 0L) {
            val newer = sorted.filter { it.at > builtAt }
            if (newer.isNotEmpty()) return ChangeSelection(newer, sinceInstalled = true)
        }
        return ChangeSelection(sorted.take(FALLBACK_CHANGES), sinceInstalled = false)
    }

    /** [changes] in [language] (the other language where one is missing), newest first. */
    fun lines(changes: List<UpdateChange>, language: String): List<ChangeLine> =
        changes.mapNotNull { c -> c.text(language)?.let { ChangeLine(c.kind, it) } }

    /**
     * [lines] grouped by kind: new things first, then improvements, then fixes, then lines
     * without a kind; each group keeps its order. A list without any kind is one group (null).
     */
    fun groupByKind(lines: List<ChangeLine>): List<Pair<String?, List<String>>> {
        val order = listOf(UpdateChange.KIND_NEW, UpdateChange.KIND_IMPROVED, UpdateChange.KIND_FIXED, null)
        return order.mapNotNull { kind ->
            val texts = lines.filter { it.kind == kind }.map { it.text }
            if (texts.isEmpty()) null else kind to texts
        }
    }

    /** [changes] as JSON, as version.json writes them; read back with [decodeChanges]. */
    fun encodeChanges(changes: List<UpdateChange>): String = changes.take(MAX_CHANGES).joinToString(",", "[", "]") { c ->
        buildList {
            add("\"at\":" + jsonString(java.time.Instant.ofEpochMilli(c.at).toString()))
            c.tr?.let { add("\"tr\":" + jsonString(it)) }
            c.en?.let { add("\"en\":" + jsonString(it)) }
            c.kind?.let { add("\"kind\":" + jsonString(it)) }
        }.joinToString(",", "{", "}")
    }

    /** What [encodeChanges] wrote; none for anything else. */
    fun decodeChanges(text: String?): List<UpdateChange> {
        if (text.isNullOrBlank() || text.length > MAX_MANIFEST_BYTES) return emptyList()
        return runCatching { parseChanges(MiniJson.parse(text)) }.getOrDefault(emptyList())
    }

    private fun jsonString(s: String): String {
        val b = StringBuilder(s.length + 2).append('"')
        for (c in s) {
            when {
                c == '"' -> b.append("\\\"")
                c == '\\' -> b.append("\\\\")
                c < ' ' -> b.append("\\u").append(String.format(Locale.ROOT, "%04x", c.code))
                else -> b.append(c)
            }
        }
        return b.append('"').toString()
    }

    /** Whether [manifest] is a later build than the running one ([currentCode] is its versionCode). */
    fun isNewer(manifest: UpdateManifest, currentCode: Long): Boolean = manifest.versionCode.toLong() > currentCode

    /**
     * The APK that replaces the running build: the same build type (a debug build updates from
     * the debug APK, a release build from the release one: they differ in more than speed) and
     * the ABI the app runs as; a universal APK of the same build type when there is no exact one.
     */
    fun select(manifest: UpdateManifest, buildType: String, abi: String): UpdateApk? {
        val type = buildType.lowercase(Locale.ROOT)
        val sameType = manifest.apks.filter { it.buildType == type }
        return sameType.firstOrNull { it.abi == abi } ?: sameType.firstOrNull { it.abi == "universal" }
    }

    /** The change notes in [language] ("tr" for Turkish, English otherwise), or in the other one. */
    fun notes(manifest: UpdateManifest, language: String): String? {
        val wanted = if (isTurkish(language)) "tr" else "en"
        return manifest.notes[wanted] ?: manifest.notes.values.firstOrNull()
    }

    /** "dev.123" for "0.1.0-dev.123"; any other name as it is. */
    fun shortName(versionName: String): String =
        versionName.substringAfter('-', "").takeIf { it.startsWith("dev.") } ?: versionName

    /**
     * Whether the automatic check is due at [now]: never before [FIRST_CHECK_AFTER_MS] after the
     * first start ([firstSeen]), then once every [CHECK_EVERY_MS] after the last check. A clock set
     * back (a last check in the future) counts as due.
     */
    fun autoCheckDue(now: Long, lastCheck: Long, firstSeen: Long): Boolean {
        if (firstSeen <= 0L || now - firstSeen < FIRST_CHECK_AFTER_MS && now >= firstSeen) return false
        return lastCheck <= 0L || lastCheck > now || now - lastCheck >= CHECK_EVERY_MS
    }

    /** The SHA-256 of everything [input] gives, in lower-case hex. Does not close [input]. */
    fun sha256(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
        }
        return hex(digest.digest())
    }

    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    /** Whether [file] is exactly the APK version.json describes: the same size and SHA-256. */
    fun verify(file: File, apk: UpdateApk): Boolean {
        if (!file.isFile || file.length() != apk.size) return false
        val sum = file.inputStream().use { sha256(it) }
        return MessageDigest.isEqual(sum.toByteArray(), apk.sha256.lowercase(Locale.ROOT).toByteArray())
    }

    /**
     * The only hosts the update check and download talk to: GitHub and the GitHub address its
     * release downloads are redirected to. HTTPS only (checked by the caller).
     */
    fun isAllowedHost(host: String?): Boolean {
        val h = host?.lowercase(Locale.ROOT)?.trimEnd('.') ?: return false
        return h == "github.com" || h.endsWith(".githubusercontent.com")
    }

    /**
     * Whether an install failure is Android refusing an APK signed with another key than the
     * installed app ([conflict]: the installer's STATUS_FAILURE_CONFLICT; [message]: its status message).
     */
    fun isSignatureMismatch(conflict: Boolean, message: String?): Boolean {
        val m = message.orEmpty().uppercase(Locale.ROOT)
        if ("UPDATE_INCOMPATIBLE" in m || "SIGNATURE" in m || "SHARED_USER_INCOMPATIBLE" in m) return true
        return conflict && m.isBlank()
    }

    /**
     * How long after the person tapped "Update" (the relaunch marker, written just before the
     * installer session is committed) the app may still reopen itself. Long enough for Android's
     * confirmation screen and a slow install, short enough that a later update the person makes
     * some other way (Play, a file manager) never reopens it.
     */
    const val RELAUNCH_WINDOW_MS = 10L * 60 * 1000

    /**
     * Whether the tiny "New version" pill shows for the offer [offerCode] (null: none): not for a
     * version the person skipped ([skippedCode]) or put off with "Later" or the pill's × (kept per
     * version in [dismissedCode]); a later version than the one put off shows again.
     */
    fun showOfferPill(offerCode: Int?, dismissedCode: Int, skippedCode: Int): Boolean =
        offerCode != null && offerCode > dismissedCode && offerCode != skippedCode

    /**
     * Whether the relaunch marker ([markedAt], [targetCode]) belongs to the update that has just
     * replaced the app ([installedCode] runs now) and is fresh at [now]: written by the in-app
     * update for exactly this version less than [RELAUNCH_WINDOW_MS] ago. A clock that moved back
     * (a marker in the future) does not count, so a stale marker never reopens the app.
     */
    fun relaunchMarkerFresh(now: Long, markedAt: Long, targetCode: Int, installedCode: Long): Boolean =
        markedAt > 0L && targetCode > 0 && installedCode == targetCode.toLong() && now >= markedAt && now - markedAt <= RELAUNCH_WINDOW_MS

    /**
     * Whether the one-time "Updated: …" pill shows: the version the in-app update installed
     * ([updatedCode], 0 when none is waiting) is the one running now ([installedCode]).
     */
    fun announceUpdated(updatedCode: Int, installedCode: Long): Boolean = updatedCode > 0 && updatedCode.toLong() == installedCode

    /**
     * Whether the update put on hold for "Install unknown apps" ([pendingAt], [pendingCode]) goes
     * on now: the person allowed it ([canInstall]), the offer is still that version, and they came
     * back within [RELAUNCH_WINDOW_MS].
     */
    fun resumeInstallDue(now: Long, pendingAt: Long, pendingCode: Int, offerCode: Int?, canInstall: Boolean): Boolean =
        canInstall && pendingAt > 0L && pendingCode > 0 && offerCode == pendingCode && now >= pendingAt && now - pendingAt <= RELAUNCH_WINDOW_MS

    // android.content.pm.PackageInstaller's status codes (stable API values), for the JVM tests.
    const val INSTALL_PENDING_USER_ACTION = -1
    const val INSTALL_SUCCESS = 0
    const val INSTALL_FAILURE = 1
    const val INSTALL_FAILURE_BLOCKED = 2
    const val INSTALL_FAILURE_ABORTED = 3
    const val INSTALL_FAILURE_INVALID = 4
    const val INSTALL_FAILURE_CONFLICT = 5
    const val INSTALL_FAILURE_STORAGE = 6
    const val INSTALL_FAILURE_INCOMPATIBLE = 7
    const val INSTALL_FAILURE_TIMEOUT = 8

    /** What an installer status means for the person (see [installVerdict]). */
    enum class InstallVerdict { PENDING_USER_ACTION, SUCCESS, ABORTED, AUTO_BLOCKER, BLOCKED, SIGNATURE, FAILED }

    /**
     * Reads the installer's [status] and EXTRA_STATUS_MESSAGE ([message]). Samsung's Auto Blocker
     * ("Otomatik Engelleyici") is named only when the message names it; a plain
     * STATUS_FAILURE_BLOCKED says only that something on the phone blocked the install.
     */
    fun installVerdict(status: Int, message: String?): InstallVerdict {
        val m = message.orEmpty().uppercase(Locale.ROOT)
        val autoBlocker = listOf("AUTO BLOCKER", "AUTO_BLOCKER", "AUTOBLOCKER", "OTOMATIK ENGELLEYICI", "OTOMATİK ENGELLEYİCİ").any { it in m }
        return when {
            status == INSTALL_PENDING_USER_ACTION -> InstallVerdict.PENDING_USER_ACTION
            status == INSTALL_SUCCESS -> InstallVerdict.SUCCESS
            autoBlocker -> InstallVerdict.AUTO_BLOCKER
            // Samsung reports it as FAILURE_ABORTED, but it is a block, not a cancelled window.
            isSelfUpdateBlocked(message) -> InstallVerdict.BLOCKED
            status == INSTALL_FAILURE_ABORTED -> InstallVerdict.ABORTED
            isSignatureMismatch(status == INSTALL_FAILURE_CONFLICT, message) -> InstallVerdict.SIGNATURE
            status == INSTALL_FAILURE_BLOCKED -> InstallVerdict.BLOCKED
            else -> InstallVerdict.FAILED
        }
    }

    /**
     * Whether the installer's [message] says the phone refuses this app updating itself because it
     * was installed from an unknown source (Samsung: "INSTALL_FAILED_ABORTED: Self update is blocked
     * by unknown source package"). Android's own installer is not refused on such a phone.
     */
    fun isSelfUpdateBlocked(message: String?): Boolean =
        "blocked by unknown source" in message.orEmpty().lowercase(Locale.ROOT)

    /**
     * Whether an update goes straight to Android's own installer, skipping the installer session:
     * a session install was refused with [isSelfUpdateBlocked] while [blockedCode] was installed,
     * on the system build [blockedFingerprint] (Build.FINGERPRINT). It holds for that build and the
     * later ones the system installer puts in its place ([installedCode] runs now); an older build
     * (installed some other way) or a system update ([fingerprint] differs) tries the session again.
     */
    fun preferSystemInstaller(blockedCode: Long, blockedFingerprint: String?, installedCode: Long, fingerprint: String): Boolean =
        blockedCode > 0L && installedCode >= blockedCode && !blockedFingerprint.isNullOrEmpty() && blockedFingerprint == fingerprint

    /** The status code's name for the event log ("FAILURE_ABORTED"). */
    fun installStatusName(status: Int): String = when (status) {
        INSTALL_PENDING_USER_ACTION -> "PENDING_USER_ACTION"
        INSTALL_SUCCESS -> "SUCCESS"
        INSTALL_FAILURE -> "FAILURE"
        INSTALL_FAILURE_BLOCKED -> "FAILURE_BLOCKED"
        INSTALL_FAILURE_ABORTED -> "FAILURE_ABORTED"
        INSTALL_FAILURE_INVALID -> "FAILURE_INVALID"
        INSTALL_FAILURE_CONFLICT -> "FAILURE_CONFLICT"
        INSTALL_FAILURE_STORAGE -> "FAILURE_STORAGE"
        INSTALL_FAILURE_INCOMPATIBLE -> "FAILURE_INCOMPATIBLE"
        INSTALL_FAILURE_TIMEOUT -> "FAILURE_TIMEOUT"
        else -> "STATUS_$status"
    }

    /** The download's file name in the app's cache for version [code]; ".part" while it is incomplete. */
    fun downloadName(code: Int, apk: UpdateApk): String = "update-$code-${apk.sha256.take(12)}.apk"

    /** The versionCode a download file in the cache belongs to, or null for any other file. */
    fun downloadCode(name: String): Int? = Regex("update-(\\d+)-[0-9a-f]{12}\\.apk(\\.part)?").matchEntire(name)?.groupValues?.get(1)?.toIntOrNull()
}

/**
 * A small JSON reader for version.json (objects, arrays, strings, numbers, true/false/null):
 * android's org.json is not available in the JVM unit tests, and no library is added for this.
 * Objects become [Map], arrays [List], numbers [Long] or [Double].
 */
internal object MiniJson {
    private const val MAX_DEPTH = 16

    fun parse(text: String): Any? {
        val p = Parser(text)
        p.space()
        val value = p.value(0)
        p.space()
        require(p.done()) { "trailing text in JSON" }
        return value
    }

    private class Parser(val s: String) {
        var i = 0

        fun done() = i >= s.length

        fun space() {
            while (i < s.length && s[i] in " \t\r\n\uFEFF") i++
        }

        fun value(depth: Int): Any? {
            require(depth < MAX_DEPTH) { "JSON nested too deeply" }
            require(i < s.length) { "unexpected end of JSON" }
            return when (val c = s[i]) {
                '{' -> obj(depth)
                '[' -> arr(depth)
                '"' -> str()
                't' -> word("true", true)
                'f' -> word("false", false)
                'n' -> word("null", null)
                else -> if (c == '-' || c in '0'..'9') num() else throw IllegalArgumentException("unexpected '$c' in JSON")
            }
        }

        fun word(w: String, v: Any?): Any? {
            require(s.startsWith(w, i)) { "bad JSON literal" }
            i += w.length
            return v
        }

        fun obj(depth: Int): Map<String, Any?> {
            i++
            val out = LinkedHashMap<String, Any?>()
            space()
            if (i < s.length && s[i] == '}') {
                i++
                return out
            }
            while (true) {
                space()
                require(i < s.length && s[i] == '"') { "JSON key expected" }
                val key = str()
                space()
                require(i < s.length && s[i] == ':') { "':' expected in JSON" }
                i++
                space()
                out[key] = value(depth + 1)
                space()
                require(i < s.length) { "unexpected end of JSON" }
                when (s[i++]) {
                    ',' -> continue
                    '}' -> return out
                    else -> throw IllegalArgumentException("',' or '}' expected in JSON")
                }
            }
        }

        fun arr(depth: Int): List<Any?> {
            i++
            val out = ArrayList<Any?>()
            space()
            if (i < s.length && s[i] == ']') {
                i++
                return out
            }
            while (true) {
                space()
                out.add(value(depth + 1))
                space()
                require(i < s.length) { "unexpected end of JSON" }
                when (s[i++]) {
                    ',' -> continue
                    ']' -> return out
                    else -> throw IllegalArgumentException("',' or ']' expected in JSON")
                }
            }
        }

        fun str(): String {
            i++
            val b = StringBuilder()
            while (true) {
                require(i < s.length) { "unterminated JSON string" }
                val c = s[i++]
                when {
                    c == '"' -> return b.toString()
                    c == '\\' -> {
                        require(i < s.length) { "unterminated JSON string" }
                        when (val e = s[i++]) {
                            '"', '\\', '/' -> b.append(e)
                            'b' -> b.append('\b')
                            'f' -> b.append('\u000C')
                            'n' -> b.append('\n')
                            'r' -> b.append('\r')
                            't' -> b.append('\t')
                            'u' -> {
                                require(i + 4 <= s.length) { "bad JSON escape" }
                                val code = s.substring(i, i + 4).toIntOrNull(16) ?: throw IllegalArgumentException("bad JSON escape")
                                b.append(code.toChar())
                                i += 4
                            }
                            else -> throw IllegalArgumentException("bad JSON escape")
                        }
                    }
                    c < ' ' -> throw IllegalArgumentException("control character in JSON string")
                    else -> b.append(c)
                }
            }
        }

        fun num(): Any {
            val start = i
            if (s[i] == '-') i++
            while (i < s.length && (s[i].isDigit() || s[i] in ".eE+-")) i++
            val t = s.substring(start, i)
            return t.toLongOrNull() ?: t.toDoubleOrNull() ?: throw IllegalArgumentException("bad JSON number")
        }
    }
}
