package com.qiyi.companion.data.network

import okhttp3.OkHttpClient

/**
 * Shared base [OkHttpClient] so all subsystems (LLM streaming, Cloud TTS, WebSearch, WebClipper,
 * MCP, Music, LAN Sync, Custom HTTP tools) share a single Dispatcher thread pool and HTTP/2
 * ConnectionPool via [newBuilder], eliminating 8 isolated connection/thread pools and enabling
 * TLS/HTTP2 reuse (e.g., LLM + Cloud TTS on the same provider).
 */
object QiYiHttp {
    val sharedClient: OkHttpClient by lazy { OkHttpClient() }

    fun newBuilder(): OkHttpClient.Builder = sharedClient.newBuilder()
}
