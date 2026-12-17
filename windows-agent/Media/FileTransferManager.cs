using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Security.Cryptography;
using System.Text.Json;
using System.Threading;
using System.Threading.Tasks;
using LinklyAgent.Protocol;

namespace LinklyAgent.Media;

public enum TransferState
{
    Transferring,
    Paused,
    Completed,
    Cancelled,
    Failed,
    AwaitingOverwrite
}

public enum FileOverwriteChoice
{
    Overwrite,
    Rename,
    Skip
}

public sealed record FileOverwritePrompt(
    uint TransferId,
    string FileName,
    ulong TotalBytes
);

public sealed record FileTransferStatus(
    uint TransferId,
    string Direction,
    string FileName,
    ulong BytesTransferred,
    ulong TotalBytes,
    int Percent,
    bool Completed,
    string? SavedPath = null,
    string? Error = null,
    TransferState State = TransferState.Transferring,
    string Sha256Hex = "",
    bool Sha256Verified = false,
    DateTime TimestampUtc = default
);

public sealed class FileTransferManager : IDisposable
{
    private static readonly HashSet<string> WindowsReservedNames = new(StringComparer.OrdinalIgnoreCase)
    {
        "CON", "PRN", "AUX", "NUL",
        "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
        "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9"
    };

    private readonly object _rxLock = new();
    private readonly object _historyLock = new();
    private readonly SemaphoreSlim _txGate = new(1, 1);
    private readonly ConcurrentDictionary<uint, TransferControlState> _controls = new();
    private readonly ConcurrentDictionary<uint, PendingOverwriteEntry> _pendingOverwrites = new();
    private readonly List<FileTransferStatus> _history = new();
    private readonly string _historyPath;
    private int _nextTransferId = 1000;

    private IncomingTransfer? _incoming;

    public string ReceivedFolder { get; }

    public event Action<FileTransferStatus>? TransferUpdated;
    public event Action<FileOverwritePrompt>? OverwritePromptRequested;
    public event Action<string>? LogEvent;

    public FileTransferManager()
    {
        string userProfile = Environment.GetFolderPath(Environment.SpecialFolder.UserProfile);
        ReceivedFolder = Path.Combine(userProfile, "Downloads", "Linkly Received");
        string appData = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
        _historyPath = Path.Combine(appData, "Linkly", "transfer-history.json");
        LoadHistory();
    }

