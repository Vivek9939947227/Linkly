using System;
using System.Collections.Generic;
using System.IO;
using System.Threading;
using System.Threading.Tasks;
using LinklyAgent.Protocol;

namespace LinklyAgent.Media;

public sealed record FileTransferStatus(
    uint TransferId,
    string Direction,
    string FileName,
    ulong BytesTransferred,
    ulong TotalBytes,
    int Percent,
    bool Completed,
    string? SavedPath = null,
    string? Error = null
);

public sealed class FileTransferManager
{
    private readonly object _rxLock = new();
    private readonly SemaphoreSlim _txGate = new(1, 1);
    private int _nextTransferId = 1000;

    private IncomingTransfer? _incoming;

    public string ReceivedFolder { get; }

    public event Action<FileTransferStatus>? TransferUpdated;
    public event Action<string>? LogEvent;

    public FileTransferManager()
    {
        string userProfile = Environment.GetFolderPath(Environment.SpecialFolder.UserProfile);
        ReceivedFolder = Path.Combine(userProfile, "Downloads", "Linkly Received");
    }

    public byte[]? HandleIncomingMeta(byte[] plaintext)
    {
        if (!WireCodec.TryDecodeFileMeta(plaintext, out var meta))
        {
            LogEvent?.Invoke("Ignored malformed FILE_META packet");
            return null;
        }

        lock (_rxLock)
        {
            DisposeIncomingLocked(deletePartial: true);

            try
            {
                Directory.CreateDirectory(ReceivedFolder);
                string safeName = SanitizeFileName(meta.FileName);
                string finalPath = GetUniqueFilePath(ReceivedFolder, safeName);

                if (meta.TotalBytes == 0)
                {
                    File.WriteAllBytes(finalPath, Array.Empty<byte>());
                    LogEvent?.Invoke($"RX complete: {safeName} (0 B) -> {finalPath}");
                    TransferUpdated?.Invoke(new FileTransferStatus(
                        meta.TransferId, "Phone -> PC", safeName, 0, 0, 100, true, finalPath));
                    return WireCodec.EncodeFileAck(meta.TransferId, 1, 0);
                }

                var fs = new FileStream(finalPath, FileMode.Create, FileAccess.Write, FileShare.Read, 65536, FileOptions.SequentialScan);
                _incoming = new IncomingTransfer(meta.TransferId, safeName, finalPath, meta.TotalBytes, fs);

                LogEvent?.Invoke($"RX started: {safeName} ({FormatBytes(meta.TotalBytes)})");
                TransferUpdated?.Invoke(new FileTransferStatus(
                    meta.TransferId, "Phone -> PC", safeName, 0, meta.TotalBytes, 0, false, finalPath));
                return WireCodec.EncodeFileAck(meta.TransferId, 0, 0);
            }
            catch (Exception ex)
            {
                LogEvent?.Invoke($"RX failed ({meta.FileName}): {ex.Message}");
                TransferUpdated?.Invoke(new FileTransferStatus(
                    meta.TransferId, "Phone -> PC", meta.FileName, 0, meta.TotalBytes, 0, false, null, ex.Message));
                return WireCodec.EncodeFileAck(meta.TransferId, 2, 0);
            }
        }
    }

