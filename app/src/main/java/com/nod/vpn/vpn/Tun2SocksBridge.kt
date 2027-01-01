package com.nod.vpn.vpn

import android.content.Context
import hev.htproxy.TProxyService
import java.io.File

object Tun2SocksBridge {

    // Standard 1500 MTU prevents lwIP/TUN fragmentation stalls on parallel CDN image connections (e.g. Instagram)
    const val TUN_MTU = 1500
    const val TUN_IPV4 = "198.18.0.1"
    const val TUN_IPV6 = "fc00::1"

    fun start(
        context: Context,
        tunFd: Int,
        socksHost: String,
        socksPort: Int
    ) {
        require(tunFd >= 0) { "Invalid TUN file descriptor: $tunFd" }
        val configFile = writeConfigFile(context, socksHost, socksPort)
        TProxyService.TProxyStartService(configFile.absolutePath, tunFd)
    }

    fun stop() {
        runCatching {
            TProxyService.TProxyStopService()
        }
    }

    fun isRunning(): Boolean = runCatching {
        TProxyService.TProxyIsRunning()
    }.getOrDefault(false)

    private fun writeConfigFile(
        context: Context,
        socksHost: String,
        socksPort: Int
    ): File {
        val yaml = buildString {
            appendLine("tunnel:")
            appendLine("  name: tun0")
            appendLine("  mtu: $TUN_MTU")
            appendLine("  multi-queue: false")
            appendLine("  ipv4: $TUN_IPV4")
            appendLine("  ipv6: '$TUN_IPV6'")
            appendLine()
            appendLine("socks5:")
            appendLine("  port: $socksPort")
            appendLine("  address: $socksHost")
            appendLine("  udp: 'udp'")
            appendLine()
            appendLine("misc:")
            appendLine("  task-stack-size: 81920")
            appendLine("  connect-timeout: 5000")
            appendLine("  tcp-read-write-timeout: 300000")
            appendLine("  udp-read-write-timeout: 60000")
            appendLine("  log-level: error")
        }
        return File(context.filesDir, "hev-socks5-tunnel.yaml").apply {
            writeText(yaml, Charsets.UTF_8)
        }
    }
}
