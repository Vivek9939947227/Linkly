using System;
using System.Buffers.Binary;
using System.Security.Cryptography;
using System.Text;

namespace LinklyAgent.Protocol;

public enum MessageType : byte
{
    Input = 1,
    Key = 2,
    Mouse = 3,
    Text = 4,
    ReleaseAll = 5,
    Config = 6,
    Ping = 7,
    Pong = 8,
    WebcamFrame = 10,
    FileMeta = 11,
    FileChunk = 12,
    FileAck = 13,
    TextAck = 14,
    FileControl = 15,
    ClipboardImage = 16,
    OpenUrl = 17,
    SystemAction = 18,
    ClipboardText = 19
}

public enum SystemActionOp : byte
{
    PlayPause = 1,
    NextTrack = 2,
    PrevTrack = 3,
    VolumeUp = 4,
    VolumeDown = 5,
    VolumeMute = 6,
    LockPc = 7
}

public enum FileControlOp : byte
{
    Pause = 1,
    Resume = 2,
    Cancel = 3
}

public readonly record struct TextPayloadInfo(
    ushort Backspaces,
    string Utf8Text
);

public readonly record struct TextAckInfo(
    uint AckedSeq,
    byte Status
);

public readonly record struct FileControlInfo(
    uint TransferId,
    FileControlOp Op,
    ulong OffsetBytes
);

public readonly record struct FileMetaInfo(
    uint TransferId,
    ulong TotalBytes,
    uint ChunkSize,
    string FileName,
    string MimeType,
    string Sha256Hex = "",
    ulong ResumeOffset = 0,
    byte CollisionPolicy = 0
);

public readonly record struct FileAckInfo(
    uint TransferId,
    byte Status,
    ulong ReceivedBytes,
    string Sha256Hex = ""
);

public readonly record struct ClipboardImageChunk(
    uint ImageId,
    ushort ChunkIndex,
    ushort TotalChunks,
    byte Format,
    bool AutoPaste,
    byte[] Data
);

public readonly record struct MediaFrameHeader(
    byte StreamId,
    byte Codec,
    byte Flags,
    ushort Width,
    ushort Height,
    uint FrameSeq
);

public readonly record struct PacketHeader(
    ushort Magic,
    byte Version,
    MessageType Type,
    ushort Flags,
    uint Seq,
    uint TimestampUs,
    ushort PayloadLen
);

public readonly record struct RemotePairingInfo(
    string RelayUrl,
    string Code,
    string FingerprintSha256,
    string PcName
);

public static class WireCodec
{
    public const ushort Magic = 0x5043;
    public const byte Version = 1;
    public const int HeaderBytes = 16;
    public const int TagBytes = 16;
    public const int InputRecordBytes = 32;
    public const int FileChunkSize = 64_000;
    public const int ClipboardImageChunkSize = 44_000;
    public const byte DirPhoneToPc = 0;
    public const byte DirPcToPhone = 1;

    public static void WriteHeader(Span<byte> dst, in PacketHeader h)
    {
        BinaryPrimitives.WriteUInt16LittleEndian(dst[0..2], h.Magic);
        dst[2] = h.Version;
        dst[3] = (byte)h.Type;
        BinaryPrimitives.WriteUInt16LittleEndian(dst[4..6], h.Flags);
        BinaryPrimitives.WriteUInt32LittleEndian(dst[6..10], h.Seq);
        BinaryPrimitives.WriteUInt32LittleEndian(dst[10..14], h.TimestampUs);
        BinaryPrimitives.WriteUInt16LittleEndian(dst[14..16], h.PayloadLen);
    }

    public static PacketHeader ReadHeader(ReadOnlySpan<byte> src) => new(
        BinaryPrimitives.ReadUInt16LittleEndian(src[0..2]),
        src[2],
        (MessageType)src[3],
        BinaryPrimitives.ReadUInt16LittleEndian(src[4..6]),
        BinaryPrimitives.ReadUInt32LittleEndian(src[6..10]),
        BinaryPrimitives.ReadUInt32LittleEndian(src[10..14]),
        BinaryPrimitives.ReadUInt16LittleEndian(src[14..16])
    );

    public static byte[] EncodeKey(ushort hidUsage, bool down, byte modifiers)
    {
        var buf = new byte[4];
        BinaryPrimitives.WriteUInt16LittleEndian(buf.AsSpan(0, 2), hidUsage);
        buf[2] = (byte)(down ? 1 : 0);
        buf[3] = modifiers;
        return buf;
    }

