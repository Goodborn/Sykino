// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import java.util.concurrent.TimeUnit

/** Where in [s] the person finds what Sykino couldn't fill in itself, in plain words. */
fun keyHint(s: Service): String? = when (s) {
    Service.Radarr, Service.Sonarr, Service.Prowlarr -> "Settings → General → Security → API Key"
    Service.Bazarr -> "Settings → General → Security → API Key"
    Service.Seerr -> "Settings → General → API Key"
    Service.QBittorrent -> "Tools → Options → Web UI → Authentication (set a name and password there)"
    Service.Transmission -> "Its web page asks for a name and password only if you set them; leave them empty otherwise"
    Service.Deluge -> "The password you sign in to its web page with (it starts as \"deluge\")"
    Service.UTorrent -> "Preferences → Advanced → Web UI"
    Service.Sabnzbd -> "Config → General → Security → API Key"
    else -> null
}

/** The page of [s] to sign in at or look in when it has no key page of its own (the download programs). */
fun openPage(s: Service, base: String): String? = keyPage(s, base) ?: base.trimEnd('/').takeIf { s.downloads }

/**
 * What [link] lets anyone on the network read without signing in, filled in: the key Bazarr puts in its own page, the
 * key Radarr, Sonarr and Prowlarr give when their sign-in is off for this network, and a download program's
 * name and password when it still has its factory ones or none. Unchanged when nothing could be read; never throws.
 */
suspend fun autofill(link: ServiceLink): ServiceLink {
    if (link.url.isBlank()) return link
    val quick = ServiceHttp.client.newBuilder().connectTimeout(2, TimeUnit.SECONDS).readTimeout(3, TimeUnit.SECONDS).build()
    fun http(l: ServiceLink = link) = ServiceHttp(l, quick)
    return runCatching {
        when (link.service) {
            Service.Radarr, Service.Sonarr, Service.Prowlarr -> {
                if (link.key.isNotBlank()) return@runCatching link
                val r = http().send("GET", "/initialize.json")
                val key = if (r.code == 200) runCatching { app.sykino.json.JSONObject(r.text).optString("apiKey") }.getOrDefault("") else ""
                if (key.isNotBlank()) link.copy(key = key) else link
            }
            Service.Bazarr -> {
                if (link.key.isNotBlank()) return@runCatching link
                val r = http().send("GET", "/")
                val key = Regex(""""?apiKey"?\s*[:=]\s*"([0-9a-fA-F]{16,})"""").find(r.text)?.groupValues?.get(1)
                if (r.code == 200 && key != null) link.copy(key = key) else link
            }
            Service.QBittorrent -> {
                if (link.password.isNotBlank()) return@runCatching link
                // no sign-in needed for this computer or network
                if (http().send("GET", "/api/v2/app/version").code == 200) return@runCatching link
                val login = http().send("POST", "/api/v2/auth/login", form = mapOf("username" to "admin", "password" to "adminadmin"))
                if (login.code == 200 && login.text.trim() == "Ok.") link.copy(user = "admin", password = "adminadmin") else link
            }
            Service.Deluge -> {
                if (link.password.isNotBlank()) return@runCatching link
                val r = http().send("POST", "/json", body = """{"method":"auth.login","params":["deluge"],"id":1}""")
                if (r.code == 200 && """"result": true""".replace(" ", "") in r.text.replace(" ", "")) link.copy(password = "deluge") else link
            }
            else -> link
        }
    }.getOrDefault(link)
}
