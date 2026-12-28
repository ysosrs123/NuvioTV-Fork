package com.nuvio.tv.core.network

import okhttp3.HttpUrl

private val NUMBER_ADDRESS = Regex("""\d{1,3}(\.\d{1,3}){3}""")

/**
 * The part of [host] a viewer may read and Arc may keep: the registered domain, or a number address as it is. The names
 * in front of the domain can hold a login.
 */
internal fun streamSite(host: String, registeredDomain: (String) -> String? = ::registeredDomain): String {
    val name = normalizeHost(host)
    if (':' in name || NUMBER_ADDRESS.matches(name)) return name
    val domain = runCatching { registeredDomain(name) }
    // A name nobody can register below, as cloud hosts give to one machine: its ending belongs to many.
    if (domain.isSuccess) return domain.getOrNull() ?: name
    return name.split('.').filter(String::isNotEmpty).takeLast(2).joinToString(".")
}

private fun registeredDomain(host: String): String? =
    HttpUrl.Builder().scheme("https").host(host).build().topPrivateDomain()