    public static byte[] EncodeMouse(short dx, short dy, short wheelV, short wheelH, byte buttons)
    {
        var buf = new byte[10];
        BinaryPrimitives.WriteInt16LittleEndian(buf.AsSpan(0, 2), dx);
        BinaryPrimitives.WriteInt16LittleEndian(buf.AsSpan(2, 2), dy);
        BinaryPrimitives.WriteInt16LittleEndian(buf.AsSpan(4, 2), wheelV);
        BinaryPrimitives.WriteInt16LittleEndian(buf.AsSpan(6, 2), wheelH);
        buf[8] = (byte)(buttons & 0x1F);
        buf[9] = 0;
        return buf;
    }

    public static byte[] EncodeText(ushort backspaces, string text)
    {
        byte[] utf8 = Encoding.UTF8.GetBytes(text);
        var buf = new byte[4 + utf8.Length];
        BinaryPrimitives.WriteUInt16LittleEndian(buf.AsSpan(0, 2), backspaces);
        BinaryPrimitives.WriteUInt16LittleEndian(buf.AsSpan(2, 2), (ushort)utf8.Length);
        utf8.CopyTo(buf, 4);
        return buf;
    }

    public static bool TryDecodeText(ReadOnlySpan<byte> payload, out TextPayloadInfo info)
    {
        info = default;
        if (payload.Length < 4) return false;
        ushort bs = BinaryPrimitives.ReadUInt16LittleEndian(payload[0..2]);
        ushort byteLen = BinaryPrimitives.ReadUInt16LittleEndian(payload[2..4]);
        if (payload.Length < 4 + byteLen) return false;
        string text = Encoding.UTF8.GetString(payload.Slice(4, byteLen));
        info = new TextPayloadInfo(bs, text);
        return true;
    }

    public static byte[] EncodeTextAck(uint ackedSeq, byte status = 0)
    {
        var buf = new byte[5];
        BinaryPrimitives.WriteUInt32LittleEndian(buf.AsSpan(0, 4), ackedSeq);
        buf[4] = status;
        return buf;
    }

    public static bool TryDecodeTextAck(ReadOnlySpan<byte> payload, out TextAckInfo ack)
    {
        ack = default;
        if (payload.Length < 5) return false;
        uint seq = BinaryPrimitives.ReadUInt32LittleEndian(payload[0..4]);
        byte status = payload[4];
        ack = new TextAckInfo(seq, status);
        return true;
    }

    public static byte[] EncodeFileControl(uint transferId, FileControlOp op, ulong offsetBytes)
    {
        var buf = new byte[13];
        BinaryPrimitives.WriteUInt32LittleEndian(buf.AsSpan(0, 4), transferId);
        buf[4] = (byte)op;
        BinaryPrimitives.WriteUInt64LittleEndian(buf.AsSpan(5, 8), offsetBytes);
        return buf;
    }

    public static bool TryDecodeFileControl(ReadOnlySpan<byte> payload, out FileControlInfo ctrl)
    {
        ctrl = default;
        if (payload.Length < 13) return false;
        uint id = BinaryPrimitives.ReadUInt32LittleEndian(payload[0..4]);
        var op = (FileControlOp)payload[4];
        ulong offset = BinaryPrimitives.ReadUInt64LittleEndian(payload[5..13]);
        ctrl = new FileControlInfo(id, op, offset);
        return true;
    }

    public static byte[] EncodeClipboardImage(
        uint imageId,
        ushort chunkIndex,
        ushort totalChunks,
        byte format,
        bool autoPaste,
        byte[] data,
        int offset = 0,
        int? count = null)
    {
        int len = count ?? (data.Length - offset);
        var buf = new byte[10 + len];
        BinaryPrimitives.WriteUInt32LittleEndian(buf.AsSpan(0, 4), imageId);
        BinaryPrimitives.WriteUInt16LittleEndian(buf.AsSpan(4, 2), chunkIndex);
        BinaryPrimitives.WriteUInt16LittleEndian(buf.AsSpan(6, 2), totalChunks);
        buf[8] = format;
        buf[9] = (byte)(autoPaste ? 1 : 0);
        if (len > 0)
        {
            Buffer.BlockCopy(data, offset, buf, 10, len);
        }
        return buf;
    }