    public byte[]? HandleIncomingChunk(byte[] plaintext)
    {
        if (!WireCodec.TryDecodeFileChunk(plaintext, out uint transferId, out uint chunkIndex, out byte[] chunkData))
        {
            return null;
        }

        lock (_rxLock)
        {
            var rx = _incoming;
            if (rx is null || rx.TransferId != transferId)
            {
                return null;
            }

            try
            {
                if (chunkData.Length > 0)
                {
                    rx.Stream.Write(chunkData, 0, chunkData.Length);
                    rx.BytesReceived += (ulong)chunkData.Length;
                }

                int pct = rx.TotalBytes == 0
                    ? 100
                    : (int)Math.Min(100UL, (rx.BytesReceived * 100UL) / rx.TotalBytes);

                bool done = rx.BytesReceived >= rx.TotalBytes;
                if (done)
                {
                    rx.Stream.Flush();
                    rx.Stream.Dispose();
                    string savedPath = rx.FilePath;
                    string fileName = rx.FileName;
                    ulong total = rx.TotalBytes;
                    ulong received = rx.BytesReceived;
                    _incoming = null;

                    LogEvent?.Invoke($"RX saved: {fileName} ({FormatBytes(total)}) -> Downloads\\Linkly Received");
                    TransferUpdated?.Invoke(new FileTransferStatus(
                        transferId, "Phone -> PC", fileName, received, total, 100, true, savedPath));
                    return WireCodec.EncodeFileAck(transferId, 1, received);
                }

                if (pct != rx.LastReportedPercent || (chunkIndex % 4 == 0))
                {
                    rx.LastReportedPercent = pct;
                    TransferUpdated?.Invoke(new FileTransferStatus(
                        transferId, "Phone -> PC", rx.FileName, rx.BytesReceived, rx.TotalBytes, pct, false, rx.FilePath));
                }

                if ((chunkIndex % 16) == 15)
                {
                    return WireCodec.EncodeFileAck(transferId, 0, rx.BytesReceived);
                }

                return null;
            }
            catch (Exception ex)
            {
                string failedName = rx.FileName;
                ulong total = rx.TotalBytes;
                ulong received = rx.BytesReceived;
                DisposeIncomingLocked(deletePartial: true);
                LogEvent?.Invoke($"RX error ({failedName}): {ex.Message}");
                TransferUpdated?.Invoke(new FileTransferStatus(
                    transferId, "Phone -> PC", failedName, received, total, 0, false, null, ex.Message));
                return WireCodec.EncodeFileAck(transferId, 2, received);
            }
        }
    }

    public void HandleIncomingAck(byte[] plaintext)
    {
        if (!WireCodec.TryDecodeFileAck(plaintext, out var ack)) return;
        if (ack.Status == 1)
        {
            LogEvent?.Invoke($"Phone confirmed file #{ack.TransferId} ({FormatBytes(ack.ReceivedBytes)}) saved to Downloads/Linkly");
        }
        else if (ack.Status == 2)
        {
            LogEvent?.Invoke($"Phone reported write error for file #{ack.TransferId}");
        }
    }

    private uint NextTransferId() => (uint)Interlocked.Increment(ref _nextTransferId);

    public async Task<bool> SendFileAsync(
        string filePath,
        Func<MessageType, uint, byte[], Task> sendFrameAsync,
        CancellationToken ct)
    {
        if (!File.Exists(filePath)) return false;

        await _txGate.WaitAsync(ct).ConfigureAwait(false);
        try
        {
            var info = new FileInfo(filePath);
            string fileName = info.Name;
            ulong totalBytes = (ulong)Math.Max(0L, info.Length);
            uint transferId = NextTransferId();
            string mime = GuessMimeType(info.Extension);

            LogEvent?.Invoke($"TX started: {fileName} ({FormatBytes(totalBytes)})");
            TransferUpdated?.Invoke(new FileTransferStatus(
                transferId, "PC -> Phone", fileName, 0, totalBytes, 0, false, filePath));

            byte[] metaPayload = WireCodec.EncodeFileMeta(transferId, totalBytes, (uint)WireCodec.FileChunkSize, fileName, mime);
            await sendFrameAsync(MessageType.FileMeta, (uint)Environment.TickCount, metaPayload).ConfigureAwait(false);

            ulong sentBytes = 0;
            uint chunkIdx = 0;
            int lastPct = -1;
            byte[] buffer = new byte[WireCodec.FileChunkSize];

            await using (var fs = new FileStream(filePath, FileMode.Open, FileAccess.Read, FileShare.Read, 65536, FileOptions.SequentialScan))
            {
                while (!ct.IsCancellationRequested)
                {
                    int read = await fs.ReadAsync(buffer, 0, buffer.Length, ct).ConfigureAwait(false);
                    if (read <= 0) break;

                    byte[] chunkPayload = WireCodec.EncodeFileChunk(transferId, chunkIdx++, buffer, read);
                    await sendFrameAsync(MessageType.FileChunk, (uint)Environment.TickCount, chunkPayload).ConfigureAwait(false);

                    sentBytes += (ulong)read;
                    int pct = totalBytes == 0 ? 100 : (int)Math.Min(100UL, (sentBytes * 100UL) / totalBytes);
                    if (pct != lastPct)
                    {
                        lastPct = pct;
                        TransferUpdated?.Invoke(new FileTransferStatus(
                            transferId, "PC -> Phone", fileName, sentBytes, totalBytes, pct, false, filePath));
                    }
                }
            }

            LogEvent?.Invoke($"TX sent: {fileName} ({FormatBytes(totalBytes)})");
            TransferUpdated?.Invoke(new FileTransferStatus(
                transferId, "PC -> Phone", fileName, sentBytes, totalBytes, 100, true, filePath));
            return true;
        }
        catch (OperationCanceledException)
        {
            return false;
        }
        catch (Exception ex)
        {
            LogEvent?.Invoke($"TX error ({Path.GetFileName(filePath)}): {ex.Message}");
            TransferUpdated?.Invoke(new FileTransferStatus(
                0, "PC -> Phone", Path.GetFileName(filePath), 0, 0, 0, false, filePath, ex.Message));
            return false;
        }
        finally
        {
            _txGate.Release();
        }
    }

