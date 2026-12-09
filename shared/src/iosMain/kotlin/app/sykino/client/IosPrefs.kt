// Copyright (C) 2026 Goodborn. Part of Sykino, under the GNU GPL 3.0 or later plus the terms in NOTICE.
// SPDX-License-Identifier: GPL-3.0-or-later

package app.sykino.client

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.CoreFoundation.CFDictionaryAddValue
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFMutableDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringRef
import platform.CoreFoundation.CFTypeRef
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSData
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDefaults
import platform.Foundation.create
import platform.Foundation.dataUsingEncoding
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlock
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecReturnData
import platform.Security.kSecValueData

/**
 * The iPhone's settings store (UserDefaults), one name per group of keys like Android's files. The sign-in token is
 * kept in the Keychain instead, where only Sykino can read it; should the Keychain refuse, it stays in the settings.
 */
class IosPrefs(private val name: String) : Prefs {
    private val d = NSUserDefaults.standardUserDefaults
    private fun k(key: String) = "$name.$key"
    private fun secret(key: String) = name == "session" && key in SECRET

    override fun getString(key: String, def: String?): String? {
        if (secret(key)) Keychain.get(k(key))?.let { return it }
        return d.stringForKey(k(key)) ?: def
    }

    override fun putString(key: String, value: String?) {
        if (secret(key)) {
            if (value.isNullOrEmpty()) Keychain.remove(k(key))
            else if (Keychain.put(k(key), value)) { d.removeObjectForKey(k(key)); return }
        }
        if (value == null) d.removeObjectForKey(k(key)) else d.setObject(value, k(key))
    }

    override fun getBoolean(key: String, def: Boolean) = if (d.objectForKey(k(key)) == null) def else d.boolForKey(k(key))
    override fun putBoolean(key: String, value: Boolean) = d.setBool(value, k(key))
    override fun getInt(key: String, def: Int) = if (d.objectForKey(k(key)) == null) def else d.integerForKey(k(key)).toInt()
    override fun putInt(key: String, value: Int) = d.setInteger(value.toLong(), k(key))
    override fun getStringSet(key: String): Set<String> = d.arrayForKey(k(key))?.filterIsInstance<String>()?.toSet() ?: emptySet()
    override fun putStringSet(key: String, value: Set<String>) = d.setObject(value.toList(), k(key))

    companion object { val SECRET = setOf("token") }
}

/** Generic passwords in the Keychain, readable after the phone's first unlock (so background looks can sign in). */
@OptIn(ExperimentalForeignApi::class)
internal object Keychain {
    private const val SERVICE = "app.sykino.session"

    private fun query(account: String, vararg extra: Pair<CFStringRef?, CFTypeRef?>): CFMutableDictionaryRef? {
        val q = CFDictionaryCreateMutable(null, 0, kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr)
        CFDictionaryAddValue(q, kSecClass, kSecClassGenericPassword)
        CFDictionaryAddValue(q, kSecAttrService, CFBridgingRetain(SERVICE))
        CFDictionaryAddValue(q, kSecAttrAccount, CFBridgingRetain(account))
        for ((key, value) in extra) CFDictionaryAddValue(q, key, value)
        return q
    }

    fun get(account: String): String? = runCatching {
        memScoped {
            val q = query(account, kSecReturnData to kCFBooleanTrue, kSecMatchLimit to kSecMatchLimitOne)
            val out = alloc<CFTypeRefVar>()
            val status = SecItemCopyMatching(q, out.ptr)
            CFRelease(q)
            if (status != errSecSuccess) return@memScoped null
            val data = CFBridgingRelease(out.value) as? NSData ?: return@memScoped null
            NSString.create(data = data, encoding = NSUTF8StringEncoding)?.toString()
        }
    }.getOrNull()

    fun put(account: String, value: String): Boolean = runCatching {
        remove(account)
        val data = (value as NSString).dataUsingEncoding(NSUTF8StringEncoding) ?: return false
        val q = query(account, kSecValueData to CFBridgingRetain(data), kSecAttrAccessible to kSecAttrAccessibleAfterFirstUnlock)
        val status = SecItemAdd(q, null)
        CFRelease(q)
        status == errSecSuccess
    }.getOrDefault(false)

    fun remove(account: String) {
        runCatching { val q = query(account); SecItemDelete(q); CFRelease(q) }
    }
}
