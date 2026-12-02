package com.oruke.tagloom.sync.ai

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/**
 * 在 JVM 桌面与 Android 平台执行真实 DNS 解析，逐一校验所有解析出的 IP 地址均为公网单播地址。
 *
 * 防止攻击者通过公网域名解析指向 `127.0.0.1`、`169.254.169.254` 或内网段绕过字面量主机校验。
 *
 * @param host 已规范化的目标主机名或 IP 字面量。
 * @return 解析成功且所有返回 IP 均不属于回环、私网、链路本地或保留网段时返回真。
 */
internal actual fun isPublicWebHostSafe(host: String): Boolean {
    if (!WebUrlSafetyGuard.isHostNameSyntacticallyPublic(host)) return false
    val addresses = runCatching { InetAddress.getAllByName(host) }.getOrNull() ?: return false
    if (addresses.isEmpty()) return false
    return addresses.all(::isPublicInetAddress)
}

/**
 * 判断单个解析后的 [InetAddress] 是否属于可安全抓取的公网单播地址。
 *
 * @param address 待校验 IP 地址对象。
 * @return 属于公网单播地址时返回真。
 */
private fun isPublicInetAddress(address: InetAddress): Boolean {
    if (address.isAnyLocalAddress ||
        address.isLoopbackAddress ||
        address.isLinkLocalAddress ||
        address.isSiteLocalAddress ||
        address.isMulticastAddress
    ) {
        return false
    }
    return when (address) {
        is Inet4Address -> {
            val bytes = address.address
            val a = bytes[0].toInt() and 0xFF
            val b = bytes[1].toInt() and 0xFF
            val c = bytes[2].toInt() and 0xFF
            // 排除 0.0.0.0/8、100.64.0.0/10(CGNAT)、192.0.0.0/24、192.0.2.0/24、198.18.0.0/15、240.0.0.0/4
            when {
                a == 0 -> false
                a == 100 && b in 64..127 -> false
                a == 192 && b == 0 && (c == 0 || c == 2) -> false
                a == 198 && b in 18..19 -> false
                a >= 240 -> false
                else -> true
            }
        }
        is Inet6Address -> {
            val bytes = address.address
            val first = bytes[0].toInt() and 0xFF
            // 排除 fc00::/7 (Unique Local) 及映射 IPv4 私有地址
            if ((first and 0xFE) == 0xFC) return false
            true
        }
        else -> false
    }
}
