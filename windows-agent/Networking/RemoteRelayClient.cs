using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Net.WebSockets;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Threading;
using System.Threading.Tasks;
using LinklyAgent.Protocol;

namespace LinklyAgent.Networking;

public sealed record TrustedRemoteDevice(
    string DeviceId,
    string DeviceName,
    string TokenHash,
    DateTime AuthorizedUtc
);

public sealed record RemoteApprovalRequest(
    string RequestId,
    string Code,
    string DeviceId,
    string DeviceName,
    string RemoteIp,
    string PhoneEcdhPubB64
);

public sealed class RemoteRelayClient : IDisposable
{
    private sealed class PersistedRemoteState
    {
        public string RelayUrl { get; set; } = "";
        public string PcId { get; set; } = Guid.NewGuid().ToString("N");
        public string HostToken { get; set; } = "";
        public List<TrustedRemoteDevice> Devices { get; set; } = new();
    }

    private readonly TlsPairingServer _tlsServer;
    private readonly string _statePath;
    private readonly object _stateLock = new();
    private readonly SemaphoreSlim _wsSendLock = new(1, 1);
    private readonly CancellationTokenSource _rootCts = new();
    private PersistedRemoteState _persisted = new();

    private CancellationTokenSource? _loopCts;
    private ClientWebSocket? _ws;
    private byte[]? _e2eKey;
    private byte[]? _e2eSalt;
    private ReplayWindow _replay = new();
    private uint _txSeq = 1;
    private string _currentPairingCode = "";
    private long _codeExpiresAtMs;
    private string _connectedPhoneLabel = "";

    public string RelayUrl { get { lock (_stateLock) return _persisted.RelayUrl; } }
    public string PcId { get { lock (_stateLock) return _persisted.PcId; } }
    public string CurrentPairingCode => _currentPairingCode;
    public long CodeExpiresAtMs => _codeExpiresAtMs;
    public bool IsRelayConnected => _ws?.State == WebSocketState.Open;

    public IReadOnlyList<TrustedRemoteDevice> TrustedDevices
    {
        get { lock (_stateLock) return _persisted.Devices.ToList(); }
    }

    public event Action<string, bool>? RelayStatusChanged;
    public event Action<string, long>? PairingCodeUpdated;
    public event Action<RemoteApprovalRequest>? ApprovalRequested;
    public event Action<IReadOnlyList<TrustedRemoteDevice>>? DevicesUpdated;
    public event Action<string, string>? PacketLogged;

