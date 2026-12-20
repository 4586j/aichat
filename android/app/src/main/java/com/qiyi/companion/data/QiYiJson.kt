package com.qiyi.companion.data

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json

/**
 * Shared thread-safe [Json] configurations eliminating redundant per-class / per-call allocations.
 */
@OptIn(ExperimentalSerializationApi::class)
object QiYiJson {
    val Loose: Json = Json { ignoreUnknownKeys = true }
    val Lenient: Json = Json { ignoreUnknownKeys = true; isLenient = true }
    val WithDefaults: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    val NoNulls: Json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    val Pretty: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }
}
