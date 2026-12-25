//! Scala `LocalFileBlobStorage`: the local-filesystem [`BlobStorage`] adapter (default for dev & single-node
//! deployments).

use std::io::{self, Write};
use std::path::{Component, Path, PathBuf};

use async_trait::async_trait;
use futures::StreamExt;
use mp_shared::{
    BlobContent, BlobError, BlobInfo, BlobKey, BlobStorage, ByteSize, ByteStream, MediaType,
};
use tempfile::TempPath;
use tokio::io::AsyncWriteExt;

use crate::byte_channels::{blocking, io_error, read_file_stream};

/// Local-filesystem [`BlobStorage`].
///
/// Layout: `<root>/<key>` holds the bytes, `<root>/<key>.meta` the content type (sizes come from the file). Keys
/// are resolved strictly inside `root` (lexically: `..` segments of unchecked keys may not escape it).
///
/// Writes stream into a `.upload-*.tmp` file next to the target (no [`BlobKey`] segment may start with `.`, so a
/// temp file can never be addressed — not read, served, moved nor overwritten through a key) and are committed with
/// an atomic rename; the temp file is removed whatever ends the write — completion, the body's own `Err`, a panic
/// or the future being dropped.
#[derive(Debug, Clone)]
pub struct LocalFileBlobStorage {
    root: PathBuf,
}

/// Lexical normalisation (Java `Path.normalize`): drops `.`, resolves `..` against the preceding segment.
fn normalize(path: &Path) -> PathBuf {
    let mut out = PathBuf::new();
    for component in path.components() {
        match component {
            Component::CurDir => {}
            Component::ParentDir => {
                if !out.pop() {
                    out.push("..");
                }
            }
            other => out.push(other.as_os_str()),
        }
    }
    out
}

fn meta_path(path: &Path) -> PathBuf {
    let mut name = path.file_name().unwrap_or_default().to_os_string();
    name.push(".meta");
    path.with_file_name(name)
}

/// A fresh, empty `.upload-*.tmp` file beside `target` (parent directories created). Deleted when dropped.
fn temp_beside(target: &Path) -> io::Result<tempfile::NamedTempFile> {
    let parent = target
        .parent()
        .ok_or_else(|| io::Error::other("blob path has no parent"))?;
    std::fs::create_dir_all(parent)?;
    tempfile::Builder::new()
        .prefix(".upload-")
        .suffix(".tmp")
        .tempfile_in(parent)
}

/// Atomically renames a staged temp file into place (replacing `target`); a failed rename deletes the temp file.
fn commit(tmp: TempPath, target: &Path) -> io::Result<()> {
    tmp.persist(target).map_err(|e| e.error)
}

fn remove_if_exists(path: &Path) -> io::Result<()> {
    match std::fs::remove_file(path) {
        Err(e) if e.kind() == io::ErrorKind::NotFound => Ok(()),
        other => other,
    }
}

impl LocalFileBlobStorage {
    /// Stores objects under `root` (created on first write). A relative `root` is resolved against the current
    /// directory.
    pub fn new(root: impl AsRef<Path>) -> LocalFileBlobStorage {
        let absolute =
            std::path::absolute(root.as_ref()).unwrap_or_else(|_| root.as_ref().to_path_buf());
        LocalFileBlobStorage {
            root: normalize(&absolute),
        }
    }

    pub fn root(&self) -> &Path {
        &self.root
    }

    fn resolve(&self, key: &BlobKey) -> Result<PathBuf, BlobError> {
        let p = normalize(&self.root.join(key.value()));
        if p.starts_with(&self.root) && p != self.root {
            Ok(p)
        } else {
            Err(BlobError::InvalidKey(key.value().to_string()))
        }
    }

    /// Writes the `.meta` sidecar through its own staged temp file.
    async fn write_meta(&self, path: &Path, content_type: &MediaType) -> Result<(), BlobError> {
        let meta = meta_path(path);
        let value = content_type.value().to_string();
        blocking(move || {
            let mut tmp = temp_beside(&meta)?;
            tmp.write_all(value.as_bytes())?;
            commit(tmp.into_temp_path(), &meta)
        })
        .await
    }

