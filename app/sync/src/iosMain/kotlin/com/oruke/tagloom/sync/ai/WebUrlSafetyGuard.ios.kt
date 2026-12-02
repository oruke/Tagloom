package com.oruke.tagloom.sync.ai

/**
 * 在 iOS 平台执行静态主机名与私网 IP 字面量安全初筛。
 *
 * @param host 已规范化的目标主机名或 IP 字面量。
 * @return 未命中内网、回环或保留域名特征时返回真。
 */
internal actual fun isPublicWebHostSafe(host: String): Boolean =
    WebUrlSafetyGuard.isHostNameSyntacticallyPublic(host)