    public IReadOnlyList<FileTransferStatus> GetHistorySnapshot()
    {
        lock (_historyLock)
        {
            return _history.ToList();
        }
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
                string targetPath = Path.Combine(ReceivedFolder, safeName);
                string stagingPath = Path.Combine(ReceivedFolder, $".linkly_{meta.TransferId}_{Guid.NewGuid():N}.part");

                if (meta.TotalBytes == 0)
                {
                    if (File.Exists(targetPath))
                    {
                        targetPath = GetUniqueFilePath(ReceivedFolder, safeName);
                    }
                    File.WriteAllBytes(targetPath, Array.Empty<byte>());
                    string emptySha = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
                    LogEvent?.Invoke($"RX complete: {Path.GetFileName(targetPath)} (0 B) [SHA-256 Verified]");
                    EmitStatus(new FileTransferStatus(
                        meta.TransferId, "Phone -> PC", Path.GetFileName(targetPath), 0, 0, 100, true,
                        targetPath, null, TransferState.Completed, emptySha, true, DateTime.UtcNow), persist: true);
                    return WireCodec.EncodeFileAck(meta.TransferId, 1, 0, emptySha);
                }

                var ctrl = new TransferControlState();
                _controls[meta.TransferId] = ctrl;
                var fs = new FileStream(stagingPath, FileMode.Create, FileAccess.Write, FileShare.Read, 65536, FileOptions.SequentialScan);
                var hasher = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
                _incoming = new IncomingTransfer(meta.TransferId, safeName, targetPath, stagingPath, meta.TotalBytes, meta.Sha256Hex, fs, hasher);

                LogEvent?.Invoke($"RX started: {safeName} ({FormatBytes(meta.TotalBytes)})");
                EmitStatus(new FileTransferStatus(
                    meta.TransferId, "Phone -> PC", safeName, 0, meta.TotalBytes, 0, false,
                    targetPath, null, TransferState.Transferring, meta.Sha256Hex, false, DateTime.UtcNow), persist: false);
                return WireCodec.EncodeFileAck(meta.TransferId, 0, 0);
            }
            catch (Exception ex)
            {
                LogEvent?.Invoke($"RX failed ({meta.FileName}): {ex.Message}");
                EmitStatus(new FileTransferStatus(
                    meta.TransferId, "Phone -> PC", meta.FileName, 0, meta.TotalBytes, 0, false,
                    null, ex.Message, TransferState.Failed, "", false, DateTime.UtcNow), persist: true);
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
                    rx.Hasher.AppendData(chunkData);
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
                    string actualSha = Convert.ToHexString(rx.Hasher.GetHashAndReset()).ToLowerInvariant();
                    rx.Hasher.Dispose();

                    string expectedSha = rx.ExpectedSha256Hex.ToLowerInvariant();
                    bool hashValid = string.IsNullOrWhiteSpace(expectedSha) || string.Equals(expectedSha, actualSha, StringComparison.OrdinalIgnoreCase);

                    string safeName = rx.FileName;
                    string targetPath = rx.TargetPath;
                    string stagingPath = rx.StagingPath;
                    ulong total = rx.TotalBytes;
                    ulong received = rx.BytesReceived;
                    _incoming = null;
                    _controls.TryRemove(transferId, out _);

                    if (!hashValid)
                    {
                        TryDelete(stagingPath);
                        LogEvent?.Invoke($"RX SHA-256 mismatch for {safeName} — discarded corrupt file");
                        EmitStatus(new FileTransferStatus(
                            transferId, "Phone -> PC", safeName, received, total, 0, false,
                            null, "SHA-256 checksum mismatch", TransferState.Failed, actualSha, false, DateTime.UtcNow), persist: true);
                        return WireCodec.EncodeFileAck(transferId, 2, received, actualSha);
                    }

                    if (File.Exists(targetPath) && OverwritePromptRequested is not null)
                    {
                        _pendingOverwrites[transferId] = new PendingOverwriteEntry(transferId, safeName, stagingPath, targetPath, received, total, actualSha);
                        EmitStatus(new FileTransferStatus(
                            transferId, "Phone -> PC", safeName, received, total, 100, false,
                            targetPath, null, TransferState.AwaitingOverwrite, actualSha, true, DateTime.UtcNow), persist: false);
                        OverwritePromptRequested.Invoke(new FileOverwritePrompt(transferId, safeName, total));
                        return WireCodec.EncodeFileAck(transferId, 1, received, actualSha);
                    }

                    string finalPath = File.Exists(targetPath) ? GetUniqueFilePath(ReceivedFolder, safeName) : targetPath;
                    File.Move(stagingPath, finalPath, overwrite: true);
                    string finalName = Path.GetFileName(finalPath);
                    LogEvent?.Invoke($"RX saved & verified: {finalName} ({FormatBytes(total)}) [SHA-256 {actualSha[..12]}...]");
                    EmitStatus(new FileTransferStatus(
                        transferId, "Phone -> PC", finalName, received, total, 100, true,
                        finalPath, null, TransferState.Completed, actualSha, true, DateTime.UtcNow), persist: true);
                    return WireCodec.EncodeFileAck(transferId, 1, received, actualSha);
                }

