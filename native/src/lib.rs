use apfs::{ApfsVolume, EntryKind};
use jni::objects::{JClass, JString};
use jni::sys::jstring;
use jni::JNIEnv;
use serde::Serialize;
use std::collections::hash_map::DefaultHasher;
use std::fs::{self, File};
use std::hash::{Hash, Hasher};
use std::io::{BufReader, Write};
use std::path::{Path, PathBuf};
use std::time::UNIX_EPOCH;
use udif::{DmgArchive, PartitionType};

const MAX_WALK_ENTRIES: usize = 250_000;
const MAX_COMPRESSED_FILE_IN_MEMORY: u64 = 1024 * 1024 * 1024;

#[derive(Serialize)]
struct VolumeRecord {
    index: usize,
    name: String,
    encrypted: bool,
    sealed: bool,
    role: u16,
    error: Option<String>,
}

#[derive(Serialize)]
struct EntryRecord {
    volume_index: usize,
    name: String,
    path: String,
    size: u64,
    is_dir: bool,
}

#[derive(Serialize)]
struct DmgIndex {
    filesystem: String,
    volumes: Vec<VolumeRecord>,
    entries: Vec<EntryRecord>,
    warnings: Vec<String>,
}

#[derive(Serialize)]
struct ResultMessage {
    ok: bool,
    message: String,
    bytes: u64,
}

fn cache_partition_path(dmg_path: &Path, cache_dir: &Path) -> Result<PathBuf, String> {
    let canonical = fs::canonicalize(dmg_path)
        .map_err(|e| format!("DMG tidak dapat dibuka: {e}"))?;
    let metadata = fs::metadata(&canonical).map_err(|e| e.to_string())?;
    let modified = metadata.modified().ok()
        .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
        .map(|d| d.as_nanos()).unwrap_or(0);
    let mut hasher = DefaultHasher::new();
    canonical.to_string_lossy().hash(&mut hasher);
    metadata.len().hash(&mut hasher);
    modified.hash(&mut hasher);
    fs::create_dir_all(cache_dir).map_err(|e| format!("Folder cache gagal dibuat: {e}"))?;
    Ok(cache_dir.join(format!("apfs-{:016x}.partition", hasher.finish())))
}

fn ensure_apfs_partition(dmg_path: &Path, cache_dir: &Path) -> Result<PathBuf, String> {
    let raw_path = cache_partition_path(dmg_path, cache_dir)?;
    let mut dmg = DmgArchive::open(dmg_path)
        .map_err(|e| format!("DMG gagal dibaca: {e}"))?;
    let partitions = dmg.partitions();
    let partition = partitions.iter()
        .filter(|p| p.partition_type == PartitionType::Apfs)
        .max_by_key(|p| p.size)
        .ok_or_else(|| {
            let hfs = partitions.iter().any(|p| p.partition_type.is_hfs_compatible());
            if hfs {
                "DMG ini berisi HFS+/HFSX, bukan APFS. Gunakan pembaca arsip biasa.".to_string()
            } else {
                "Partisi APFS tidak ditemukan di dalam DMG.".to_string()
            }
        })?;

    if raw_path.exists() {
        let current = fs::metadata(&raw_path).map(|m| m.len()).unwrap_or(0);
        if current == partition.size && current > 0 {
            return Ok(raw_path);
        }
        let _ = fs::remove_file(&raw_path);
    }

    dmg.extract_partition_to_file(partition.id, &raw_path)
        .map_err(|e| {
            let _ = fs::remove_file(&raw_path);
            format!("Gagal menyiapkan partisi APFS: {e}")
        })?;
    let actual = fs::metadata(&raw_path).map_err(|e| e.to_string())?.len();
    if actual != partition.size {
        let _ = fs::remove_file(&raw_path);
        return Err(format!("Ukuran partisi tidak cocok: {actual} dari {} byte", partition.size));
    }
    Ok(raw_path)
}

fn build_index(dmg_path: &str, cache_directory: &str) -> Result<String, String> {
    let dmg = Path::new(dmg_path);
    let cache = Path::new(cache_directory);
    let raw_path = ensure_apfs_partition(dmg, cache)?;
    let mut volume_reader = BufReader::new(
        File::open(&raw_path).map_err(|e| format!("Cache APFS tidak dapat dibuka: {e}"))?
    );
    let found = ApfsVolume::volumes(&mut volume_reader)
        .map_err(|e| format!("Struktur container APFS tidak valid: {e}"))?;

    let mut result = DmgIndex {
        filesystem: "APFS".to_string(),
        volumes: Vec::new(),
        entries: Vec::new(),
        warnings: Vec::new(),
    };

    for slot in found {
        let details = match slot.details {
            Ok(details) => details,
            Err(error) => {
                result.volumes.push(VolumeRecord {
                    index: slot.index,
                    name: format!("Volume {}", slot.index),
                    encrypted: false,
                    sealed: false,
                    role: 0,
                    error: Some(error.to_string()),
                });
                result.warnings.push(format!("Volume slot {} tidak dapat dibaca: {error}", slot.index));
                continue;
            }
        };

        result.volumes.push(VolumeRecord {
            index: slot.index,
            name: details.name.clone(),
            encrypted: details.encrypted,
            sealed: details.sealed,
            role: details.role,
            error: None,
        });

        if details.encrypted {
            result.warnings.push(format!(
                "Volume '{}' terenkripsi; isinya tidak dapat dibaca tanpa kunci yang sah.",
                details.name
            ));
            continue;
        }

        let reader = BufReader::new(
            File::open(&raw_path).map_err(|e| format!("Gagal membuka volume {}: {e}", details.name))?
        );
        let mut volume = ApfsVolume::open_volume(reader, slot.index)
            .map_err(|e| format!("Volume '{}' gagal dipasang: {e}", details.name))?;
        volume.set_max_in_memory(Some(MAX_COMPRESSED_FILE_IN_MEMORY));
        let walk = volume.walk()
            .map_err(|e| format!("Gagal menelusuri volume '{}': {e}", details.name))?;

        for item in walk {
            if result.entries.len() >= MAX_WALK_ENTRIES {
                result.warnings.push(format!(
                    "Daftar dibatasi sampai {MAX_WALK_ENTRIES} entri untuk menjaga memori."
                ));
                break;
            }
            let entry_path = match item.path_str() {
                Ok(path) if !path.is_empty() && path != "/" => path,
                Ok(_) => continue,
                Err(error) => {
                    result.warnings.push(format!("Nama file non-UTF-8 di volume '{}': {error}", details.name));
                    continue;
                }
            };
            let name = entry_path.rsplit('/').next().unwrap_or(&entry_path).to_string();
            let is_dir = matches!(item.entry.kind, EntryKind::Directory);
            result.entries.push(EntryRecord {
                volume_index: slot.index,
                name,
                path: entry_path,
                size: item.entry.size,
                is_dir,
            });
        }
    }

    serde_json::to_string(&result).map_err(|e| format!("Gagal membentuk indeks APFS: {e}"))
}

