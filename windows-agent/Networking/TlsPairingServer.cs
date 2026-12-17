using System;
using System.Buffers.Binary;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Security;
using System.Net.Sockets;
using System.Security.Authentication;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text;
using System.Text.Json;
using System.Threading;
using System.Threading.Tasks;
using LinklyAgent.Input;
using LinklyAgent.Media;
using LinklyAgent.Protocol;

namespace LinklyAgent.Networking;

public sealed record SessionMaterial(byte[] AesKey16, byte[] Salt4, string ClientEndpoint);

public sealed record NetworkAdapterOption(string DisplayName, string IpAddress, bool IsPreferred)
{
    public override string ToString() => $"{DisplayName} — {IpAddress}";
}

public sealed class TlsPairingServer : IDisposable
{
    public const int ControlPort = 48200;
    public const int UdpDataPort = 48201;

    private static readonly string[] ExcludedAdapterKeywords =
    {
        "wsl", "hyper-v", "vethernet", "virtual", "vmware", "virtualbox",
        "loopback", "bluetooth", "docker", "tailscale", "zerotier", "npcap", "hamachi"
    };

    private readonly X509Certificate2 _cert;
    private readonly InputDispatcher _input;
    private readonly FileTransferManager _fileManager;
    private readonly CancellationTokenSource _cts = new();
    private readonly object _activeClientLock = new();
    private readonly ConcurrentDictionary<uint, TaskCompletionSource<bool>> _pendingTextAcks = new();
    private TcpListener? _listener;
    private Func<MessageType, uint, byte[], Task<uint>>? _activeSendAsync;
    private Func<MessageType, uint, byte[], Task<uint>>? _externalSendAsync;
    private CancellationTokenSource? _activeClientCts;
    private long _activeClientId;

    public string FingerprintSha256Hex { get; }
    public string SelectedLanIp { get; set; }
    public string LocalLanIp => SelectedLanIp;
    public string PcName => Environment.MachineName;
    public string ReceivedFilesFolder => _fileManager.ReceivedFolder;
    public IReadOnlyList<FileTransferStatus> TransferHistory => _fileManager.GetHistorySnapshot();

    public event Action<SessionMaterial>? SessionEstablished;
    public event Action<string>? StatusChanged;
    public event Action<string, string>? ConnectionChanged;
    public event Action<string, string>? PacketLogged;
    public event Action<MediaFrameHeader, byte[]>? WebcamFrameReceived;
    public event Action<FileTransferStatus>? FileTransferUpdated;
    public event Action<FileOverwritePrompt>? OverwritePromptRequested;
    public event Action<byte, bool>? PhoneBatteryUpdated;

    public TlsPairingServer(InputDispatcher input)
    {
        _input = input;
        _fileManager = new FileTransferManager();
        _fileManager.TransferUpdated += st => FileTransferUpdated?.Invoke(st);
        _fileManager.OverwritePromptRequested += p => OverwritePromptRequested?.Invoke(p);
        _fileManager.LogEvent += msg => PacketLogged?.Invoke("FILE", msg);
        _cert = CreateSelfSignedEcdsaCert();
        FingerprintSha256Hex = Convert.ToHexString(SHA256.HashData(_cert.RawData)).ToLowerInvariant();
        SelectedLanIp = GetCandidateAdapters().FirstOrDefault()?.IpAddress ?? "127.0.0.1";
    }

    public void AttachExternalTransport(Func<MessageType, uint, byte[], Task<uint>>? sendAsync)
    {
        lock (_activeClientLock)
        {
            _externalSendAsync = sendAsync;
        }
    }

    private Func<MessageType, uint, byte[], Task<uint>>? GetPreferredSendAsync()
    {
        lock (_activeClientLock)
        {
            return _activeSendAsync ?? _externalSendAsync;
        }
    }