    public static bool TryDecodeClipboardImage(ReadOnlySpan<byte> payload, out ClipboardImageChunk chunk)
    {
        chunk = default;
        if (payload.Length < 10) return false;
        uint imageId = BinaryPrimitives.ReadUInt32LittleEndian(payload[0..4]);
        ushort chunkIndex = BinaryPrimitives.ReadUInt16LittleEndian(payload[4..6]);
        ushort totalChunks = BinaryPrimitives.ReadUInt16LittleEndian(payload[6..8]);
        byte format = payload[8];
        bool autoPaste = payload[9] != 0;
        byte[] data = payload.Length > 10 ? payload[10..].ToArray() : Array.Empty<byte>();
        chunk = new ClipboardImageChunk(imageId, chunkIndex, totalChunks, format, autoPaste, data);
        return true;
    }

    public static byte[] EncodePingBattery(uint clientTxUs, byte batteryPercent, bool isCharging)
    {
        var buf = new byte[6];
        BinaryPrimitives.WriteUInt32LittleEndian(buf.AsSpan(0, 4), clientTxUs);
        buf[4] = Math.Min((byte)100, batteryPercent);
        buf[5] = (byte)(isCharging ? 1 : 0);
        return buf;
    }

    public static bool TryDecodePingBattery(ReadOnlySpan<byte> payload, out byte batteryPercent, out bool isCharging)
    {
        if (payload.Length >= 6)
        {
            batteryPercent = Math.Min((byte)100, payload[4]);
            isCharging = payload[5] != 0;
            return true;
        }
        if (payload.Length == 2)
        {
            batteryPercent = Math.Min((byte)100, payload[0]);
            isCharging = payload[1] != 0;
            return true;
        }
        batteryPercent = 0;
        isCharging = false;
        return false;
    }

    public static bool IsValidHttpUrl(string? raw)
    {
        if (string.IsNullOrWhiteSpace(raw)) return false;
        string trimmed = raw.Trim();
        if (trimmed.Length < 10 || trimmed.Length > 2048) return false;
        if (Encoding.UTF8.GetByteCount(trimmed) > 2048) return false;
        foreach (char c in trimmed)
        {
            if (c <= 0x20 || c == 0x7F) return false;
        }
        if (!Uri.TryCreate(trimmed, UriKind.Absolute, out var uri)) return false;
        if (!string.Equals(uri.Scheme, "http", StringComparison.OrdinalIgnoreCase) &&
            !string.Equals(uri.Scheme, "https", StringComparison.OrdinalIgnoreCase))
        {
            return false;
        }
        return !string.IsNullOrWhiteSpace(uri.Host);
    }

    public static byte[] EncodeOpenUrl(string url)
    {
        byte[] utf8 = Encoding.UTF8.GetBytes(url ?? "");
        if (utf8.Length > 2048) throw new ArgumentException("URL exceeds 2048 UTF-8 bytes");
        var buf = new byte[2 + utf8.Length];
        BinaryPrimitives.WriteUInt16LittleEndian(buf.AsSpan(0, 2), (ushort)utf8.Length);
        utf8.CopyTo(buf, 2);
        return buf;
    }

    public static bool TryDecodeOpenUrl(ReadOnlySpan<byte> payload, out string url)
    {
        url = "";
        if (payload.Length < 2) return false;
        ushort len = BinaryPrimitives.ReadUInt16LittleEndian(payload[0..2]);
        if (len == 0 || len > 2048 || payload.Length != 2 + len) return false;
        string candidate = Encoding.UTF8.GetString(payload.Slice(2, len));
        if (!IsValidHttpUrl(candidate)) return false;
        url = candidate.Trim();
        return true;
    }

    public static byte[] EncodeSystemAction(SystemActionOp op) => new[] { (byte)op };

    public static bool TryDecodeSystemAction(ReadOnlySpan<byte> payload, out SystemActionOp op)
    {
        op = default;
        if (payload.Length < 1) return false;
        byte v = payload[0];
        if (v < (byte)SystemActionOp.PlayPause || v > (byte)SystemActionOp.LockPc) return false;
        op = (SystemActionOp)v;
        return true;
    }

    public static byte[] EncodeClipboardText(string text)
    {
        byte[] utf8 = Encoding.UTF8.GetBytes(text ?? "");
        if (utf8.Length > 60000)
        {
            Array.Resize(ref utf8, 60000);
        }
        var buf = new byte[2 + utf8.Length];
        BinaryPrimitives.WriteUInt16LittleEndian(buf.AsSpan(0, 2), (ushort)utf8.Length);
        utf8.CopyTo(buf, 2);
        return buf;
    }

