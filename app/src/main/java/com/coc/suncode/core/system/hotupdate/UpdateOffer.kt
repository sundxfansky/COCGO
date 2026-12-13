package com.coc.suncode.core.system.hotupdate

import com.google.gson.JsonObject

/** A forced minimum survives newer optional releases, but never authorizes a downgrade. */
internal data class UpdateOffer(
    val kind: String, val version: Long, val minimum: Long, val name: String,
    val size: Long, val digest: String, val signature: String
) {
    fun needed(installed: Long, mode: String?, startup: Boolean): Boolean =
        version > installed && (installed < minimum || mode == "2" || (mode == "1" && startup))

    companion object {
        fun parse(kind: String, item: JsonObject): UpdateOffer {
            val version = item.get("version").asLong
            val minimum = item.get("minimum").asLong
            val name = item.get("fileName").asString
            val size = item.get("size").asLong
            require(version > 0 && minimum in 0..version && item.get("kind").asString == kind)
            when (kind) {
                "jar" -> require(name == "encrypted_$version.jar" && size in 13..(64L shl 20))
                "apk" -> require(name == "sun_$version.apk" && size in 13..(256L shl 20))
                else -> error("未知更新类型")
            }
            return UpdateOffer(kind, version, minimum, name, size, item.get("sha256").asString, item.get("signature").asString)
        }
    }
}