fn extract_file(
    dmg_path: &str,
    cache_directory: &str,
    volume_index: usize,
    entry_path: &str,
    destination: &str,
) -> Result<String, String> {
    if !entry_path.starts_with('/') || entry_path.contains("\0") {
        return Err("Path file APFS tidak valid.".to_string());
    }
    let raw_path = ensure_apfs_partition(Path::new(dmg_path), Path::new(cache_directory))?;
    let reader = BufReader::new(
        File::open(&raw_path).map_err(|e| format!("Cache APFS tidak dapat dibuka: {e}"))?
    );
    let mut volume = ApfsVolume::open_volume(reader, volume_index)
        .map_err(|e| format!("Volume APFS gagal dibuka: {e}"))?;
    volume.set_max_in_memory(Some(MAX_COMPRESSED_FILE_IN_MEMORY));

    let metadata = volume.stat(entry_path)
        .map_err(|e| format!("Metadata file gagal dibaca: {e}"))?;
    if metadata.kind != EntryKind::File && metadata.kind != EntryKind::Symlink {
        return Err("Entri yang dipilih bukan file.".to_string());
    }

    let dest = Path::new(destination);
    if let Some(parent) = dest.parent() {
        fs::create_dir_all(parent).map_err(|e| format!("Folder tujuan gagal dibuat: {e}"))?;
    }
    let mut output = File::create(dest).map_err(|e| format!("File tujuan gagal dibuat: {e}"))?;
    match volume.read_file_to(entry_path, &mut output) {
        Ok(bytes) => {
            output.flush().map_err(|e| e.to_string())?;
            Ok(serde_json::to_string(&ResultMessage {
                ok: true,
                message: "File berhasil diekstrak dari APFS.".to_string(),
                bytes,
            }).unwrap_or_else(|_| "{\"ok\":true}".to_string()))
        }
        Err(error) => {
            drop(output);
            let _ = fs::remove_file(dest);
            Err(format!("Pembacaan file APFS gagal: {error}"))
        }
    }
}

fn read_string(env: &mut JNIEnv, value: &JString) -> Result<String, String> {
    env.get_string(value)
        .map(|s| s.into())
        .map_err(|e| format!("Argumen JNI tidak valid: {e}"))
}

fn return_string(env: &mut JNIEnv, value: String) -> jstring {
    match env.new_string(value) {
        Ok(string) => string.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_forreal_ipsw_ApfsNative_listDmgNative(
    mut env: JNIEnv,
    _class: JClass,
    dmg_path: JString,
    cache_directory: JString,
) -> jstring {
    let outcome = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        let path = read_string(&mut env, &dmg_path)?;
        let cache = read_string(&mut env, &cache_directory)?;
        build_index(&path, &cache)
    }));
    let response = match outcome {
        Ok(Ok(json)) => json,
        Ok(Err(error)) => serde_json::json!({"error": error}).to_string(),
        Err(_) => serde_json::json!({"error": "Native APFS reader mengalami kesalahan internal."}).to_string(),
    };
    return_string(&mut env, response)
}

#[no_mangle]
pub extern "system" fn Java_com_forreal_ipsw_ApfsNative_extractDmgFileNative(
    mut env: JNIEnv,
    _class: JClass,
    dmg_path: JString,
    cache_directory: JString,
    volume_index: i32,
    entry_path: JString,
    destination: JString,
) -> jstring {
    let outcome = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        let path = read_string(&mut env, &dmg_path)?;
        let cache = read_string(&mut env, &cache_directory)?;
        let entry = read_string(&mut env, &entry_path)?;
        let dest = read_string(&mut env, &destination)?;
        if volume_index < 0 {
            return Err("Indeks volume tidak valid.".to_string());
        }
        extract_file(&path, &cache, volume_index as usize, &entry, &dest)
    }));
    let response = match outcome {
        Ok(Ok(json)) => json,
        Ok(Err(error)) => serde_json::json!({"ok":false,"error":error}).to_string(),
        Err(_) => serde_json::json!({"ok":false,"error":"Native APFS reader mengalami kesalahan internal."}).to_string(),
    };
    return_string(&mut env, response)
}