    public static bool TryDecodeClipboardText(ReadOnlySpan<byte> payload, out string text)
    {
        text = "";
        if (payload.Length < 2) return false;
        ushort len = BinaryPrimitives.ReadUInt16LittleEndian(payload[0..2]);
        if (payload.Length != 2 + len) return false;
        text = Encoding.UTF8.GetString(payload.Slice(2, len));
        return true;
    }

    public static byte[] EncodeSinglePenInput(
        ulong timeUs,
        float x,
        float y,
        ushort pressure,
        short tiltX,
        short tiltY,
        byte action,
        byte tool = 0)
    {
        var buf = new byte[1 + InputRecordBytes];
        buf[0] = 1;
        Span<byte> r = buf.AsSpan(1, InputRecordBytes);
        BinaryPrimitives.WriteUInt64LittleEndian(r[0..8], timeUs);
        BinaryPrimitives.WriteSingleLittleEndian(r[8..12], x);
        BinaryPrimitives.WriteSingleLittleEndian(r[12..16], y);
        BinaryPrimitives.WriteUInt16LittleEndian(r[16..18], pressure);
        BinaryPrimitives.WriteInt16LittleEndian(r[18..20], tiltX);
        BinaryPrimitives.WriteInt16LittleEndian(r[20..22], tiltY);
        BinaryPrimitives.WriteInt16LittleEndian(r[22..24], 0); // orientation
        BinaryPrimitives.WriteUInt16LittleEndian(r[24..26], action is 1 or 2 ? (ushort)0x04 : (ushort)0);
        BinaryPrimitives.WriteUInt16LittleEndian(r[26..28], 0); // distance
        r[28] = action;
        r[29] = tool;
        BinaryPrimitives.WriteUInt16LittleEndian(r[30..32], 0);
        return buf;
    }

    public static byte[] EncodeMediaFrame(
        byte streamId,
        byte codec,
        byte flags,
        ushort width,
        ushort height,
        uint frameSeq,
        ReadOnlySpan<byte> data)
    {
        var buf = new byte[12 + data.Length];
        buf[0] = streamId;
        buf[1] = codec;
        buf[2] = flags;
        buf[3] = 0;
        BinaryPrimitives.WriteUInt16LittleEndian(buf.AsSpan(4, 2), width);
        BinaryPrimitives.WriteUInt16LittleEndian(buf.AsSpan(6, 2), height);
        BinaryPrimitives.WriteUInt32LittleEndian(buf.AsSpan(8, 4), frameSeq);
        data.CopyTo(buf.AsSpan(12));
        return buf;
    }

    public static bool TryDecodeMediaFrame(
        ReadOnlySpan<byte> payload,
        out MediaFrameHeader header,
        out ReadOnlySpan<byte> data)
    {
        if (payload.Length < 12)
        {
            header = default;
            data = default;
            return false;
        }
        header = new MediaFrameHeader(
            StreamId: payload[0],
            Codec: payload[1],
            Flags: payload[2],
            Width: BinaryPrimitives.ReadUInt16LittleEndian(payload[4..6]),
            Height: BinaryPrimitives.ReadUInt16LittleEndian(payload[6..8]),
            FrameSeq: BinaryPrimitives.ReadUInt32LittleEndian(payload[8..12]));
        data = payload[12..];
        return true;
    }