    /// Stats an existing file (`None` when absent).
    async fn stat_path(&self, key: &BlobKey, path: PathBuf) -> Result<Option<BlobInfo>, BlobError> {
        let found = blocking(move || {
            if !path.is_file() {
                return Ok(None);
            }
            let meta = meta_path(&path);
            let raw = if meta.is_file() {
                Some(std::fs::read_to_string(&meta)?)
            } else {
                None
            };
            Ok(Some((raw, std::fs::metadata(&path)?.len())))
        })
        .await?;
        let Some((raw, size)) = found else {
            return Ok(None);
        };
        let content_type = match raw {
            None => MediaType::octet_stream(),
            Some(raw) => MediaType::new(&raw).map_err(|reason| {
                BlobError::StorageFailure(format!(
                    "Corrupt metadata for '{}': {reason}",
                    key.value()
                ))
            })?,
        };
        Ok(Some(BlobInfo {
            key: key.clone(),
            content_type,
            size: ByteSize::from_bytes(size as i64),
        }))
    }

    async fn existing(&self, key: &BlobKey) -> Result<(PathBuf, BlobInfo), BlobError> {
        let path = self.resolve(key)?;
        let info = self
            .stat_path(key, path.clone())
            .await?
            .ok_or_else(|| BlobError::NotFound(key.clone()))?;
        Ok((path, info))
    }
}

#[async_trait]
impl BlobStorage for LocalFileBlobStorage {
    async fn put(
        &self,
        key: &BlobKey,
        content_type: &MediaType,
        mut body: ByteStream,
    ) -> Result<BlobInfo, BlobError> {
        let path = self.resolve(key)?;
        let target = path.clone();
        // The TempPath deletes the temp file on every early exit (`?`, panic, dropped future).
        let (file, tmp) = blocking(move || Ok(temp_beside(&target)?.into_parts())).await?;
        let mut file = tokio::fs::File::from_std(file);
        let mut size: u64 = 0;
        while let Some(chunk) = body.next().await {
            let chunk = chunk?;
            file.write_all(&chunk).await.map_err(io_error)?;
            size += chunk.len() as u64;
        }
        file.flush().await.map_err(io_error)?;
        drop(file);
        self.write_meta(&path, content_type).await?;
        blocking(move || commit(tmp, &path)).await?;
        Ok(BlobInfo {
            key: key.clone(),
            content_type: content_type.clone(),
            size: ByteSize::from_bytes(size as i64),
        })
    }

    async fn stat(&self, key: &BlobKey) -> Result<Option<BlobInfo>, BlobError> {
        let path = self.resolve(key)?;
        self.stat_path(key, path).await
    }

    async fn open(&self, key: &BlobKey) -> Result<Option<BlobContent>, BlobError> {
        let path = self.resolve(key)?;
        Ok(self
            .stat_path(key, path.clone())
            .await?
            .map(|info| BlobContent {
                info,
                body: read_file_stream(path),
            }))
    }

    async fn copy(&self, from: &BlobKey, to: &BlobKey) -> Result<BlobInfo, BlobError> {
        let (src, info) = self.existing(from).await?;
        let dst = self.resolve(to)?;
        let target = dst.clone();
        let tmp = blocking(move || {
            let tmp = temp_beside(&target)?.into_temp_path();
            std::fs::copy(&src, &tmp)?;
            Ok(tmp)
        })
        .await?;
        self.write_meta(&dst, &info.content_type).await?;
        blocking(move || commit(tmp, &dst)).await?;
        Ok(BlobInfo {
            key: to.clone(),
            ..info
        })
    }

    async fn move_to(
        &self,
        from: &BlobKey,
        to: &BlobKey,
        content_type: &MediaType,
    ) -> Result<BlobInfo, BlobError> {
        let (src, info) = self.existing(from).await?;
        let dst = self.resolve(to)?;
        self.write_meta(&dst, content_type).await?;
        blocking(move || {
            if src != dst {
                std::fs::rename(&src, &dst)?;
                remove_if_exists(&meta_path(&src))?;
            }
            Ok(())
        })
        .await?;
        Ok(BlobInfo {
            key: to.clone(),
            content_type: content_type.clone(),
            size: info.size,
        })
    }

    async fn delete(&self, key: &BlobKey) -> Result<(), BlobError> {
        let path = self.resolve(key)?;
        blocking(move || {
            remove_if_exists(&path)?;
            remove_if_exists(&meta_path(&path))
        })
        .await
    }
}
