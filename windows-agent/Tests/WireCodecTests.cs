using System;
using System.Security.Cryptography;
using LinklyAgent.Input;
using LinklyAgent.Protocol;
using Xunit;

namespace LinklyAgent.Tests;

public sealed class WireCodecTests
{
    [Fact]
    public void U32TimestampWrapAroundComputesExactRttAndOffset()
    {
        uint t1 = 0xFFFF_FE00;
        uint t4 = 0x0000_0200; // +1024 us across 71.58-minute rollover
        uint t2 = unchecked(t1 + 400u + 5000u);
        uint t3 = unchecked(t2 + 224u);

        Assert.Equal(800, WireCodec.ComputeRttUs(t1, t2, t3, t4));
        Assert.Equal(5000, WireCodec.ComputeOffsetUs(t1, t2, t3, t4));
    }

    [Fact]
    public void AesGcmRejectsTamperedHeaderAad()
    {
        byte[] key = RandomNumberGenerator.GetBytes(16);
        byte[] salt = RandomNumberGenerator.GetBytes(4);
        byte[] payload = WireCodec.EncodeKey(0x04, true, 0x02);
        var header = new PacketHeader(WireCodec.Magic, WireCodec.Version, MessageType.Key, 0x0001, 7, 1000, (ushort)payload.Length);

        byte[] wire = WireCodec.SealFrame(key, salt, WireCodec.DirPhoneToPc, header, payload);
        wire[10] ^= 0x01; // Tamper timestampUs byte inside 16-byte header AAD

        Assert.Throws<AuthenticationTagMismatchException>(() =>
            WireCodec.OpenFrame(key, salt, WireCodec.DirPhoneToPc, wire));
    }

    [Fact]
    public void ReplayWindowBlocksDuplicatesAndOldSeq()
    {
        var window = new ReplayWindow();
        Assert.True(window.Accept(10));
        Assert.False(window.Accept(10));
        Assert.True(window.Accept(80));
        Assert.False(window.Accept(10));
        Assert.True(window.Accept(79));
    }

    [Fact]
    public void Errata1PayloadEncodersMatchExactLengths()
    {
        Assert.Equal(33, WireCodec.EncodeSinglePenInput(1000, 0.5f, 0.5f, 32000, 0, 0, 2).Length);
        Assert.Equal(4, WireCodec.EncodeKey(0x04, true, 0).Length);
        Assert.Equal(10, WireCodec.EncodeMouse(5, -5, 1, 0, 1).Length);
        Assert.Equal(6, WireCodec.EncodeText(1, "Ok").Length);
    }

    [Fact]
    public void PenInputRecordMatchesErrata1FieldOffsets()
    {
        byte[] single = WireCodec.EncodeSinglePenInput(50_000UL, 0.75f, 0.25f, 49152, 1500, -1200, 2, 1);
        Assert.Equal(33, single.Length);
        Assert.Equal(1, single[0]); // batch count
        Assert.Equal(2, single[1 + 28]); // action = move
        Assert.Equal(1, single[1 + 29]); // tool = eraser
    }

    [Fact]
    public void HidKeyMapResolvesStandardFunctionAndExtendedNavigationKeys()
    {
        Assert.True(LinklyAgent.Input.HidKeyMap.TryResolve(0x04, out ushort vkA, out bool extA));
        Assert.Equal((ushort)0x41, vkA);
        Assert.False(extA);

        Assert.True(LinklyAgent.Input.HidKeyMap.TryResolve(0x45, out ushort vkF12, out bool extF12));
        Assert.Equal((ushort)0x7B, vkF12);
        Assert.False(extF12);

        Assert.True(LinklyAgent.Input.HidKeyMap.TryResolve(0x4F, out ushort vkRight, out bool extRight));
        Assert.Equal((ushort)0x27, vkRight);
        Assert.True(extRight);
    }

    [Fact]
    public void Utf8EmojiTextEncodesExactByteLength()
    {
        byte[] frame = WireCodec.EncodeText(1, "Hi 🚀");
        Assert.Equal(4 + 3 + 4, frame.Length);
    }

    [Fact]
    public void MediaFrameEnvelopeRoundTripsCleanly()
    {
        byte[] jpeg = new byte[] { 0xFF, 0xD8, 0xAA, 0xBB };
        byte[] payload = WireCodec.EncodeMediaFrame(1, 0, 1, 1280, 720, 99, jpeg);
        Assert.Equal(16, payload.Length);
        Assert.True(WireCodec.TryDecodeMediaFrame(payload, out var hdr, out var decoded));
        Assert.Equal((ushort)1280, hdr.Width);
        Assert.Equal((ushort)720, hdr.Height);
        Assert.Equal(99u, hdr.FrameSeq);
        Assert.Equal(jpeg, decoded.ToArray());
    }

    [Fact]
    public void FileTransferPacketsRoundTripCleanly()
    {
        byte[] metaRaw = WireCodec.EncodeFileMeta(42u, 128_000UL, (uint)WireCodec.FileChunkSize, "notes.pdf", "application/pdf");
        Assert.True(WireCodec.TryDecodeFileMeta(metaRaw, out var meta));
        Assert.Equal(42u, meta.TransferId);
        Assert.Equal(128_000UL, meta.TotalBytes);
        Assert.Equal("notes.pdf", meta.FileName);
        Assert.Equal("application/pdf", meta.MimeType);

        byte[] sample = new byte[] { 1, 2, 3, 4, 5 };
        byte[] chunkRaw = WireCodec.EncodeFileChunk(42u, 3u, sample, sample.Length);
        Assert.True(WireCodec.TryDecodeFileChunk(chunkRaw, out uint tid, out uint idx, out byte[] outBytes));
        Assert.Equal(42u, tid);
        Assert.Equal(3u, idx);
        Assert.Equal(sample, outBytes);

        byte[] ackRaw = WireCodec.EncodeFileAck(42u, 1, 128_000UL);
        Assert.True(WireCodec.TryDecodeFileAck(ackRaw, out var ack));
        Assert.Equal(42u, ack.TransferId);
        Assert.Equal((byte)1, ack.Status);
        Assert.Equal(128_000UL, ack.ReceivedBytes);
    }