    public static byte[] EncodeFileMeta(
        uint transferId,
        ulong totalBytes,
        uint chunkSize,
        string fileName,
        string mimeType,
        string sha256Hex = "",
        ulong resumeOffset = 0,
        byte collisionPolicy = 0)
    {
        byte[] nameBytes = Encoding.UTF8.GetBytes(fileName);
        byte[] mimeBytes = Encoding.UTF8.GetBytes(mimeType);
        byte[] shaBytes = string.IsNullOrEmpty(sha256Hex) ? Array.Empty<byte>() : Encoding.UTF8.GetBytes(sha256Hex);
        bool hasExt = shaBytes.Length > 0 || resumeOffset > 0 || collisionPolicy != 0;

        int len = 4 + 8 + 4 + 2 + nameBytes.Length + 2 + mimeBytes.Length + (hasExt ? (2 + shaBytes.Length + 8 + 1) : 0);
        var buf = new byte[len];
        int o = 0;
        BinaryPrimitives.WriteUInt32LittleEndian(buf.AsSpan(o, 4), transferId); o += 4;
        BinaryPrimitives.WriteUInt64LittleEndian(buf.AsSpan(o, 8), totalBytes); o += 8;
        BinaryPrimitives.WriteUInt32LittleEndian(buf.AsSpan(o, 4), chunkSize); o += 4;
        BinaryPrimitives.WriteUInt16LittleEndian(buf.AsSpan(o, 2), (ushort)nameBytes.Length); o += 2;
        nameBytes.CopyTo(buf, o); o += nameBytes.Length;
        BinaryPrimitives.WriteUInt16LittleEndian(buf.AsSpan(o, 2), (ushort)mimeBytes.Length); o += 2;
        mimeBytes.CopyTo(buf, o); o += mimeBytes.Length;
        if (hasExt)
        {
            BinaryPrimitives.WriteUInt16LittleEndian(buf.AsSpan(o, 2), (ushort)shaBytes.Length); o += 2;
            if (shaBytes.Length > 0)
            {
                shaBytes.CopyTo(buf, o);
                o += shaBytes.Length;
            }
            BinaryPrimitives.WriteUInt64LittleEndian(buf.AsSpan(o, 8), resumeOffset); o += 8;
            buf[o] = collisionPolicy;
        }
        return buf;
    }

    public static bool TryDecodeFileMeta(ReadOnlySpan<byte> payload, out FileMetaInfo meta)
    {
        meta = default;
        if (payload.Length < 20) return false;
        int o = 0;
        uint id = BinaryPrimitives.ReadUInt32LittleEndian(payload.Slice(o, 4)); o += 4;
        ulong total = BinaryPrimitives.ReadUInt64LittleEndian(payload.Slice(o, 8)); o += 8;
        uint chunkSize = BinaryPrimitives.ReadUInt32LittleEndian(payload.Slice(o, 4)); o += 4;
        ushort nameLen = BinaryPrimitives.ReadUInt16LittleEndian(payload.Slice(o, 2)); o += 2;
        if (payload.Length < o + nameLen + 2) return false;
        string name = Encoding.UTF8.GetString(payload.Slice(o, nameLen)); o += nameLen;
        ushort mimeLen = BinaryPrimitives.ReadUInt16LittleEndian(payload.Slice(o, 2)); o += 2;
        if (payload.Length < o + mimeLen) return false;
        string mime = Encoding.UTF8.GetString(payload.Slice(o, mimeLen)); o += mimeLen;

        string sha = "";
        ulong resumeOffset = 0;
        byte collisionPolicy = 0;
        if (payload.Length >= o + 2)
        {
            ushort shaLen = BinaryPrimitives.ReadUInt16LittleEndian(payload.Slice(o, 2)); o += 2;
            if (payload.Length >= o + shaLen)
            {
                sha = shaLen > 0 ? Encoding.UTF8.GetString(payload.Slice(o, shaLen)) : "";
                o += shaLen;
                if (payload.Length >= o + 8)
                {
                    resumeOffset = BinaryPrimitives.ReadUInt64LittleEndian(payload.Slice(o, 8)); o += 8;
                }
                if (payload.Length >= o + 1)
                {
                    collisionPolicy = payload[o];
                }
            }
        }

        meta = new FileMetaInfo(id, total, chunkSize, name, mime, sha, resumeOffset, collisionPolicy);
        return true;
    }

    public static byte[] EncodeFileChunk(uint transferId, uint chunkIndex, byte[] data, int count)
    {
        var buf = new byte[8 + count];
        BinaryPrimitives.WriteUInt32LittleEndian(buf.AsSpan(0, 4), transferId);
        BinaryPrimitives.WriteUInt32LittleEndian(buf.AsSpan(4, 4), chunkIndex);
        Buffer.BlockCopy(data, 0, buf, 8, count);
        return buf;
    }

    public static bool TryDecodeFileChunk(byte[] payload, out uint transferId, out uint chunkIndex, out byte[] chunkData)
    {
        if (payload.Length < 8)
        {
            transferId = 0;
            chunkIndex = 0;
            chunkData = Array.Empty<byte>();
            return false;
        }
        transferId = BinaryPrimitives.ReadUInt32LittleEndian(payload.AsSpan(0, 4));
        chunkIndex = BinaryPrimitives.ReadUInt32LittleEndian(payload.AsSpan(4, 4));
        chunkData = new byte[payload.Length - 8];
        Buffer.BlockCopy(payload, 8, chunkData, 0, chunkData.Length);
        return true;
    }

