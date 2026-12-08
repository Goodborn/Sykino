package app.sykino.client

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import app.sykino.client.data.Jellyfin
import app.sykino.client.data.Session
import app.sykino.client.data.letTvIn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import app.sykino.json.JSONArray
import app.sykino.json.JSONObject

/**
 * The little door Sykino Office (a separate app) comes through: which server this Sykino is signed in to, and a yes
 * to Sykino Office's own sign-in code, so it gets in without anyone typing or tapping. Only apps signed with
 * Sykino's own key may knock (app.sykino.permission.OFFICE); the sign-in itself never leaves Sykino.
 */
class OfficeDoor : ContentProvider() {
    override fun onCreate() = true

    private val platform by lazy { AndroidPlatform(context!!.applicationContext, "", 0) }
    private fun session() = Session(platform.prefs("session"))

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val s = session()
        if (!s.signedIn) return null
        return when (method) {
            "server" -> Bundle().apply {
                putString("json", JSONObject().put("id", s.serverId).put("name", s.serverName).put("address", s.serverUrl)
                    .put("addresses", JSONArray(s.addresses(s.serverId))).put("user", s.userName).put("admin", s.isAdmin).toString())
            }
            // an administrator's yes only: Sykino Office reads the server's apps, which only they may see
            "letIn" -> Bundle().apply {
                val code = arg?.filter { it.isDigit() }.orEmpty()
                val ok = s.isAdmin && code.isNotEmpty() && runBlocking {
                    withTimeoutOrNull(15_000) { Jellyfin(s, platform.deviceName).letTvIn(code) == null } ?: false
                }
                putBoolean("ok", ok)
            }
            else -> null
        }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}