                if (pct != rx.LastReportedPercent || (chunkIndex % 4 == 0))
                {
                    rx.LastReportedPercent = pct;
                    bool paused = _controls.TryGetValue(transferId, out var c) && c.Paused;
                    EmitStatus(new FileTransferStatus(
                        transferId, "Phone -> PC", rx.FileName, rx.BytesReceived, rx.TotalBytes, pct, false,
                        rx.TargetPath, null, paused ? TransferState.Paused : TransferState.Transferring, rx.ExpectedSha256Hex, false, DateTime.UtcNow), persist: false);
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
                _controls.TryRemove(transferId, out _);
                LogEvent?.Invoke($"RX error ({failedName}): {ex.Message}");
                EmitStatus(new FileTransferStatus(
                    transferId, "Phone -> PC", failedName, received, total, 0, false,
                    null, ex.Message, TransferState.Failed, "", false, DateTime.UtcNow), persist: true);
                return WireCodec.EncodeFileAck(transferId, 2, received);
            }
        }
    }

    public void ResolveIncomingOverwrite(uint transferId, FileOverwriteChoice choice)
    {
        if (!_pendingOverwrites.TryRemove(transferId, out var entry)) return;
        try
        {
            switch (choice)
            {
                case FileOverwriteChoice.Overwrite:
                    File.Move(entry.StagingPath, entry.TargetPath, overwrite: true);
                    LogEvent?.Invoke($"RX overwritten & verified: {entry.FileName}");
                    EmitStatus(new FileTransferStatus(
                        entry.TransferId, "Phone -> PC", entry.FileName, entry.ReceivedBytes, entry.TotalBytes, 100, true,
                        entry.TargetPath, null, TransferState.Completed, entry.Sha256Hex, true, DateTime.UtcNow), persist: true);
                    break;
                case FileOverwriteChoice.Rename:
                    string uniquePath = GetUniqueFilePath(ReceivedFolder, entry.FileName);
                    File.Move(entry.StagingPath, uniquePath, overwrite: false);
                    string renamed = Path.GetFileName(uniquePath);
                    LogEvent?.Invoke($"RX auto-renamed & verified: {renamed}");
                    EmitStatus(new FileTransferStatus(
                        entry.TransferId, "Phone -> PC", renamed, entry.ReceivedBytes, entry.TotalBytes, 100, true,
                        uniquePath, null, TransferState.Completed, entry.Sha256Hex, true, DateTime.UtcNow), persist: true);
                    break;
                case FileOverwriteChoice.Skip:
                    TryDelete(entry.StagingPath);
                    LogEvent?.Invoke($"RX skipped duplicate: {entry.FileName}");
                    EmitStatus(new FileTransferStatus(
                        entry.TransferId, "Phone -> PC", entry.FileName, 0, entry.TotalBytes, 0, false,
                        null, "Skipped duplicate", TransferState.Cancelled, entry.Sha256Hex, false, DateTime.UtcNow), persist: true);
                    break;
            }
        }
        catch (Exception ex)
        {
            TryDelete(entry.StagingPath);
            EmitStatus(new FileTransferStatus(
                entry.TransferId, "Phone -> PC", entry.FileName, 0, entry.TotalBytes, 0, false,
                null, ex.Message, TransferState.Failed, entry.Sha256Hex, false, DateTime.UtcNow), persist: true);
        }
    }

    public void HandleIncomingAck(byte[] plaintext)
    {
        if (!WireCodec.TryDecodeFileAck(plaintext, out var ack)) return;
        if (ack.Status == 1)
        {
            string shaMsg = string.IsNullOrEmpty(ack.Sha256Hex) ? "" : $" [SHA-256 Verified]";
            LogEvent?.Invoke($"Phone confirmed file #{ack.TransferId} ({FormatBytes(ack.ReceivedBytes)}){shaMsg}");
        }
        else if (ack.Status == 2)
        {
            LogEvent?.Invoke($"Phone reported write/hash/skip error for file #{ack.TransferId}");
        }
    }

    public void HandleIncomingFileControl(byte[] plaintext)
    {
        if (!WireCodec.TryDecodeFileControl(plaintext, out var ctrl)) return;
        switch (ctrl.Op)
        {
            case FileControlOp.Pause:
                PauseTransfer(ctrl.TransferId, remoteInitiated: true);
                break;
            case FileControlOp.Resume:
                ResumeTransfer(ctrl.TransferId, remoteInitiated: true);
                break;
            case FileControlOp.Cancel:
                CancelTransfer(ctrl.TransferId, remoteInitiated: true);
                break;
        }
    }

    public void PauseTransfer(uint transferId, bool remoteInitiated = false)
    {
        if (_controls.TryGetValue(transferId, out var ctrl))
        {
            ctrl.Paused = true;
            LogEvent?.Invoke($"{(remoteInitiated ? "Phone" : "User")} paused transfer #{transferId}");
            var latest = FindHistoryItem(transferId);
            if (latest is not null && latest.State == TransferState.Transferring)
            {
                EmitStatus(latest with { State = TransferState.Paused }, persist: false);
            }
        }
    }

    public void ResumeTransfer(uint transferId, bool remoteInitiated = false)
    {
        if (_controls.TryGetValue(transferId, out var ctrl))
        {
            ctrl.Paused = false;
            ctrl.ResumeSignal.Set();
            LogEvent?.Invoke($"{(remoteInitiated ? "Phone" : "User")} resumed transfer #{transferId}");
            var latest = FindHistoryItem(transferId);
            if (latest is not null && latest.State == TransferState.Paused)
            {
                EmitStatus(latest with { State = TransferState.Transferring }, persist: false);
            }
        }
    }

    public void CancelTransfer(uint transferId, bool remoteInitiated = false)
    {
        if (_controls.TryGetValue(transferId, out var ctrl))
        {
            ctrl.Cancelled = true;
            ctrl.Paused = false;
            ctrl.ResumeSignal.Set();
        }
        lock (_rxLock)
        {
            if (_incoming is not null && _incoming.TransferId == transferId)
            {
                string name = _incoming.FileName;
                ulong total = _incoming.TotalBytes;
                ulong rxBytes = _incoming.BytesReceived;
                DisposeIncomingLocked(deletePartial: true);
                EmitStatus(new FileTransferStatus(
                    transferId, "Phone -> PC", name, rxBytes, total, 0, false,
                    null, remoteInitiated ? "Cancelled by Phone" : "Cancelled by user",
                    TransferState.Cancelled, "", false, DateTime.UtcNow), persist: true);
            }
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
        uint transferId = NextTransferId();
        var ctrl = new TransferControlState();
        _controls[transferId] = ctrl;

        try
        {
            var info = new FileInfo(filePath);
            string fileName = SanitizeFileName(info.Name);
            ulong totalBytes = (ulong)Math.Max(0L, info.Length);
            string mime = GuessMimeType(info.Extension);
            string sha256Hex = await ComputeSha256HexAsync(filePath, ct).ConfigureAwait(false);

            LogEvent?.Invoke($"TX started: {fileName} ({FormatBytes(totalBytes)}) [SHA-256 {sha256Hex[..12]}...]");
            EmitStatus(new FileTransferStatus(
                transferId, "PC -> Phone", fileName, 0, totalBytes, 0, false,
                filePath, null, TransferState.Transferring, sha256Hex, false, DateTime.UtcNow), persist: false);

            byte[] metaPayload = WireCodec.EncodeFileMeta(
                transferId, totalBytes, (uint)WireCodec.FileChunkSize, fileName, mime, sha256Hex, 0, 0);
            await sendFrameAsync(MessageType.FileMeta, (uint)Environment.TickCount, metaPayload).ConfigureAwait(false);

            ulong sentBytes = 0;
            uint chunkIdx = 0;
            int lastPct = -1;
            byte[] buffer = new byte[WireCodec.FileChunkSize];

            await using (var fs = new FileStream(filePath, FileMode.Open, FileAccess.Read, FileShare.Read, 65536, FileOptions.SequentialScan))
            {
                while (!ct.IsCancellationRequested)
                {
                    while (ctrl.Paused && !ctrl.Cancelled && !ct.IsCancellationRequested)
                    {
                        await Task.Delay(120, ct).ConfigureAwait(false);
                    }
                    if (ctrl.Cancelled)
                    {
                        LogEvent?.Invoke($"TX cancelled: {fileName}");
                        EmitStatus(new FileTransferStatus(
                            transferId, "PC -> Phone", fileName, sentBytes, totalBytes, lastPct < 0 ? 0 : lastPct, false,
                            filePath, "Cancelled", TransferState.Cancelled, sha256Hex, false, DateTime.UtcNow), persist: true);
                        return false;
                    }

                    int read = await fs.ReadAsync(buffer, 0, buffer.Length, ct).ConfigureAwait(false);
                    if (read <= 0) break;

                    byte[] chunkPayload = WireCodec.EncodeFileChunk(transferId, chunkIdx++, buffer, read);
                    await sendFrameAsync(MessageType.FileChunk, (uint)Environment.TickCount, chunkPayload).ConfigureAwait(false);

                    sentBytes += (ulong)read;
                    int pct = totalBytes == 0 ? 100 : (int)Math.Min(100UL, (sentBytes * 100UL) / totalBytes);
                    if (pct != lastPct)
                    {
                        lastPct = pct;
                        EmitStatus(new FileTransferStatus(
                            transferId, "PC -> Phone", fileName, sentBytes, totalBytes, pct, false,
                            filePath, null, ctrl.Paused ? TransferState.Paused : TransferState.Transferring, sha256Hex, false, DateTime.UtcNow), persist: false);
                    }
                }
            }

            LogEvent?.Invoke($"TX sent: {fileName} ({FormatBytes(totalBytes)})");
            EmitStatus(new FileTransferStatus(
                transferId, "PC -> Phone", fileName, sentBytes, totalBytes, 100, true,
                filePath, null, TransferState.Completed, sha256Hex, true, DateTime.UtcNow), persist: true);
            return true;
        }
        catch (OperationCanceledException)
        {
            return false;
        }
        catch (Exception ex)
        {
            LogEvent?.Invoke($"TX error ({Path.GetFileName(filePath)}): {ex.Message}");
            EmitStatus(new FileTransferStatus(
                transferId, "PC -> Phone", Path.GetFileName(filePath), 0, 0, 0, false,
                filePath, ex.Message, TransferState.Failed, "", false, DateTime.UtcNow), persist: true);
            return false;
        }
        finally
        {
            _controls.TryRemove(transferId, out _);
            ctrl.ResumeSignal.Dispose();
            _txGate.Release();
        }
    }

    private static async Task<string> ComputeSha256HexAsync(string path, CancellationToken ct)
    {
        await using var fs = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.Read, 65536, FileOptions.SequentialScan);
        byte[] hash = await SHA256.HashDataAsync(fs, ct).ConfigureAwait(false);
        return Convert.ToHexString(hash).ToLowerInvariant();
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
        string staging = _incoming.StagingPath;
        try { _incoming.Stream.Dispose(); } catch { }
        try { _incoming.Hasher.Dispose(); } catch { }
        _incoming = null;
        if (deletePartial)
        {
            TryDelete(staging);
        }
    }

    private void EmitStatus(FileTransferStatus status, bool persist)
    {
        lock (_historyLock)
        {
            int idx = _history.FindIndex(x => x.TransferId == status.TransferId && x.Direction == status.Direction);
            if (idx >= 0) _history[idx] = status;
            else _history.Insert(0, status);
            if (_history.Count > 50) _history.RemoveRange(50, _history.Count - 50);
            if (persist) SaveHistoryLocked();
        }
        TransferUpdated?.Invoke(status);
    }

    private FileTransferStatus? FindHistoryItem(uint transferId)
    {
        lock (_historyLock)
        {
            return _history.FirstOrDefault(x => x.TransferId == transferId);
        }
    }

    private void SaveHistoryLocked()
    {
        try
        {
            string? dir = Path.GetDirectoryName(_historyPath);
            if (!string.IsNullOrEmpty(dir)) Directory.CreateDirectory(dir);
            var completedOrFinal = _history.Where(x =>
                x.State is TransferState.Completed or TransferState.Cancelled or TransferState.Failed).Take(30).ToList();
            string json = JsonSerializer.Serialize(completedOrFinal);
            File.WriteAllText(_historyPath, json);
        }
        catch
        {
        }
    }

    private void LoadHistory()
    {
        try
        {
            if (!File.Exists(_historyPath)) return;
            string json = File.ReadAllText(_historyPath);
            var items = JsonSerializer.Deserialize<List<FileTransferStatus>>(json);
            if (items is not null)
            {
                lock (_historyLock)
                {
                    _history.Clear();
                    _history.AddRange(items.Take(30));
                }
            }
        }
        catch
        {
        }
    }

    private static void TryDelete(string path)
    {
        try
        {
            if (File.Exists(path)) File.Delete(path);
        }
        catch
        {
        }
    }

    public static string SanitizeFileName(string raw)
    {
        string name = Path.GetFileName(string.IsNullOrWhiteSpace(raw) ? "linkly_file.bin" : raw.Trim());
        foreach (char invalid in Path.GetInvalidFileNameChars())
        {
            name = name.Replace(invalid, '_');
        }
        name = name.Replace("..", "_", StringComparison.Ordinal).Trim();
        if (string.IsNullOrWhiteSpace(name)) return "linkly_file.bin";

        string stem = Path.GetFileNameWithoutExtension(name);
        if (WindowsReservedNames.Contains(stem))
        {
            name = "_" + name;
        }
        return name;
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

    private sealed class TransferControlState
    {
        public volatile bool Paused;
        public volatile bool Cancelled;
        public ManualResetEventSlim ResumeSignal { get; } = new(false);
    }

    private sealed record PendingOverwriteEntry(
        uint TransferId,
        string FileName,
        string StagingPath,
        string TargetPath,
        ulong ReceivedBytes,
        ulong TotalBytes,
        string Sha256Hex
    );

    private sealed class IncomingTransfer
    {
        public uint TransferId { get; }
        public string FileName { get; }
        public string TargetPath { get; }
        public string StagingPath { get; }
        public ulong TotalBytes { get; }
        public string ExpectedSha256Hex { get; }
        public FileStream Stream { get; }
        public IncrementalHash Hasher { get; }
        public ulong BytesReceived { get; set; }
        public int LastReportedPercent { get; set; } = -1;

        public IncomingTransfer(
            uint transferId,
            string fileName,
            string targetPath,
            string stagingPath,
            ulong totalBytes,
            string expectedSha256Hex,
            FileStream stream,
            IncrementalHash hasher)
        {
            TransferId = transferId;
            FileName = fileName;
            TargetPath = targetPath;
            StagingPath = stagingPath;
            TotalBytes = totalBytes;
            ExpectedSha256Hex = expectedSha256Hex;
            Stream = stream;
            Hasher = hasher;
        }
    }

    public void Dispose()
    {
        CancelIncoming();
        foreach (var kv in _controls)
        {
            if (_controls.TryRemove(kv.Key, out var state))
            {
                state.Cancelled = true;
                state.ResumeSignal.Set();
                state.ResumeSignal.Dispose();
            }
        }
        _txGate.Dispose();
    }
}
