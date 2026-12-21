package com.example.core.database

import androidx.room.TypeConverter
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory

class Converters {

    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val stringListAdapter = moshi.adapter<List<String>>(
        Types.newParameterizedType(List::class.java, String::class.java)
    )

    private val stringMapAdapter = moshi.adapter<Map<String, String>>(
        Types.newParameterizedType(Map::class.java, String::class.java, String::class.java)
    )

    @TypeConverter
    fun fromStringList(value: List<String>): String = stringListAdapter.toJson(value)

    @TypeConverter
    fun toStringList(json: String?): List<String> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching { stringListAdapter.fromJson(json) }.getOrNull().orEmpty()
    }

    @TypeConverter
    fun fromStringMap(value: Map<String, String>): String = stringMapAdapter.toJson(value)

    @TypeConverter
    fun toStringMap(json: String?): Map<String, String> {
        if (json.isNullOrBlank()) return emptyMap()
        return runCatching { stringMapAdapter.fromJson(json) }.getOrNull().orEmpty()
    }

    @TypeConverter
    fun fromProtocol(value: ProtocolType): String = value.name

    @TypeConverter
    fun toProtocol(value: String): ProtocolType =
        runCatching { ProtocolType.valueOf(value) }.getOrDefault(ProtocolType.SSH)

    @TypeConverter
    fun fromProxy(value: ProxyType): String = value.name

    @TypeConverter
    fun toProxy(value: String): ProxyType =
        runCatching { ProxyType.valueOf(value) }.getOrDefault(ProxyType.NONE)

    @TypeConverter
    fun fromKeyAlgorithm(value: KeyAlgorithm): String = value.name

    @TypeConverter
    fun toKeyAlgorithm(value: String): KeyAlgorithm =
        runCatching { KeyAlgorithm.valueOf(value) }.getOrDefault(KeyAlgorithm.ED25519)

    @TypeConverter
    fun fromPortForwardType(value: PortForwardType): String = value.name

    @TypeConverter
    fun toPortForwardType(value: String): PortForwardType =
        runCatching { PortForwardType.valueOf(value) }.getOrDefault(PortForwardType.LOCAL)
}