    public void CancelIncoming()
    {
        lock (_rxLock)
        {
            DisposeIncomingLocked(deletePartial: true);
        }
    }

    private void DisposeIncomingLocked(bool deletePartial)
    {
        if (_incoming is null) return;
        string path = _incoming.FilePath;
        try { _incoming.Stream.Dispose(); } catch { }
        _incoming = null;
        if (deletePartial && File.Exists(path))
        {
            try { File.Delete(path); } catch { }
        }
    }

    private static string SanitizeFileName(string raw)
    {
        string name = Path.GetFileName(string.IsNullOrWhiteSpace(raw) ? "linkly_file.bin" : raw.Trim());
        foreach (char invalid in Path.GetInvalidFileNameChars())
        {
            name = name.Replace(invalid, '_');
        }
        return string.IsNullOrWhiteSpace(name) ? "linkly_file.bin" : name;
    }

    private static string GetUniqueFilePath(string folder, string fileName)
    {
        string candidate = Path.Combine(folder, fileName);
        if (!File.Exists(candidate)) return candidate;

        string stem = Path.GetFileNameWithoutExtension(fileName);
        string ext = Path.GetExtension(fileName);
        for (int i = 1; i < 10000; i++)
        {
            string next = Path.Combine(folder, $"{stem} ({i}){ext}");
            if (!File.Exists(next)) return next;
        }
        return Path.Combine(folder, $"{stem}_{DateTimeOffset.UtcNow.ToUnixTimeSeconds()}{ext}");
    }

    private static string GuessMimeType(string ext) => ext.ToLowerInvariant() switch
    {
        ".jpg" or ".jpeg" => "image/jpeg",
        ".png" => "image/png",
        ".gif" => "image/gif",
        ".webp" => "image/webp",
        ".pdf" => "application/pdf",
        ".txt" or ".md" or ".log" => "text/plain",
        ".mp4" => "video/mp4",
        ".mp3" => "audio/mpeg",
        ".wav" => "audio/wav",
        ".zip" => "application/zip",
        ".apk" => "application/vnd.android.package-archive",
        _ => "application/octet-stream"
    };

    public static string FormatBytes(ulong bytes)
    {
        if (bytes >= 1024UL * 1024UL * 1024UL) return $"{bytes / (1024.0 * 1024.0 * 1024.0):F2} GB";
        if (bytes >= 1024UL * 1024UL) return $"{bytes / (1024.0 * 1024.0):F1} MB";
        if (bytes >= 1024UL) return $"{bytes / 1024.0:F1} KB";
        return $"{bytes} B";
    }

    private sealed class IncomingTransfer
    {
        public uint TransferId { get; }
        public string FileName { get; }
        public string FilePath { get; }
        public ulong TotalBytes { get; }
        public FileStream Stream { get; }
        public ulong BytesReceived { get; set; }
        public int LastReportedPercent { get; set; } = -1;

        public IncomingTransfer(uint transferId, string fileName, string filePath, ulong totalBytes, FileStream stream)
        {
            TransferId = transferId;
            FileName = fileName;
            FilePath = filePath;
            TotalBytes = totalBytes;
            Stream = stream;
        }
    }
}
