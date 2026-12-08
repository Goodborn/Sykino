// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client.data

import app.sykino.sys.format
import app.sykino.sys.nowMs
import app.sykino.sys.urlEncode
import app.sykino.json.JSONArray
import app.sykino.json.JSONObject

/** A folder, for picking where the films are; [drive] for the places at the top of the chooser. */
data class ServerFolder(val name: String, val path: String, val drive: Boolean = false)

/** One library to make: what it's called, what's in it ("movies", "tvshows") and its folders on the server. */
data class NewLibrary(val name: String, val kind: String, val paths: List<String>)

/**
 * A brand-new Jellyfin's first-time setup, done from the app instead of a web browser: its first
 * admin, its libraries and the finishing touches. Jellyfin lets these calls through without signing
 * in only until setup is finished. Its folders (for a server elsewhere) are browsed over its API.
 */
class ServerSetup(private val api: Jellyfin, val url: String) : FolderSource {
    private suspend fun get(path: String) = api.call("GET", url + path)
    private suspend fun post(path: String, body: JSONObject = JSONObject()) = api.call("POST", url + path, body)

    /** The folders inside [path] on the server (its drives when null), for the folder picker. */
    suspend fun folders(path: String?): List<ServerFolder> {
        val a = JSONArray(if (path == null) get("/Environment/Drives")
            else get("/Environment/DirectoryContents?path=${enc(path)}&includeDirectories=true&includeFiles=false"))
        return (0 until a.length()).map { a.getJSONObject(it) }
            .map { ServerFolder(it.optString("Name"), it.optString("Path")) }
            .filterNot { it.name.startsWith(".") }
            .sortedBy { it.name.lowercase() }
    }

    /** The folder above [path] on the server, or null at the top. */
    override suspend fun parent(path: String): String? = runCatching { get("/Environment/ParentPath?path=${enc(path)}") }.getOrNull()
        ?.trim()?.trim('"')?.takeIf { it.isNotBlank() && it != path }

    override suspend fun places() = folders(null).map { it.copy(drive = true) }

    /**
     * What's in a folder on the server: its videos a few levels down (briefly), and whether most look
     * like episodes, so a new library starts as Films or TV shows by itself.
     */
    override suspend fun look(path: String): FolderLook? = runCatching {
        var videos = 0; var episodes = 0; var complete = true
        val until = nowMs() + 1500
        suspend fun walk(dir: String, depth: Int, inSeason: Boolean) {
            if (depth > 3 || videos >= 200) return
            if (nowMs() > until) { complete = false; return }
            val a = JSONArray(get("/Environment/DirectoryContents?path=${enc(dir)}&includeDirectories=true&includeFiles=true"))
            for (o in (0 until a.length()).map { a.getJSONObject(it) }) {
                val name = o.optString("Name")
                if (o.optString("Type") == "Directory") walk(o.optString("Path"), depth + 1, inSeason || FolderNames.seasonName(name))
                else if (FolderNames.isVideoName(name)) { videos++; if (inSeason || FolderNames.episodeName(name)) episodes++ }
            }
        }
        walk(path, 0, false)
        FolderLook(videos, videos > 0 && episodes * 2 >= videos, complete)
    }.getOrNull()
    override suspend fun list(path: String) = folders(path)

    /**
     * Sets the server up and signs in as its new admin: [name] and [password], the [libraries], the
     * language from this device. Safe to run again after a try that stopped halfway. Returns null when it
     * worked, else what went wrong in words.
     */
    suspend fun finish(serverName: String?, name: String, password: String, libraries: List<NewLibrary>, locale: String,
                       onStep: (SetupStep) -> Unit = {}): String? {
        onStep(SetupStep.Owner)
        val before = soon() ?: return "Can't reach the server."
        if (!before.setUp) try {
            // (a language tag: "de-DE", "en")
            val lang = locale.substringBefore('-').ifEmpty { "en" }
            val country = locale.substringAfter('-', "").ifEmpty { "US" }
            post("/Startup/Configuration", JSONObject().put("UICulture", locale.ifEmpty { "en-US" })
                .put("MetadataCountryCode", country).put("PreferredMetadataLanguage", lang)
                .apply { if (!serverName.isNullOrBlank()) put("ServerName", serverName) })
            // the server makes a placeholder first user on the first ask; this renames it and sets the password
            get("/Startup/User")
            post("/Startup/User", JSONObject().put("Name", name).put("Password", password))
            // other devices at home can reach it; nothing is opened on the router
            post("/Startup/RemoteAccess", JSONObject().put("EnableRemoteAccess", true).put("EnableAutomaticPortMapping", false))
            post("/Startup/Complete")
        } catch (e: ApiException) {
            return "The server didn't accept the setup (${e.status})."
        } catch (e: Exception) {
            return "Can't reach the server."
        }
        // set up: from here it's the normal signed-in way
        val info = soon() ?: return "The server stopped answering."
        api.session.setServer(info.address, info.name, info.id)
        api.login(name, password)?.let { return it }
        // Jellyfin hides its first admin from the login screen; here the owner is a circle on "Who's watching?" like everyone
        runCatching {
            val id = api.session.userId
            val policy = api.getObj("/Users/$id").getJSONObject("Policy")
            if (policy.optBoolean("IsHidden")) api.post("/Users/$id/Policy", policy.put("IsHidden", false))
        }
        // and a Kids profile beside it: family films only, one tap in, no password
        if (api.publicUsers().none { it.name.equals("Kids", true) }) api.addProfile("Kids", "", kids = true)
        onStep(SetupStep.Films)
        // a second try leaves the libraries the first one made
        val have = runCatching { api.getArr("/Library/VirtualFolders").let { a -> (0 until a.length()).map { a.getJSONObject(it).optString("Name") } } }
            .getOrDefault(emptyList()).toSet()
        val todo = libraries.filter { it.paths.isNotEmpty() && it.name !in have }
        for ((i, lib) in todo.withIndex()) {
            try {
                val paths = lib.paths.joinToString("") { "&paths=${enc(it)}" }
                api.post("/Library/VirtualFolders?name=${enc(lib.name)}&collectionType=${lib.kind}$paths&refreshLibrary=${i == todo.lastIndex}",
                    JSONObject().put("LibraryOptions", newLibraryOptions(lib.kind)))
            } catch (e: Exception) {
                return "Signed in, but “${lib.name}” couldn't be added."
            }
        }
        return null
    }

    /** The server's details, giving one that's only just started (or restarting) half a minute. */
    private suspend fun soon(): ServerInfo? {
        repeat(15) { api.probe(url)?.let { return it }; kotlinx.coroutines.delay(2000) }
        return null
    }

    private fun enc(s: String) = urlEncode(s)
}
