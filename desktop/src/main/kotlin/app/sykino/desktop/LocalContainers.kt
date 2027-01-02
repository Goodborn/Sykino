// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.desktop

import app.sykino.client.data.Service
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * Automation apps a person set up themself in Docker on this PC (not Sykino's own): the container that serves one,
 * found by the port it's reached on, and only when its name or picture is that app's (so nothing else is ever touched).
 */
object LocalContainers {
    private fun words(s: Service) = when (s) {
        Service.Vpn -> listOf("gluetun", "vpn")
        Service.Seerr -> listOf("seerr")
        else -> listOf(s.name.lowercase())
    }

    internal fun here(host: String): Boolean = runCatching {
        val a = InetAddress.getByName(host)
        a.isLoopbackAddress || NetworkInterface.getByInetAddress(a) != null
    }.getOrDefault(false)

    /** Runs docker; its output, or null when it couldn't (not installed, not allowed). */
    fun docker(vararg args: String, seconds: Long = 60): String? = runCatching {
        val p = ProcessBuilder(listOf(if (Os.windows) "docker.exe" else "docker") + args).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        if (!p.waitFor(seconds, TimeUnit.SECONDS)) { p.destroyForcibly(); null } else if (p.exitValue() == 0) out else null
    }.getOrNull()

    /** The container serving [s] at [url] on this PC, or null. */
    fun containerFor(s: Service, url: String): String? {
        val u = runCatching { URI(url) }.getOrNull() ?: return null
        val host = u.host ?: return null
        val w = words(s)
        fun pick(out: String?) = out.orEmpty().lines().map { it.split('\t') }
            .filter { p -> p.size == 2 && w.any { k -> p[0].lowercase().contains(k) || p[1].lowercase().contains(k) } }.map { it[0] }
        if (here(host)) {
            val port = if (u.port > 0) u.port else if (u.scheme == "https") 443 else 80
            pick(docker("ps", "-a", "--filter", "publish=$port", "--format", "{{.Names}}\t{{.Image}}", seconds = 15)).firstOrNull()?.let { return it }
        }
        // reached by a name only Docker knows ("flaresolverr", inside Docker's own network, no port on the PC), or on
        // this PC without a published port: the one container here that is that app, never a guess between several
        val dockerName = !here(host) && host.none { it == '.' || it == ':' }
        if (!here(host) && !dockerName) return null
        return pick(docker("ps", "-a", "--format", "{{.Names}}\t{{.Image}}", seconds = 15)).singleOrNull()
    }

    /** Starts (again, with [again]) or stops [s]'s container. Null when done. */
    fun power(s: Service, url: String, on: Boolean, again: Boolean): String? {
        val name = containerFor(s, url) ?: return "Sykino can't find ${s.label} on this PC."
        val ok = docker(if (!on) "stop" else if (again) "restart" else "start", name, seconds = 120) != null
        return if (ok) null else "${s.label} couldn't be ${if (on) "started" else "stopped"}."
    }
}
