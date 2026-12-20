package com.audnext.reader.core

import java.security.MessageDigest
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNamingStrategy
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement

@OptIn(ExperimentalSerializationApi::class)
val json = Json {
    namingStrategy = JsonNamingStrategy.SnakeCase
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
}

fun ByteArray.hex(): String =
    buildString(size * 2) {
        val alphabet = "0123456789abcdef"
        for (byte in this@hex) {
            append(alphabet[byte.toInt() shr 4 and 15])
            append(alphabet[byte.toInt() and 15])
        }
    }

fun String.digest() = MessageDigest.getInstance("SHA-256").digest(toByteArray()).hex()

fun JsonElement.canonical(): JsonElement =
    when (this) {
        is JsonObject -> JsonObject(toSortedMap().mapValues { it.value.canonical() })
        is JsonArray -> JsonArray(map { it.canonical() })
        else -> this
    }

inline fun <reified T> canonicalBody(value: T): String = json.encodeToJsonElement(value).canonical().toString()
