package com.erfanbagheri.controlix.ir.climate

import android.content.res.AssetManager

data class ClimateRemoteInfo(
    val id: String,
    val description: String,
    val file: String,
)

/**
 * Reads the bundled irlingo climate catalog from assets. [openText] is a
 * plain path reader so the catalog is unit-testable without Android.
 */
class ClimateCatalog(private val openText: (String) -> String) {
    val remotes: List<ClimateRemoteInfo> by lazy {
        val root = ClimateJson.parse(openText("index.json")) as? JsonValue.Obj
            ?: throw IllegalStateException("irlingo climate index is not an object")
        val entries = root.values["remotes"] as? JsonValue.Arr
            ?: throw IllegalStateException("irlingo climate index has no remotes")
        entries.values.mapNotNull { raw ->
            val entry = raw as? JsonValue.Obj ?: return@mapNotNull null
            val id = (entry.values["id"] as? JsonValue.Str)?.value ?: return@mapNotNull null
            val description = (entry.values["description"] as? JsonValue.Str)?.value ?: ""
            val file = (entry.values["file"] as? JsonValue.Str)?.value ?: return@mapNotNull null
            ClimateRemoteInfo(id, description, file)
        }
    }

    fun info(id: String): ClimateRemoteInfo? = remotes.firstOrNull { it.id == id }

    fun load(id: String): ClimateRemote? {
        val entry = info(id) ?: return null
        return ClimateRemote.parse(id, openText(entry.file))
    }

    companion object {
        fun fromAssets(assets: AssetManager, root: String = "irlingo_climate"): ClimateCatalog =
            ClimateCatalog { path ->
                assets.open("$root/$path").bufferedReader(Charsets.UTF_8).use { it.readText() }
            }
    }
}
