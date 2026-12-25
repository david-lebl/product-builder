//! Scala `ByteChannels`: blocking-call and file ↔ [`ByteStream`] helpers shared by the adapters.

use std::io;
use std::path::PathBuf;

use bytes::Bytes;
use mp_shared::{BlobError, ByteStream};
use tokio::io::AsyncReadExt;

/// Size of the spans a stored object is read back in (64 KiB, Scala `ReadChunkSize`).
pub const READ_CHUNK_SIZE: usize = 64 * 1024;

/// Scala `LocalFileBlobStorage.toBlobError`: the exception message (or its kind) as a storage failure.
pub(crate) fn io_error(e: io::Error) -> BlobError {
    let msg = e.to_string();
    let msg = msg.trim();
    BlobError::StorageFailure(if msg.is_empty() {
        format!("{:?}", e.kind())
    } else {
        msg.to_string()
    })
}

/// Runs one blocking filesystem call on the blocking pool, mapping its `io::Error` with [`io_error`]. A panic inside
/// `f` is re-raised in the caller.
pub(crate) async fn blocking<T, F>(f: F) -> Result<T, BlobError>
where
    T: Send + 'static,
    F: FnOnce() -> io::Result<T> + Send + 'static,
{
    match tokio::task::spawn_blocking(f).await {
        Ok(result) => result.map_err(io_error),
        Err(join) if join.is_panic() => std::panic::resume_unwind(join.into_panic()),
        Err(join) => Err(BlobError::StorageFailure(join.to_string())),
    }
}

enum ReadState {
    Closed(PathBuf),
    Open(tokio::fs::File),
}

/// A stream reading the file at `path` in [`READ_CHUNK_SIZE`] spans (each filled completely except the last). The
/// file is opened when the stream is first polled and closed when it ends, fails or is dropped.
pub(crate) fn read_file_stream(path: PathBuf) -> ByteStream {
    Box::pin(futures::stream::try_unfold(
        Some(ReadState::Closed(path)),
        |state| async move {
            let mut file = match state {
                None => return Ok(None),
                Some(ReadState::Closed(path)) => {
                    tokio::fs::File::open(&path).await.map_err(io_error)?
                }
                Some(ReadState::Open(file)) => file,
            };
            let mut buf = vec![0u8; READ_CHUNK_SIZE];
            let mut filled = 0;
            let mut eof = false;
            while filled < READ_CHUNK_SIZE {
                let n = file.read(&mut buf[filled..]).await.map_err(io_error)?;
                if n == 0 {
                    eof = true;
                    break;
                }
                filled += n;
            }
            if filled == 0 {
                return Ok(None);
            }
            buf.truncate(filled);
            let next = if eof {
                None
            } else {
                Some(ReadState::Open(file))
            };
            Ok(Some((Bytes::from(buf), next)))
        },
    ))
}