    public string BuildPairingUri(string? hostOverride = null)
    {
        string host = string.IsNullOrWhiteSpace(hostOverride) ? SelectedLanIp : hostOverride.Trim();
        return $"linkly://pair?host={Uri.EscapeDataString(host)}&port={ControlPort}&fp={FingerprintSha256Hex}&name={Uri.EscapeDataString(PcName)}";
    }

    public void Start()
    {
        _listener = new TcpListener(IPAddress.Any, ControlPort);
        _listener.Server.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.ReuseAddress, true);
        _listener.Start();
        StatusChanged?.Invoke($"Listening on {SelectedLanIp}:{ControlPort} (TLS 1.2+)");
        _ = AcceptLoopAsync(_cts.Token);
    }

    public async Task<bool> SendFileToPhoneAsync(string filePath)
    {
        var sendAsync = GetPreferredSendAsync();
        if (sendAsync is null)
        {
            PacketLogged?.Invoke("FILE", "Cannot send file: no Android device connected");
            return false;
        }
        return await _fileManager.SendFileAsync(filePath, (t, ts, p) => sendAsync(t, ts, p), _cts.Token).ConfigureAwait(false);
    }

    public async Task<bool> SendTextToPhoneAsync(string utf8Text, int timeoutMs = 3000)
    {
        if (string.IsNullOrEmpty(utf8Text)) return false;
        var sendAsync = GetPreferredSendAsync();
        if (sendAsync is null) return false;

        byte[] payload = WireCodec.EncodeText(0, utf8Text);
        var tcs = new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
        uint sentSeq = await sendAsync(MessageType.Text, (uint)Environment.TickCount, payload).ConfigureAwait(false);
        if (sentSeq == 0) return false;

        _pendingTextAcks[sentSeq] = tcs;
        try
        {
            var completed = await Task.WhenAny(tcs.Task, Task.Delay(timeoutMs)).ConfigureAwait(false);
            return completed == tcs.Task && tcs.Task.Result;
        }
        finally
        {
            _pendingTextAcks.TryRemove(sentSeq, out _);
        }
    }

    public async Task<bool> SendClipboardTextToPhoneAsync(string text)
    {
        if (string.IsNullOrEmpty(text)) return false;
        var sendAsync = GetPreferredSendAsync();
        if (sendAsync is null) return false;

        byte[] payload = WireCodec.EncodeClipboardText(text);
        uint sentSeq = await sendAsync(MessageType.ClipboardText, (uint)Environment.TickCount, payload).ConfigureAwait(false);
        if (sentSeq != 0)
        {
            PacketLogged?.Invoke("CLIPBOARD", $"Pushed PC clipboard text ({text.Length} chars) to phone");
            return true;
        }
        return false;
    }

    public void PauseTransfer(uint transferId)
    {
        _fileManager.PauseTransfer(transferId);
        _ = SendFileControlBestEffortAsync(transferId, FileControlOp.Pause);
    }

    public void ResumeTransfer(uint transferId)
    {
        _fileManager.ResumeTransfer(transferId);
        _ = SendFileControlBestEffortAsync(transferId, FileControlOp.Resume);
    }

    public void CancelTransfer(uint transferId)
    {
        _fileManager.CancelTransfer(transferId);
        _ = SendFileControlBestEffortAsync(transferId, FileControlOp.Cancel);
    }

    public void ResolveIncomingOverwrite(uint transferId, FileOverwriteChoice choice)
    {
        _fileManager.ResolveIncomingOverwrite(transferId, choice);
    }

    private async Task SendFileControlBestEffortAsync(uint transferId, FileControlOp op)
    {
        var sendAsync = GetPreferredSendAsync();
        if (sendAsync is null) return;
        try
        {
            byte[] payload = WireCodec.EncodeFileControl(transferId, op, 0);
            _ = await sendAsync(MessageType.FileControl, (uint)Environment.TickCount, payload).ConfigureAwait(false);
        }
        catch
        {
        }
    }

    private async Task AcceptLoopAsync(CancellationToken ct)
    {
        while (!ct.IsCancellationRequested && _listener is not null)
        {
            try
            {
                var client = await _listener.AcceptTcpClientAsync(ct).ConfigureAwait(false);
                client.NoDelay = true;
                client.Client.SetSocketOption(SocketOptionLevel.Socket, SocketOptionName.KeepAlive, true);
                _ = HandleClientAsync(client, ct);
            }
            catch (OperationCanceledException)
            {
                break;
            }
            catch (ObjectDisposedException)
            {
                break;
            }
            catch (Exception ex)
            {
                StatusChanged?.Invoke($"Control listener warning: {ex.Message}");
            }
        }
    }

    private async Task HandleClientAsync(TcpClient client, CancellationToken hostCt)
    {
        long myClientId = Interlocked.Increment(ref _activeClientId);
        using var linkedCts = CancellationTokenSource.CreateLinkedTokenSource(hostCt);
        lock (_activeClientLock)
        {
            try { _activeClientCts?.Cancel(); } catch { }
            _activeClientCts = linkedCts;
        }
        CancellationToken ct = linkedCts.Token;

        using (client)
        await using (var ssl = new SslStream(client.GetStream(), leaveInnerStreamOpen: false))
        using (var writeLock = new SemaphoreSlim(1, 1))
        {
            Func<MessageType, uint, byte[], Task<uint>>? mySendAsync = null;
            try
            {
                await ssl.AuthenticateAsServerAsync(new SslServerAuthenticationOptions
                {
                    ServerCertificate = _cert,
                    ClientCertificateRequired = false,
                    EnabledSslProtocols = SslProtocols.Tls12 | SslProtocols.Tls13,
                    CertificateRevocationCheckMode = X509RevocationMode.NoCheck
                }, ct).ConfigureAwait(false);

                byte[] aesKey = RandomNumberGenerator.GetBytes(16);
                byte[] salt = RandomNumberGenerator.GetBytes(4);

                var vScreen = System.Windows.Forms.SystemInformation.VirtualScreen;
                int screenW = vScreen.Width > 0 ? vScreen.Width : 1920;
                int screenH = vScreen.Height > 0 ? vScreen.Height : 1080;

                var payload = JsonSerializer.Serialize(new
                {
                    version = 1,
                    pcName = PcName,
                    udpPort = UdpDataPort,
                    screenWidth = screenW,
                    screenHeight = screenH,
                    aesKeyB64 = Convert.ToBase64String(aesKey),
                    saltB64 = Convert.ToBase64String(salt)
                });
                byte[] jsonBytes = Encoding.UTF8.GetBytes(payload + "\n");
                await ssl.WriteAsync(jsonBytes, ct).ConfigureAwait(false);
                await ssl.FlushAsync(ct).ConfigureAwait(false);

                string endpoint = client.Client.RemoteEndPoint?.ToString() ?? "Paired Phone";
                bool isLoopback = endpoint.StartsWith("127.0.0.1", StringComparison.Ordinal) || endpoint.StartsWith("[::1]", StringComparison.Ordinal);
                string transportName = isLoopback ? "USB TCP (adb reverse)" : $"Wi-Fi ({ssl.SslProtocol})";
                var session = new SessionMaterial(aesKey, salt, endpoint);
                SessionEstablished?.Invoke(session);
                StatusChanged?.Invoke($"Connected · {endpoint}");
                ConnectionChanged?.Invoke(endpoint, transportName);
                PacketLogged?.Invoke("TLS", $"Paired with {endpoint} via {transportName}");

                var replay = new ReplayWindow();
                var txSeq = new SequenceCounter();

                async Task<uint> SendEncryptedFrameAsync(MessageType type, uint tsUs, byte[] plain)
                {
                    await writeLock.WaitAsync(ct).ConfigureAwait(false);
                    try
                    {
                        uint seq = txSeq.Next();
                        byte[]? framed = BuildFramedPacket(aesKey, salt, type, seq, tsUs, plain);
                        if (framed is null) return 0;
                        await ssl.WriteAsync(framed, ct).ConfigureAwait(false);
                        await ssl.FlushAsync(ct).ConfigureAwait(false);
                        return seq;
                    }
                    finally
                    {
                        writeLock.Release();
                    }
                }

                mySendAsync = SendEncryptedFrameAsync;
                lock (_activeClientLock)
                {
                    if (Interlocked.Read(ref _activeClientId) == myClientId)
                    {
                        _activeSendAsync = mySendAsync;
                    }
                }

                byte[] lenBuf = new byte[2];
                while (!ct.IsCancellationRequested)
                {
                    if (!await ReadExactAsync(ssl, lenBuf, ct).ConfigureAwait(false)) break;
                    int frameLen = (lenBuf[0] << 8) | lenBuf[1];
                    if (frameLen is < 32 or > 65535) break;

                    byte[] frame = new byte[frameLen];
                    if (!await ReadExactAsync(ssl, frame, ct).ConfigureAwait(false)) break;

                    var (header, plaintext) = WireCodec.OpenFrame(aesKey, salt, WireCodec.DirPhoneToPc, frame);
                    if (!replay.Accept(header.Seq)) continue;

                    await HandleDecryptedPacketAsync(header, plaintext, SendEncryptedFrameAsync).ConfigureAwait(false);
                }
            }
            catch (OperationCanceledException)
            {
            }
            catch (ObjectDisposedException)
            {
            }
            catch (Exception ex)
            {
                if (Interlocked.Read(ref _activeClientId) == myClientId)
                {
                    StatusChanged?.Invoke($"Disconnected ({ex.GetType().Name})");
                    PacketLogged?.Invoke("TLS", $"Session ended: {ex.Message}");
                }
            }
            finally
            {
                bool isCurrent = Interlocked.Read(ref _activeClientId) == myClientId;
                lock (_activeClientLock)
                {
                    if (ReferenceEquals(_activeSendAsync, mySendAsync))
                    {
                        _activeSendAsync = null;
                    }
                    if (ReferenceEquals(_activeClientCts, linkedCts))
                    {
                        _activeClientCts = null;
                    }
                }
                if (isCurrent)
                {
                    foreach (var kv in _pendingTextAcks)
                    {
                        if (_pendingTextAcks.TryRemove(kv.Key, out var tcs))
                        {
                            tcs.TrySetResult(false);
                        }
                    }
                    _fileManager.CancelIncoming();
                    ConnectionChanged?.Invoke("Disconnected", "Waiting for Android...");
                    _input.ReleaseAll();
                }
            }
        }
    }

    public async Task HandleDecryptedPacketAsync(
        PacketHeader header,
        byte[] plaintext,
        Func<MessageType, uint, byte[], Task<uint>> sendAsync)
    {
        if (header.Type == MessageType.Ping)
        {
            if (WireCodec.TryDecodePingBattery(plaintext, out byte batteryPct, out bool isCharging))
            {
                PhoneBatteryUpdated?.Invoke(batteryPct, isCharging);
            }
            _ = await sendAsync(MessageType.Pong, header.TimestampUs, Array.Empty<byte>()).ConfigureAwait(false);
        }
        else if (header.Type == MessageType.Text)
        {
            _input.DispatchPacket(header.Type, plaintext);
            LogInputPacket(header.Type, plaintext.Length);
            byte[] textAck = WireCodec.EncodeTextAck(header.Seq, 0);
            _ = await sendAsync(MessageType.TextAck, (uint)Environment.TickCount, textAck).ConfigureAwait(false);
        }
        else if (header.Type == MessageType.TextAck)
        {
            ResolveTextAck(plaintext);
        }
        else if (header.Type == MessageType.WebcamFrame)
        {
            DispatchWebcamFrame(plaintext);
        }
        else if (header.Type == MessageType.FileMeta)
        {
            byte[]? ack = _fileManager.HandleIncomingMeta(plaintext);
            if (ack is not null)
            {
                _ = await sendAsync(MessageType.FileAck, (uint)Environment.TickCount, ack).ConfigureAwait(false);
            }
        }
        else if (header.Type == MessageType.FileChunk)
        {
            byte[]? ack = _fileManager.HandleIncomingChunk(plaintext);
            if (ack is not null)
            {
                _ = await sendAsync(MessageType.FileAck, (uint)Environment.TickCount, ack).ConfigureAwait(false);
            }
        }
        else if (header.Type == MessageType.FileAck)
        {
            _fileManager.HandleIncomingAck(plaintext);
        }
        else if (header.Type == MessageType.FileControl)
        {
            _fileManager.HandleIncomingFileControl(plaintext);
        }
        else if (header.Type == MessageType.ClipboardImage)
        {
            bool pasted = _input.HandleClipboardImagePayload(plaintext);
            PacketLogged?.Invoke("CLIPBOARD", pasted ? $"Clipboard image pasted ({plaintext.Length}B)" : $"Clipboard image chunk ({plaintext.Length}B)");
        }
        else if (header.Type == MessageType.OpenUrl)
        {
            if (WireCodec.TryDecodeOpenUrl(plaintext, out string openUrl))
            {
                try
                {
                    Process.Start(new ProcessStartInfo(openUrl) { UseShellExecute = true });
                    PacketLogged?.Invoke("LINK", $"Opened link on PC: {openUrl}");
                }
                catch (Exception ex)
                {
                    PacketLogged?.Invoke("LINK", $"Could not open link: {ex.Message}");
                }
            }
            else
            {
                PacketLogged?.Invoke("LINK", "Blocked invalid or unsafe URL payload");
            }
        }
        else if (header.Type == MessageType.SystemAction)
        {
            if (WireCodec.TryDecodeSystemAction(plaintext, out var actionOp))
            {
                _input.HandleSystemAction(actionOp);
                PacketLogged?.Invoke("SYSTEM", $"Executed {actionOp}");
            }
        }
        else
        {
            _input.DispatchPacket(header.Type, plaintext);
            LogInputPacket(header.Type, plaintext.Length);
        }
    }

    private void ResolveTextAck(byte[] plaintext)
    {
        if (WireCodec.TryDecodeTextAck(plaintext, out var ack) &&
            _pendingTextAcks.TryRemove(ack.AckedSeq, out var tcs))
        {
            tcs.TrySetResult(ack.Status == 0);
        }
    }

    private void LogInputPacket(MessageType type, int len)
    {
        switch (type)
        {
            case MessageType.Input:
                PacketLogged?.Invoke("PEN", $"TCP batch ({len}B) · {_input.Pen.ActiveBackendLabel}");
                break;
            case MessageType.Mouse:
                PacketLogged?.Invoke("MOUSE", $"TCP delta ({len}B)");
                break;
            case MessageType.Key:
                PacketLogged?.Invoke("KEY", $"TCP HID key ({len}B)");
                break;
            case MessageType.Text:
                PacketLogged?.Invoke("TEXT", $"TCP UTF-8 ({len}B)");
                break;
            case MessageType.ReleaseAll:
                PacketLogged?.Invoke("CTRL", "RELEASE_ALL received");
                break;
        }
    }

    private void DispatchWebcamFrame(byte[] plaintext)
    {
        if (WireCodec.TryDecodeMediaFrame(plaintext, out var mHdr, out var jpegSpan))
        {
            byte[] jpegBytes = jpegSpan.ToArray();
            WebcamFrameReceived?.Invoke(mHdr, jpegBytes);
            PacketLogged?.Invoke("WEBCAM", $"RX {mHdr.Width}x{mHdr.Height} Frame #{mHdr.FrameSeq} ({jpegBytes.Length / 1024} KB)");
        }
    }

    private static byte[]? BuildFramedPacket(
        byte[] aesKey,
        byte[] salt,
        MessageType type,
        uint seq,
        uint tsUs,
        byte[] plain)
    {
        var hdr = new PacketHeader(WireCodec.Magic, WireCodec.Version, type, 0x0001, seq, tsUs, (ushort)plain.Length);
        byte[] sealedWire = WireCodec.SealFrame(aesKey, salt, WireCodec.DirPcToPhone, hdr, plain);
        if (sealedWire.Length > 65535) return null;

        byte[] framed = new byte[2 + sealedWire.Length];
        BinaryPrimitives.WriteUInt16BigEndian(framed.AsSpan(0, 2), (ushort)sealedWire.Length);
        Buffer.BlockCopy(sealedWire, 0, framed, 2, sealedWire.Length);
        return framed;
    }

    private sealed class SequenceCounter
    {
        private uint _seq = 1;
        public uint Next() => Interlocked.Increment(ref _seq);
    }

    private static async Task<bool> ReadExactAsync(Stream stream, byte[] buffer, CancellationToken ct)
    {
        int read = 0;
        while (read < buffer.Length)
        {
            int n = await stream.ReadAsync(buffer.AsMemory(read, buffer.Length - read), ct).ConfigureAwait(false);
            if (n <= 0) return false;
            read += n;
        }
        return true;
    }

    private static X509Certificate2 CreateSelfSignedEcdsaCert()
    {
        using var ecdsa = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        var req = new CertificateRequest("CN=Linkly-PC-Agent", ecdsa, HashAlgorithmName.SHA256);
        using var ephemeral = req.CreateSelfSigned(DateTimeOffset.UtcNow.AddDays(-1), DateTimeOffset.UtcNow.AddYears(2));
        return new X509Certificate2(ephemeral.Export(X509ContentType.Pfx));
    }

    public static IReadOnlyList<NetworkAdapterOption> GetCandidateAdapters()
    {
        var scored = new List<(int Score, NetworkAdapterOption Option)>();
        var seenIps = new HashSet<string>(StringComparer.Ordinal);

        foreach (var ni in NetworkInterface.GetAllNetworkInterfaces())
        {
            if (ni.OperationalStatus != OperationalStatus.Up) continue;
            if (ni.NetworkInterfaceType is NetworkInterfaceType.Loopback or NetworkInterfaceType.Tunnel) continue;

            string combined = $"{ni.Name} {ni.Description}".ToLowerInvariant();
            if (ExcludedAdapterKeywords.Any(k => combined.Contains(k, StringComparison.Ordinal))) continue;

            var ipProps = ni.GetIPProperties();
            bool hasGateway = ipProps.GatewayAddresses.Any(g =>
                g.Address.AddressFamily == AddressFamily.InterNetwork &&
                !IPAddress.Any.Equals(g.Address));

            foreach (var ua in ipProps.UnicastAddresses)
            {
                if (ua.Address.AddressFamily != AddressFamily.InterNetwork) continue;
                string ipStr = ua.Address.ToString();
                if (ipStr.StartsWith("127.", StringComparison.Ordinal) || ipStr.StartsWith("169.254.", StringComparison.Ordinal))
                    continue;
                if (!seenIps.Add(ipStr)) continue;

                int score = 0;
                if (hasGateway) score += 100;
                if (ni.NetworkInterfaceType == NetworkInterfaceType.Wireless80211) score += 60;
                else if (ni.NetworkInterfaceType == NetworkInterfaceType.Ethernet) score += 50;
                if (ipStr.StartsWith("192.168.", StringComparison.Ordinal) || ipStr.StartsWith("10.", StringComparison.Ordinal))
                    score += 20;

                scored.Add((score, new NetworkAdapterOption(ni.Name, ipStr, hasGateway)));
            }
        }

        if (scored.Count == 0)
        {
            return new[] { new NetworkAdapterOption("Localhost (USB / Offline)", "127.0.0.1", false) };
        }

        return scored
            .OrderByDescending(x => x.Score)
            .Select(x => x.Option)
            .ToList();
    }

    public void Dispose()
    {
        _cts.Cancel();
        _listener?.Stop();
        _fileManager.Dispose();
        _cert.Dispose();
        _cts.Dispose();
    }
}