    public static byte[] EncodeFileAck(uint transferId, byte status, ulong receivedBytes, string sha256Hex = "")
    {
        byte[] shaBytes = string.IsNullOrEmpty(sha256Hex) ? Array.Empty<byte>() : Encoding.UTF8.GetBytes(sha256Hex);
        var buf = new byte[13 + (shaBytes.Length > 0 ? 2 + shaBytes.Length : 0)];
        BinaryPrimitives.WriteUInt32LittleEndian(buf.AsSpan(0, 4), transferId);
        buf[4] = status;
        BinaryPrimitives.WriteUInt64LittleEndian(buf.AsSpan(5, 8), receivedBytes);
        if (shaBytes.Length > 0)
        {
            BinaryPrimitives.WriteUInt16LittleEndian(buf.AsSpan(13, 2), (ushort)shaBytes.Length);
            shaBytes.CopyTo(buf, 15);
        }
        return buf;
    }

    public static bool TryDecodeFileAck(ReadOnlySpan<byte> payload, out FileAckInfo ack)
    {
        if (payload.Length < 13)
        {
            ack = default;
            return false;
        }
        uint id = BinaryPrimitives.ReadUInt32LittleEndian(payload[0..4]);
        byte status = payload[4];
        ulong received = BinaryPrimitives.ReadUInt64LittleEndian(payload[5..13]);
        string sha = "";
        if (payload.Length >= 15)
        {
            ushort shaLen = BinaryPrimitives.ReadUInt16LittleEndian(payload[13..15]);
            if (payload.Length >= 15 + shaLen && shaLen > 0)
            {
                sha = Encoding.UTF8.GetString(payload.Slice(15, shaLen));
            }
        }
        ack = new FileAckInfo(id, status, received, sha);
        return true;
    }

    /// <summary>Errata #2: Nonce(12) = salt(4) | direction(1) | zero(3) | seq(4 LE).</summary>
    public static void BuildNonce(ReadOnlySpan<byte> salt4, byte direction, uint seq, Span<byte> nonce12)
    {
        salt4[..4].CopyTo(nonce12[..4]);
        nonce12[4] = direction;
        nonce12[5] = 0;
        nonce12[6] = 0;
        nonce12[7] = 0;
        BinaryPrimitives.WriteUInt32LittleEndian(nonce12[8..12], seq);
    }

    public static byte[] SealFrame(
        ReadOnlySpan<byte> key16,
        ReadOnlySpan<byte> salt4,
        byte direction,
        in PacketHeader header,
        ReadOnlySpan<byte> plaintext)
    {
        var output = new byte[HeaderBytes + plaintext.Length + TagBytes];
        WriteHeader(output.AsSpan(0, HeaderBytes), header);

        Span<byte> nonce = stackalloc byte[12];
        BuildNonce(salt4, direction, header.Seq, nonce);

        using var aes = new AesGcm(key16, TagBytes);
        aes.Encrypt(
            nonce,
            plaintext,
            output.AsSpan(HeaderBytes, plaintext.Length),
            output.AsSpan(HeaderBytes + plaintext.Length, TagBytes),
            output.AsSpan(0, HeaderBytes));
        return output;
    }

    public static (PacketHeader Header, byte[] Plaintext) OpenFrame(
        ReadOnlySpan<byte> key16,
        ReadOnlySpan<byte> salt4,
        byte direction,
        ReadOnlySpan<byte> wire)
    {
        if (wire.Length < HeaderBytes + TagBytes)
            throw new ArgumentException("Frame shorter than header + GCM tag.");

        var header = ReadHeader(wire[..HeaderBytes]);
        if (header.Magic != Magic || header.Version != Version)
            throw new InvalidOperationException("Invalid Linkly header magic or version.");

        int ctLen = wire.Length - HeaderBytes - TagBytes;
        var plaintext = new byte[ctLen];
        Span<byte> nonce = stackalloc byte[12];
        BuildNonce(salt4, direction, header.Seq, nonce);

        using var aes = new AesGcm(key16, TagBytes);
        aes.Decrypt(
            nonce,
            wire.Slice(HeaderBytes, ctLen),
            wire.Slice(HeaderBytes + ctLen, TagBytes),
            plaintext,
            wire[..HeaderBytes]);
        return (header, plaintext);
    }

