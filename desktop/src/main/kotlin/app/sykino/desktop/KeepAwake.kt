// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.desktop

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

/**
 * Keep server awake: a small helper on the PC the server runs on, started with it. Once a minute it asks Jellyfin
 * whether someone is watching and Radarr and Sonarr whether something is downloading; while either is so, the PC
 * doesn't go to sleep, and otherwise it sleeps as it always would. No waking it from a phone. On Linux a shell script
 * holding systemd's sleep lock (a user service); on Windows a PowerShell script telling Windows the system is needed
 * (a task at sign-in). Its settings (addresses and keys) are a file only this person can read.
 */
object KeepAwake {
    private const val NAME = "sykino-keep-awake"

    /** Writes the helper with [jellyfin] (address, key) and [arr] (address, key each), and starts it. Null when done, else why not. */
    fun install(jellyfin: Pair<String, String>, arr: List<Pair<String, String>>): String? = runCatching {
        if (Os.windows) windows(jellyfin, arr) else linux(jellyfin, arr)
    }.exceptionOrNull()?.let { it.message ?: "Couldn't set it up" }

    private fun private(f: File) =
        runCatching { Files.setPosixFilePermissions(f.toPath(), PosixFilePermissions.fromString("rw-------")) }

    private fun linux(jellyfin: Pair<String, String>, arr: List<Pair<String, String>>): String? {
        val dir = File(Os.config, "keep-awake").apply { mkdirs() }
        val conf = File(dir, "awake.conf")
        val confText = "JF_URL='${jellyfin.first.trimEnd('/')}'\nJF_KEY='${jellyfin.second}'\nARR='${arr.joinToString(" ") { "${it.first.trimEnd('/')}|${it.second}" }}'\n"
        var changed = !conf.exists() || conf.readText() != confText
        if (changed) conf.writeText(confText)
        private(conf)
        val script = File(dir, "$NAME.sh")
        val text = """
            |#!/bin/sh
            |# Sykino: keeps this PC awake while someone watches or something downloads; otherwise it sleeps as usual.
            |. "${conf.absolutePath}"
            |while :; do
            |  why=""
            |  if curl -fsm8 -H "Authorization: MediaBrowser Token=\"${'$'}JF_KEY\"" "${'$'}JF_URL/Sessions?activeWithinSeconds=180" 2>/dev/null | grep -q '"NowPlayingItem"'; then
            |    why="Someone is watching"
            |  fi
            |  for a in ${'$'}ARR; do
            |    url=${'$'}{a%%|*}; key=${'$'}{a#*|}
            |    if curl -fsm8 -H "X-Api-Key: ${'$'}key" "${'$'}url/api/v3/queue?pageSize=100" 2>/dev/null | grep -Eq '"status": ?"downloading"'; then
            |      why=${'$'}{why:-"Something is downloading"}
            |    fi
            |  done
            |  if [ -n "${'$'}why" ]; then
            |    systemd-inhibit --what=sleep:idle --who=Sykino --why="${'$'}why" --mode=block sleep 75
            |  else
            |    sleep 60
            |  fi
            |done
            |""".trimMargin()
        if (!script.exists() || script.readText() != text) { script.writeText(text); changed = true }
        script.setExecutable(true, true)
        val unitDir = File(System.getenv("XDG_CONFIG_HOME")?.ifEmpty { null } ?: (System.getProperty("user.home") + "/.config"), "systemd/user").apply { mkdirs() }
        val unit = File(unitDir, "$NAME.service")
        val unitText = """
            |[Unit]
            |Description=Sykino: keep the server awake while someone watches or something downloads
            |After=network-online.target
            |
            |[Service]
            |ExecStart=${script.absolutePath}
            |Restart=always
            |RestartSec=30
            |
            |[Install]
            |WantedBy=default.target
            |""".trimMargin()
        val unitChanged = !unit.exists() || unit.readText() != unitText
        if (unitChanged) { unit.writeText(unitText); changed = true }
        fun sc(vararg a: String) = ProcessBuilder(listOf("systemctl", "--user") + a).redirectErrorStream(true).start().let { it.waitFor(20, java.util.concurrent.TimeUnit.SECONDS); it.exitValue() }
        if (unitChanged) sc("daemon-reload")
        if (sc("enable", "$NAME.service") != 0) return "systemd isn't there for this person"
        // a new address or key is read on restart
        sc(if (changed) "restart" else "start", "$NAME.service")
        return null
    }

    private fun windows(jellyfin: Pair<String, String>, arr: List<Pair<String, String>>): String? {
        val dir = File(Os.config, "keep-awake").apply { mkdirs() }
        fun q(s: String) = "'" + s.replace("'", "''") + "'"
        val script = File(dir, "$NAME.ps1")
        script.writeText("""
            |# Sykino: keeps this PC awake while someone watches or something downloads; otherwise it sleeps as usual.
            |${'$'}jf = ${q(jellyfin.first.trimEnd('/'))}; ${'$'}jfKey = ${q(jellyfin.second)}
            |${'$'}arr = @(${arr.joinToString(", ") { "@(${q(it.first.trimEnd('/'))}, ${q(it.second)})" }})
            |Add-Type -Namespace Sykino -Name Power -MemberDefinition '[DllImport("kernel32.dll")] public static extern uint SetThreadExecutionState(uint f);'
            |while (${'$'}true) {
            |  ${'$'}busy = ${'$'}false
            |  try {
            |    ${'$'}s = Invoke-RestMethod -TimeoutSec 8 -Headers @{ Authorization = "MediaBrowser Token=`"${'$'}jfKey`"" } -Uri "${'$'}jf/Sessions?activeWithinSeconds=180"
            |    if (${'$'}s | Where-Object { ${'$'}_.NowPlayingItem }) { ${'$'}busy = ${'$'}true }
            |  } catch {}
            |  foreach (${'$'}a in ${'$'}arr) {
            |    try {
            |      ${'$'}q = Invoke-RestMethod -TimeoutSec 8 -Headers @{ 'X-Api-Key' = ${'$'}a[1] } -Uri "${'$'}(${'$'}a[0])/api/v3/queue?pageSize=100"
            |      if (${'$'}q.records | Where-Object { ${'$'}_.status -eq 'downloading' }) { ${'$'}busy = ${'$'}true }
            |    } catch {}
            |  }
            |  # ES_CONTINUOUS | ES_SYSTEM_REQUIRED while busy, ES_CONTINUOUS alone lets it sleep again
            |  if (${'$'}busy) { [Sykino.Power]::SetThreadExecutionState(0x80000001) | Out-Null } else { [Sykino.Power]::SetThreadExecutionState(0x80000000) | Out-Null }
            |  Start-Sleep -Seconds 60
            |}
            |""".trimMargin())
        val run = "powershell.exe -NoProfile -WindowStyle Hidden -ExecutionPolicy Bypass -File \"${script.absolutePath}\""
        val p = ProcessBuilder("schtasks", "/Create", "/F", "/SC", "ONLOGON", "/TN", "Sykino keep server awake", "/TR", run)
            .redirectErrorStream(true).start()
        p.waitFor(20, java.util.concurrent.TimeUnit.SECONDS)
        if (p.exitValue() != 0) return "Windows didn't take the task"
        ProcessBuilder("schtasks", "/Run", "/TN", "Sykino keep server awake").redirectErrorStream(true).start().waitFor(20, java.util.concurrent.TimeUnit.SECONDS)
        return null
    }
}
