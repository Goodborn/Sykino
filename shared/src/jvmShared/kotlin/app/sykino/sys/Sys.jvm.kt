// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.sys

actual fun nanoTime(): Long = System.nanoTime()
actual fun sysEnv(name: String): String? = System.getenv(name)
actual fun sysProp(name: String): String? = System.getProperty(name)
actual fun deviceLanguage(): String = java.util.Locale.getDefault().language.ifEmpty { "en" }
actual fun deviceCountry(): String = java.util.Locale.getDefault().country.orEmpty()

actual class Lock actual constructor() {
    private val l = java.util.concurrent.locks.ReentrantLock()
    actual fun lock() = l.lock()
    actual fun unlock() = l.unlock()
}

private val random by lazy { java.security.SecureRandom() }
actual fun secureRandomBytes(n: Int): ByteArray = ByteArray(n).also { random.nextBytes(it) }

private val MARKS = Regex("\\p{M}")
actual fun stripAccents(s: String): String = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replace(MARKS, "")

actual fun languageName(code: String, inLanguage: String): String =
    java.util.Locale.forLanguageTag(code).getDisplayName(java.util.Locale.forLanguageTag(inLanguage)).ifBlank { code }

actual fun iso3Language(code: String): String? =
    runCatching { java.util.Locale.forLanguageTag(code).isO3Language }.getOrNull()?.ifEmpty { null }

actual fun isoLanguages(): List<String> = java.util.Locale.getISOLanguages().toList()

private fun style(s: NameStyle, standalone: Boolean) = when (s) {
    NameStyle.Full -> if (standalone) java.time.format.TextStyle.FULL_STANDALONE else java.time.format.TextStyle.FULL
    NameStyle.Short -> if (standalone) java.time.format.TextStyle.SHORT_STANDALONE else java.time.format.TextStyle.SHORT
    NameStyle.Narrow -> if (standalone) java.time.format.TextStyle.NARROW_STANDALONE else java.time.format.TextStyle.NARROW
}

actual fun monthName(month: Int, style: NameStyle, language: String, standalone: Boolean): String =
    java.time.Month.of(month).getDisplayName(style(style, standalone), java.util.Locale.forLanguageTag(language))

actual fun dayName(isoDay: Int, style: NameStyle, language: String): String =
    java.time.DayOfWeek.of(isoDay).getDisplayName(style(style, false), java.util.Locale.forLanguageTag(language))

actual fun firstDayOfWeek(): Int = java.time.temporal.WeekFields.of(java.util.Locale.getDefault()).firstDayOfWeek.value

actual fun shortTime(hour: Int, minute: Int, language: String): String =
    java.time.LocalTime.of(hour, minute).format(
        java.time.format.DateTimeFormatter.ofLocalizedTime(java.time.format.FormatStyle.SHORT).withLocale(java.util.Locale.forLanguageTag(language)))

actual fun identityHash(o: Any): Int = System.identityHashCode(o)

actual fun onUncaughtCrash(onCrash: (String, Throwable) -> Unit) {
    val before = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { t, e ->
        runCatching { onCrash(t.name, e) }
        before?.uncaughtException(t, e)
    }
}

actual fun pbkdf2Sha512(password: String, salt: ByteArray, rounds: Int, bytes: Int): ByteArray =
    javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA512")
        .generateSecret(javax.crypto.spec.PBEKeySpec(password.toCharArray(), salt, rounds, bytes * 8)).encoded

actual fun sha256(data: ByteArray): ByteArray = java.security.MessageDigest.getInstance("SHA-256").digest(data)
actual fun processorCount(): Int = Runtime.getRuntime().availableProcessors()
actual fun logError(line: String) = System.err.println(line)

actual suspend fun canConnect(host: String, port: Int, timeoutMs: Int): Boolean = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    runCatching { java.net.Socket().use { it.connect(java.net.InetSocketAddress(host, port), timeoutMs) }; true }.getOrDefault(false)
}

actual fun ownAddresses(): List<String> = runCatching {
    java.net.NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }.mapNotNull { it.hostAddress?.substringBefore('%') }
}.getOrDefault(emptyList())

private object Resources
actual fun bundledResource(name: String): ByteArray? =
    Resources::class.java.classLoader?.getResourceAsStream(name)?.use { it.readBytes() }
actual fun deviceScript(): String = java.util.Locale.getDefault().script.orEmpty()
actual val systemFiles: okio.FileSystem = okio.FileSystem.SYSTEM

actual fun pathJoin(parent: String, child: String): String = java.io.File(parent, child).path
actual fun pathParent(path: String): String? = java.io.File(path).absoluteFile.parentFile?.path
actual fun dedicatedFolder(folder: String, home: String): Boolean {
    val p = java.io.File(folder).absoluteFile.normalize(); val h = java.io.File(home).absoluteFile.normalize()
    return p.toPath().nameCount >= 2 && p != h && !h.toPath().startsWith(p.toPath())
}
actual fun diskSpace(path: String): Pair<Long, Long> = java.io.File(path).let { it.totalSpace to it.usableSpace }

actual fun qrSquares(text: String): List<BooleanArray>? = runCatching {
    val m = com.google.zxing.qrcode.QRCodeWriter().encode(text, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0)
    (0 until m.height).map { y -> BooleanArray(m.width) { x -> m.get(x, y) } }
}.getOrNull()
