package com.forreal.ipsw

import org.json.JSONObject
import java.io.File

data class ApfsVolumeInfo(
    val index: Int,
    val name: String,
    val encrypted: Boolean,
    val sealed: Boolean,
    val role: Int,
    val error: String?
)

data class ApfsIndex(
    val volumes: List<ApfsVolumeInfo>,
    val entries: List<Item>,
    val warnings: List<String>
)

class ApfsNative private constructor() {
    companion object {
        init {
            System.loadLibrary("ipsw_dmg")
        }

        @JvmStatic external fun listDmgNative(dmgPath: String, cacheDirectory: String): String
        @JvmStatic external fun extractDmgFileNative(
            dmgPath: String,
            cacheDirectory: String,
            volumeIndex: Int,
            entryPath: String,
            destination: String
        ): String

        fun listDmg(file: File, cacheDirectory: File): ApfsIndex? {
            val raw = JSONObject(listDmgNative(file.absolutePath, cacheDirectory.absolutePath))
            raw.optString("error").takeIf { it.isNotBlank() }?.let {
                val isOtherFilesystem = it.contains("Partisi APFS tidak ditemukan", ignoreCase = true) ||
                    it.contains("bukan APFS", ignoreCase = true)
                if (isOtherFilesystem) return null
                error(it)
            }
            val volumesJson = raw.optJSONArray("volumes") ?: error("Daftar volume APFS kosong.")
            val volumes = buildList {
                for (i in 0 until volumesJson.length()) {
                    val item = volumesJson.getJSONObject(i)
                    add(
                        ApfsVolumeInfo(
                            index = item.optInt("index", -1),
                            name = item.optString("name", "Volume $i"),
                            encrypted = item.optBoolean("encrypted", false),
                            sealed = item.optBoolean("sealed", false),
                            role = item.optInt("role", 0),
                            error = item.optString("error").takeIf { it.isNotBlank() }
                        )
                    )
                }
            }
            val entriesJson = raw.optJSONArray("entries")
            val entries = buildList {
                if (entriesJson != null) for (i in 0 until entriesJson.length()) {
                    val item = entriesJson.getJSONObject(i)
                    val volumeIndex = item.optInt("volume_index", -1)
                    if (volumeIndex < 0) continue
                    add(
                        Item(
                            name = item.optString("name"),
                            path = item.optString("path"),
                            size = item.optLong("size", 0L),
                            isDir = item.optBoolean("is_dir", false),
                            volumeIndex = volumeIndex
                        )
                    )
                }
            }
            val warningsJson = raw.optJSONArray("warnings")
            val warnings = buildList {
                if (warningsJson != null) for (i in 0 until warningsJson.length()) add(warningsJson.optString(i))
            }
            return ApfsIndex(volumes, entries, warnings)
        }

        fun extractFile(
            file: File,
            cacheDirectory: File,
            item: Item,
            destination: File
        ) {
            val volume = item.volumeIndex ?: error("Entri ini bukan file APFS.")
            val result = JSONObject(
                extractDmgFileNative(
                    file.absolutePath,
                    cacheDirectory.absolutePath,
                    volume,
                    item.path,
                    destination.absolutePath
                )
            )
            if (!result.optBoolean("ok", false)) {
                destination.delete()
                error(result.optString("error", "Ekstraksi APFS gagal."))
            }
        }
    }
}