    /// <summary>Errata #4: Wrap-safe signed u32 microsecond math (~71.58-minute rollover).</summary>
    public static int DiffU32Us(uint later, uint earlier) => unchecked((int)(later - earlier));

    public static int ComputeRttUs(uint t1, uint t2, uint t3, uint t4)
    {
        int total = DiffU32Us(t4, t1);
        int remote = DiffU32Us(t3, t2);
        return Math.Max(0, total - remote);
    }

    public static int ComputeOffsetUs(uint t1, uint t2, uint t3, uint t4)
    {
        long leg1 = DiffU32Us(t2, t1);
        long leg2 = DiffU32Us(t3, t4);
        return (int)((leg1 + leg2) / 2L);
    }

    public static bool IsValidRelayWebSocketUrl(string? raw)
    {
        if (string.IsNullOrWhiteSpace(raw)) return false;
        if (!Uri.TryCreate(raw.Trim(), UriKind.Absolute, out var uri)) return false;
        if (string.Equals(uri.Scheme, "wss", StringComparison.OrdinalIgnoreCase))
            return !string.IsNullOrWhiteSpace(uri.Host);
        if (string.Equals(uri.Scheme, "ws", StringComparison.OrdinalIgnoreCase))
            return uri.IsLoopback;
        return false;
    }

    public static string BuildRemotePairingUri(string relayUrl, string code, string fingerprintSha256Hex, string pcName)
    {
        string cleanCode = (code ?? "").Trim().ToUpperInvariant();
        string cleanFp = (fingerprintSha256Hex ?? "").Trim().ToLowerInvariant();
        return $"linkly://remote?relay={Uri.EscapeDataString(relayUrl.Trim())}&code={Uri.EscapeDataString(cleanCode)}&fp={Uri.EscapeDataString(cleanFp)}&name={Uri.EscapeDataString(pcName ?? "Windows PC")}";
    }

    public static bool TryParseRemotePairingUri(string? raw, out RemotePairingInfo info)
    {
        info = default;
        if (string.IsNullOrWhiteSpace(raw)) return false;
        if (!Uri.TryCreate(raw.Trim(), UriKind.Absolute, out var uri)) return false;
        if (!string.Equals(uri.Scheme, "linkly", StringComparison.OrdinalIgnoreCase) ||
            !string.Equals(uri.Host, "remote", StringComparison.OrdinalIgnoreCase))
        {
            return false;
        }

        string relay = "";
        string code = "";
        string fp = "";
        string name = "Windows PC";
        string query = uri.Query.TrimStart('?');
        foreach (string part in query.Split('&', StringSplitOptions.RemoveEmptyEntries))
        {
            int eq = part.IndexOf('=');
            string k = eq >= 0 ? Uri.UnescapeDataString(part[..eq]) : Uri.UnescapeDataString(part);
            string v = eq >= 0 ? Uri.UnescapeDataString(part[(eq + 1)..]) : "";
            switch (k)
            {
                case "relay": relay = v.Trim(); break;
                case "code": code = v.Trim().ToUpperInvariant(); break;
                case "fp": fp = v.Trim().ToLowerInvariant(); break;
                case "name": if (!string.IsNullOrWhiteSpace(v)) name = v; break;
            }
        }

        if (!IsValidRelayWebSocketUrl(relay)) return false;
        if (code.Length is < 6 or > 12) return false;
        if (fp.Length < 32) return false;

        info = new RemotePairingInfo(relay, code, fp, name);
        return true;
    }

    public static bool IsRemoteCodeExpired(long expiresAtUtcMs, long nowUtcMs) => nowUtcMs >= expiresAtUtcMs;
}

public sealed class ReplayWindow
{
    private uint _highest;
    private ulong _bitmap;
    private bool _initialized;

    public bool Accept(uint seq)
    {
        if (!_initialized)
        {
            _initialized = true;
            _highest = seq;
            _bitmap = 1UL;
            return true;
        }
        if (seq > _highest)
        {
            uint shift = seq - _highest;
            _bitmap = shift >= 64 ? 1UL : (_bitmap << (int)shift) | 1UL;
            _highest = seq;
            return true;
        }
        uint delta = _highest - seq;
        if (delta >= 64) return false;
        ulong mask = 1UL << (int)delta;
        if ((_bitmap & mask) != 0) return false;
        _bitmap |= mask;
        return true;
    }
}