    public RemoteRelayClient(TlsPairingServer tlsServer)
    {
        _tlsServer = tlsServer;
        string baseDir = Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "Linkly");
        Directory.CreateDirectory(baseDir);
        _statePath = Path.Combine(baseDir, "remote-state.dpapi");
        LoadProtectedState();
    }

    public void Start()
    {
        string url = RelayUrl;
        if (WireCodec.IsValidRelayWebSocketUrl(url))
        {
            StartLoop(url);
        }
        else
        {
            RelayStatusChanged?.Invoke("Relay not configured (enter wss:// URL)", false);
        }
    }

    public void ConfigureAndConnect(string relayUrl)
    {
        string cleaned = (relayUrl ?? "").Trim();
        lock (_stateLock)
        {
            _persisted.RelayUrl = cleaned;
            SaveProtectedStateLocked();
        }
        StopLoop();
        if (!WireCodec.IsValidRelayWebSocketUrl(cleaned))
        {
            RelayStatusChanged?.Invoke("Relay not configured — enter valid wss:// URL", false);
            return;
        }
        StartLoop(cleaned);
    }

    public void DisconnectRelay()
    {
        StopLoop();
        ClearActiveSession();
        RelayStatusChanged?.Invoke("Remote relay paused", false);
    }

    public void RefreshPairingCode()
    {
        _ = SendJsonControlAsync(new { type = "refresh_code" });
    }

    public async Task RespondToApprovalAsync(string requestId, bool approved)
    {
        if (!approved)
        {
            await SendJsonControlAsync(new
            {
                type = "pair_decision",
                requestId,
                approved = false
            }).ConfigureAwait(false);
            PacketLogged?.Invoke("REMOTE", "Declined remote pairing request");
            return;
        }

        RemoteApprovalRequest? req = null;
        lock (_pendingLock)
        {
            _pendingApprovals.TryGetValue(requestId, out req);
            _pendingApprovals.Remove(requestId);
        }
        if (req is null) return;

        using var pcEcdh = ECDiffieHellman.Create(ECCurve.NamedCurves.nistP256);
        string pcPubB64 = Convert.ToBase64String(pcEcdh.PublicKey.ExportSubjectPublicKeyInfo());
        byte[] derivedKey = DeriveRelaySessionKey(pcEcdh, req.PhoneEcdhPubB64, _tlsServer.FingerprintSha256Hex);
        byte[] salt = RandomNumberGenerator.GetBytes(4);
        var vScreen = System.Windows.Forms.SystemInformation.VirtualScreen;

        BindRemoteSessionKeys(derivedKey, salt, req.DeviceName);

        await SendJsonControlAsync(new
        {
            type = "pair_decision",
            requestId = req.RequestId,
            approved = true,
            pcEcdhPubB64 = pcPubB64,
            saltB64 = Convert.ToBase64String(salt),
            screenWidth = vScreen.Width > 0 ? vScreen.Width : 1920,
            screenHeight = vScreen.Height > 0 ? vScreen.Height : 1080
        }).ConfigureAwait(false);

        PacketLogged?.Invoke("REMOTE", $"Approved remote pairing for {req.DeviceName}");
    }

    public async Task RevokeDeviceAsync(string deviceId)
    {
        lock (_stateLock)
        {
            _persisted.Devices.RemoveAll(d => d.DeviceId == deviceId);
            SaveProtectedStateLocked();
        }
        DevicesUpdated?.Invoke(TrustedDevices);
        await SendJsonControlAsync(new { type = "revoke_device", deviceId }).ConfigureAwait(false);
        ClearActiveSession();
        PacketLogged?.Invoke("REMOTE", $"Revoked trusted remote device {deviceId}");
    }

    private readonly object _pendingLock = new();
    private readonly Dictionary<string, RemoteApprovalRequest> _pendingApprovals = new(StringComparer.Ordinal);

    private void StartLoop(string url)
    {
        var nextCts = CancellationTokenSource.CreateLinkedTokenSource(_rootCts.Token);
        _loopCts = nextCts;
        _ = Task.Run(() => RunRelayLoopAsync(url, nextCts.Token));
    }

    private void StopLoop()
    {
        try { _loopCts?.Cancel(); } catch { }
        try { _ws?.Abort(); } catch { }
        try { _ws?.Dispose(); } catch { }
        _ws = null;
        _loopCts?.Dispose();
        _loopCts = null;
    }

    private async Task RunRelayLoopAsync(string url, CancellationToken ct)
    {
        int attempt = 0;
        while (!ct.IsCancellationRequested)
        {
            using var ws = new ClientWebSocket();
            ws.Options.KeepAliveInterval = TimeSpan.FromSeconds(20);
            _ws = ws;
            try
            {
                RelayStatusChanged?.Invoke("Connecting to relay...", false);
                await ws.ConnectAsync(new Uri(url), ct).ConfigureAwait(false);
                attempt = 0;

                string pcId;
                string hostToken;
                List<object> trustedHashes;
                lock (_stateLock)
                {
                    pcId = _persisted.PcId;
                    hostToken = _persisted.HostToken;
                    trustedHashes = _persisted.Devices
                        .Select(d => (object)new { deviceId = d.DeviceId, deviceName = d.DeviceName, tokenHash = d.TokenHash })
                        .ToList();
                }

                await SendJsonOnSocketAsync(ws, new
                {
                    type = "register_pc",
                    pcId,
                    pcName = _tlsServer.PcName,
                    fingerprintSha256 = _tlsServer.FingerprintSha256Hex,
                    hostToken,
                    trustedDeviceHashes = trustedHashes
                }, ct).ConfigureAwait(false);

                RelayStatusChanged?.Invoke("Relay online · Code ready", true);
                await ReceiveLoopAsync(ws, ct).ConfigureAwait(false);
            }
            catch (OperationCanceledException)
            {
                break;
            }
            catch (Exception ex)
            {
                PacketLogged?.Invoke("REMOTE", $"Relay connection note: {ex.Message}");
            }
            finally
            {
                if (ReferenceEquals(_ws, ws)) _ws = null;
                ClearActiveSession();
            }

            if (ct.IsCancellationRequested) break;
            int delayMs = Math.Min(10_000, 2_000 * (1 << Math.Min(attempt, 2)));
            attempt++;
            RelayStatusChanged?.Invoke($"Reconnecting relay ({delayMs / 1000}s)...", false);
            try { await Task.Delay(delayMs, ct).ConfigureAwait(false); } catch { break; }
        }
    }

    private async Task ReceiveLoopAsync(ClientWebSocket ws, CancellationToken ct)
    {
        byte[] recvBuf = new byte[65536];
        using var ms = new MemoryStream();
        while (!ct.IsCancellationRequested && ws.State == WebSocketState.Open)
        {
            ms.SetLength(0);
            WebSocketReceiveResult res;
            do
            {
                res = await ws.ReceiveAsync(new ArraySegment<byte>(recvBuf), ct).ConfigureAwait(false);
                if (res.MessageType == WebSocketMessageType.Close) return;
                ms.Write(recvBuf, 0, res.Count);
                if (ms.Length > 262144) return;
            }
            while (!res.EndOfMessage);

            byte[] payload = ms.ToArray();
            if (res.MessageType == WebSocketMessageType.Binary)
            {
                await HandleBinaryFrameAsync(payload).ConfigureAwait(false);
            }
            else if (res.MessageType == WebSocketMessageType.Text)
            {
                string json = Encoding.UTF8.GetString(payload);
                await HandleControlJsonAsync(json).ConfigureAwait(false);
            }
        }
    }

    private async Task HandleControlJsonAsync(string json)
    {
        using var doc = JsonDocument.Parse(json);
        var root = doc.RootElement;
        string type = root.TryGetProperty("type", out var tEl) ? (tEl.GetString() ?? "") : "";

        switch (type)
        {
            case "pc_registered":
            {
                string hostToken = root.GetProperty("hostToken").GetString() ?? "";
                string code = root.GetProperty("code").GetString() ?? "";
                long exp = root.GetProperty("expiresAtMs").GetInt64();
                lock (_stateLock)
                {
                    if (!string.IsNullOrEmpty(hostToken)) _persisted.HostToken = hostToken;
                    SaveProtectedStateLocked();
                }
                _currentPairingCode = code;
                _codeExpiresAtMs = exp;
                PairingCodeUpdated?.Invoke(code, exp);
                PacketLogged?.Invoke("REMOTE", $"Registered with relay · Temporary code {code}");
                break;
            }
            case "pairing_code":
            {
                string code = root.GetProperty("code").GetString() ?? "";
                long exp = root.GetProperty("expiresAtMs").GetInt64();
                _currentPairingCode = code;
                _codeExpiresAtMs = exp;
                PairingCodeUpdated?.Invoke(code, exp);
                break;
            }
            case "pair_approval_request":
            {
                var req = new RemoteApprovalRequest(
                    RequestId: root.GetProperty("requestId").GetString() ?? "",
                    Code: root.GetProperty("code").GetString() ?? "",
                    DeviceId: root.GetProperty("deviceId").GetString() ?? "",
                    DeviceName: root.GetProperty("deviceName").GetString() ?? "Android Phone",
                    RemoteIp: root.TryGetProperty("remoteIp", out var ipEl) ? (ipEl.GetString() ?? "remote") : "remote",
                    PhoneEcdhPubB64: root.GetProperty("phoneEcdhPubB64").GetString() ?? ""
                );
                lock (_pendingLock)
                {
                    _pendingApprovals[req.RequestId] = req;
                }
                ApprovalRequested?.Invoke(req);
                break;
            }
            case "device_authorized":
            {
                string devId = root.GetProperty("deviceId").GetString() ?? "";
                string devName = root.GetProperty("deviceName").GetString() ?? "Android Phone";
                string tokenHash = root.GetProperty("tokenHash").GetString() ?? "";
                lock (_stateLock)
                {
                    _persisted.Devices.RemoveAll(d => d.DeviceId == devId);
                    _persisted.Devices.Insert(0, new TrustedRemoteDevice(devId, devName, tokenHash, DateTime.UtcNow));
                    SaveProtectedStateLocked();
                }
                DevicesUpdated?.Invoke(TrustedDevices);
                break;
            }
            case "session_offer":
            {
                string devId = root.GetProperty("deviceId").GetString() ?? "";
                string devName = root.TryGetProperty("deviceName", out var devNameEl) ? (devNameEl.GetString() ?? "Trusted Phone") : "Trusted Phone";
                string phonePub = root.GetProperty("phoneEcdhPubB64").GetString() ?? "";
                bool known;
                lock (_stateLock)
                {
                    known = _persisted.Devices.Any(d => d.DeviceId == devId);
                }
                if (!known || string.IsNullOrEmpty(phonePub)) return;

                using var pcEcdh = ECDiffieHellman.Create(ECCurve.NamedCurves.nistP256);
                string pcPubB64 = Convert.ToBase64String(pcEcdh.PublicKey.ExportSubjectPublicKeyInfo());
                byte[] derivedKey = DeriveRelaySessionKey(pcEcdh, phonePub, _tlsServer.FingerprintSha256Hex);
                byte[] salt = RandomNumberGenerator.GetBytes(4);
                var vScreen = System.Windows.Forms.SystemInformation.VirtualScreen;

                BindRemoteSessionKeys(derivedKey, salt, devName);

                await SendJsonControlAsync(new
                {
                    type = "session_answer",
                    deviceId = devId,
                    pcEcdhPubB64 = pcPubB64,
                    saltB64 = Convert.ToBase64String(salt),
                    screenWidth = vScreen.Width > 0 ? vScreen.Width : 1920,
                    screenHeight = vScreen.Height > 0 ? vScreen.Height : 1080
                }).ConfigureAwait(false);
                PacketLogged?.Invoke("REMOTE", $"Authenticated E2E remote session restored for {devName}");
                break;
            }
            case "peer_status":
            {
                bool online = root.TryGetProperty("online", out var onEl) && onEl.GetBoolean();
                if (!online)
                {
                    ClearActiveSession();
                    RelayStatusChanged?.Invoke("Relay online · Waiting for phone", true);
                }
                break;
            }
            case "error":
            {
                string err = root.TryGetProperty("error", out var eEl) ? (eEl.GetString() ?? "Relay error") : "Relay error";
                PacketLogged?.Invoke("REMOTE", $"Relay: {err}");
                break;
            }
        }
    }

    private void BindRemoteSessionKeys(byte[] aesKey16, byte[] salt4, string phoneLabel)
    {
        _e2eKey = aesKey16;
        _e2eSalt = salt4;
        _replay = new ReplayWindow();
        _txSeq = 1;
        _connectedPhoneLabel = phoneLabel;
        _tlsServer.AttachExternalTransport(SendEncryptedFrameOverRelayAsync);
        RelayStatusChanged?.Invoke($"Connected · Remote ({phoneLabel})", true);
    }

    private void ClearActiveSession()
    {
        _e2eKey = null;
        _e2eSalt = null;
        _connectedPhoneLabel = "";
        _tlsServer.AttachExternalTransport(null);
    }

    private async Task HandleBinaryFrameAsync(byte[] wire)
    {
        byte[]? key = _e2eKey;
        byte[]? salt = _e2eSalt;
        if (key is null || salt is null) return;

        PacketHeader header;
        byte[] plaintext;
        try
        {
            (header, plaintext) = WireCodec.OpenFrame(key, salt, WireCodec.DirPhoneToPc, wire);
        }
        catch
        {
            return;
        }

        if (!_replay.Accept(header.Seq)) return;
        await _tlsServer.HandleDecryptedPacketAsync(header, plaintext, SendEncryptedFrameOverRelayAsync).ConfigureAwait(false);
    }

    private async Task<uint> SendEncryptedFrameOverRelayAsync(MessageType type, uint tsUs, byte[] plain)
    {
        byte[]? key = _e2eKey;
        byte[]? salt = _e2eSalt;
        var ws = _ws;
        if (key is null || salt is null || ws is null || ws.State != WebSocketState.Open)
            return 0;

        uint seq = Interlocked.Increment(ref _txSeq);
        byte[] sealedWire = SealRelayPacket(key, salt, type, seq, tsUs, plain);
        if (sealedWire.Length > 65535) return 0;

        await _wsSendLock.WaitAsync(_rootCts.Token).ConfigureAwait(false);
        try
        {
            if (ws.State != WebSocketState.Open) return 0;
            await ws.SendAsync(new ArraySegment<byte>(sealedWire), WebSocketMessageType.Binary, true, _rootCts.Token).ConfigureAwait(false);
            return seq;
        }
        finally
        {
            _wsSendLock.Release();
        }
    }

    private Task SendJsonControlAsync(object obj)
    {
        var ws = _ws;
        if (ws is null || ws.State != WebSocketState.Open) return Task.CompletedTask;
        return SendJsonOnSocketAsync(ws, obj, _rootCts.Token);
    }

    private async Task SendJsonOnSocketAsync(ClientWebSocket ws, object obj, CancellationToken ct)
    {
        byte[] bytes = JsonSerializer.SerializeToUtf8Bytes(obj);
        await _wsSendLock.WaitAsync(ct).ConfigureAwait(false);
        try
        {
            if (ws.State == WebSocketState.Open)
            {
                await ws.SendAsync(new ArraySegment<byte>(bytes), WebSocketMessageType.Text, true, ct).ConfigureAwait(false);
            }
        }
        finally
        {
            _wsSendLock.Release();
        }
    }

    private static byte[] SealRelayPacket(byte[] aesKey, byte[] salt, MessageType type, uint seq, uint tsUs, byte[] plain)
    {
        var hdr = new PacketHeader(WireCodec.Magic, WireCodec.Version, type, 0x0001, seq, tsUs, (ushort)plain.Length);
        return WireCodec.SealFrame(aesKey, salt, WireCodec.DirPcToPhone, hdr, plain);
    }

    private static byte[] DeriveRelaySessionKey(ECDiffieHellman pcEcdh, string phoneSpkiB64, string fingerprintSha256Hex)
    {
        byte[] phonePubBytes = Convert.FromBase64String(phoneSpkiB64);
        using var phoneEcdh = ECDiffieHellman.Create();
        phoneEcdh.ImportSubjectPublicKeyInfo(phonePubBytes, out _);
        byte[] sharedSecret = pcEcdh.DeriveRawSecretAgreement(phoneEcdh.PublicKey);

        byte[] context = Encoding.UTF8.GetBytes("linkly-e2e-v1" + fingerprintSha256Hex.ToLowerInvariant());
        byte[] material = new byte[sharedSecret.Length + context.Length];
        Buffer.BlockCopy(sharedSecret, 0, material, 0, sharedSecret.Length);
        Buffer.BlockCopy(context, 0, material, sharedSecret.Length, context.Length);
        byte[] hash = SHA256.HashData(material);
        byte[] aes16 = new byte[16];
        Buffer.BlockCopy(hash, 0, aes16, 0, 16);
        return aes16;
    }

    private void SaveProtectedStateLocked()
    {
        try
        {
            byte[] json = JsonSerializer.SerializeToUtf8Bytes(_persisted);
            byte[] protectedBytes = ProtectedData.Protect(json, null, DataProtectionScope.CurrentUser);
            File.WriteAllBytes(_statePath, protectedBytes);
        }
        catch
        {
        }
    }

    private void LoadProtectedState()
    {
        try
        {
            if (!File.Exists(_statePath)) return;
            byte[] protectedBytes = File.ReadAllBytes(_statePath);
            byte[] json = ProtectedData.Unprotect(protectedBytes, null, DataProtectionScope.CurrentUser);
            var loaded = JsonSerializer.Deserialize<PersistedRemoteState>(json);
            if (loaded is not null)
            {
                _persisted = loaded;
            }
        }
        catch
        {
            _persisted = new PersistedRemoteState();
        }
    }

    public void Dispose()
    {
        _rootCts.Cancel();
        StopLoop();
        ClearActiveSession();
        lock (_pendingLock)
        {
            _pendingApprovals.Clear();
        }
        _wsSendLock.Dispose();
        _rootCts.Dispose();
    }
}
