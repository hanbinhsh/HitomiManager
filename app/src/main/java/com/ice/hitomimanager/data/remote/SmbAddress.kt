package com.ice.hitomimanager.data.remote

import java.net.URI

/** A credential-free address; paths are decoded once and encoded on output. */
data class SmbAddress(val host: String, val port: Int, val share: String, val path: List<String>) {
    val filePath: String get() = path.joinToString("\\")
    val url: String get() = URI("smb", null, host, if (port == 445) -1 else port,
        "/" + (listOf(share) + path).joinToString("/"), null, null).toASCIIString()

    fun child(name: String): SmbAddress {
        require(name.isNotBlank() && name !in listOf(".", "..") && !name.contains('/') && !name.contains('\\')) {
            "SMB 文件名无效"
        }
        return copy(path = path + name)
    }

    fun resolve(relative: String): SmbAddress = copy(path = path + segments(relative))

    fun requireWithin(root: SmbAddress) {
        require(host.equals(root.host, true) && port == root.port && share.equals(root.share, true) &&
            path.take(root.path.size) == root.path) { "SMB 路径不属于当前来源" }
    }

    companion object {
        fun parse(raw: String): SmbAddress {
            val value = raw.trim().replace('\\', '/').removePrefix("//")
            val uri = URI((if (value.contains("://")) value else "smb://$value").replace(" ", "%20"))
            require(uri.scheme.equals("smb", true) && !uri.host.isNullOrBlank()) { "请输入 SMB 地址，例如 smb://192.168.8.1/share" }
            require(uri.userInfo == null && uri.query == null && uri.fragment == null) { "SMB 地址不能包含账号密码、查询参数或片段" }
            val parts = segments(uri.path.orEmpty())
            require(parts.isNotEmpty()) { "SMB 地址需要包含共享名，例如 smb://192.168.8.1/share" }
            val port = if (uri.port == -1) 445 else uri.port
            require(port in 1..65535) { "SMB 端口必须在 1-65535 之间" }
            return SmbAddress(uri.host.lowercase(), port, parts.first(), parts.drop(1))
        }

        private fun segments(raw: String): List<String> = raw.replace('\\', '/').split('/').filter { it.isNotEmpty() }.also {
            require(it.none { segment -> segment == "." || segment == ".." || segment.contains('\u0000') }) { "SMB 路径不能包含 . 或 .." }
        }
    }
}