    [Fact]
    public void TextAckAndFileControlRoundTripCleanly()
    {
        byte[] ackRaw = WireCodec.EncodeTextAck(77u, 0);
        Assert.Equal(5, ackRaw.Length);
        Assert.True(WireCodec.TryDecodeTextAck(ackRaw, out var textAck));
        Assert.Equal(77u, textAck.AckedSeq);
        Assert.Equal((byte)0, textAck.Status);

        byte[] ctrlRaw = WireCodec.EncodeFileControl(91u, FileControlOp.Pause, 65536UL);
        Assert.Equal(13, ctrlRaw.Length);
        Assert.True(WireCodec.TryDecodeFileControl(ctrlRaw, out var ctrl));
        Assert.Equal(91u, ctrl.TransferId);
        Assert.Equal(FileControlOp.Pause, ctrl.Op);
        Assert.Equal(65536UL, ctrl.OffsetBytes);
    }

    [Fact]
    public void ExtendedFileMetaWithSha256RoundTripCleanly()
    {
        string sha = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
        byte[] metaRaw = WireCodec.EncodeFileMeta(88u, 512_000UL, 64_000u, "report.pdf", "application/pdf", sha, 128_000UL, 1);
        Assert.True(WireCodec.TryDecodeFileMeta(metaRaw, out var meta));
        Assert.Equal(88u, meta.TransferId);
        Assert.Equal(sha, meta.Sha256Hex);
        Assert.Equal(128_000UL, meta.ResumeOffset);
        Assert.Equal((byte)1, meta.CollisionPolicy);
    }

    [Fact]
    public void RemotePairingUriRoundTripsAndRejectsNonWss()
    {
        string fp = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
        string uri = WireCodec.BuildRemotePairingUri("wss://relay.linkly.example", "k7m9p4r2", fp, "Studio PC");
        Assert.True(WireCodec.TryParseRemotePairingUri(uri, out var info));
        Assert.Equal("wss://relay.linkly.example", info.RelayUrl);
        Assert.Equal("K7M9P4R2", info.Code);
        Assert.Equal(fp, info.FingerprintSha256);
        Assert.Equal("Studio PC", info.PcName);

        Assert.False(WireCodec.IsValidRelayWebSocketUrl("ws://public-host.example:8080"));
        Assert.True(WireCodec.IsValidRelayWebSocketUrl("ws://127.0.0.1:8080"));
        Assert.True(WireCodec.IsRemoteCodeExpired(1000, 1000));
        Assert.False(WireCodec.IsRemoteCodeExpired(2000, 1000));
    }

    [Fact]
    public void ClipboardImagePacketRoundTripsAndRejectsShortPayload()
    {
        Assert.Equal((byte)16, (byte)MessageType.ClipboardImage);
        Assert.Equal(44_000, WireCodec.ClipboardImageChunkSize);

        byte[] sample = new byte[] { 10, 20, 30, 40, 50 };
        byte[] wire = WireCodec.EncodeClipboardImage(77u, 1, 3, 1, true, sample, 1, 3);
        Assert.Equal(13, wire.Length);

        Assert.True(WireCodec.TryDecodeClipboardImage(wire, out var chunk));
        Assert.Equal(77u, chunk.ImageId);
        Assert.Equal((ushort)1, chunk.ChunkIndex);
        Assert.Equal((ushort)3, chunk.TotalChunks);
        Assert.Equal((byte)1, chunk.Format);
        Assert.True(chunk.AutoPaste);
        Assert.Equal(new byte[] { 20, 30, 40 }, chunk.Data);

        Assert.False(WireCodec.TryDecodeClipboardImage(new byte[] { 1, 2, 3, 4 }, out _));
    }

    [Fact]
    public void Phase7BEcosystemPacketsRoundTripAndValidateUrls()
    {
        byte[] ping = WireCodec.EncodePingBattery(42000u, 87, true);
        Assert.Equal(6, ping.Length);
        Assert.True(WireCodec.TryDecodePingBattery(ping, out byte pct, out bool charging));
        Assert.Equal((byte)87, pct);
        Assert.True(charging);

        Assert.True(WireCodec.IsValidHttpUrl("https://github.com/linkly"));
        Assert.False(WireCodec.IsValidHttpUrl("file:///C:/Windows/System32/cmd.exe"));
        Assert.False(WireCodec.IsValidHttpUrl("javascript:alert(1)"));

        byte[] openUrl = WireCodec.EncodeOpenUrl("https://example.com/docs");
        Assert.True(WireCodec.TryDecodeOpenUrl(openUrl, out string decodedUrl));
        Assert.Equal("https://example.com/docs", decodedUrl);
        Assert.False(WireCodec.TryDecodeOpenUrl(WireCodec.EncodeOpenUrl("file:///etc/passwd"), out _));

        byte[] action = WireCodec.EncodeSystemAction(SystemActionOp.LockPc);
        Assert.Single(action);
        Assert.True(WireCodec.TryDecodeSystemAction(action, out var decodedOp));
        Assert.Equal(SystemActionOp.LockPc, decodedOp);

        byte[] clip = WireCodec.EncodeClipboardText("PC clipboard 🚀");
        Assert.True(WireCodec.TryDecodeClipboardText(clip, out string decodedClip));
        Assert.Equal("PC clipboard 🚀", decodedClip);
    }
}
