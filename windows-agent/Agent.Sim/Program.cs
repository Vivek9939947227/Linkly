using System;
using System.Diagnostics;
using System.IO;
using System.Net.Security;
using System.Net.Sockets;
using System.Security.Authentication;
using System.Text.Json;
using System.Threading.Tasks;
using LinklyAgent.Protocol;

namespace LinklyAgent.Sim;

internal static class Program
{
    private static async Task<int> Main(string[] args)
    {
        string host = args.Length > 0 ? args[0] : "127.0.0.1";
        int port = args.Length > 1 && int.TryParse(args[1], out int p) ? p : 48200;

        Console.WriteLine($"[Agent.Sim] Connecting TLS 1.2+ to {host}:{port}...");
        using var tcp = new TcpClient { NoDelay = true };
        await tcp.ConnectAsync(host, port);

        await using var ssl = new SslStream(tcp.GetStream(), false, (_, _, _, _) => true);
        await ssl.AuthenticateAsClientAsync(new SslClientAuthenticationOptions
        {
            TargetHost = host,
            EnabledSslProtocols = SslProtocols.Tls12 | SslProtocols.Tls13
        });

        using var reader = new StreamReader(ssl);
        string? line = await reader.ReadLineAsync();
        if (string.IsNullOrWhiteSpace(line))
        {
            Console.Error.WriteLine("[Agent.Sim] No session handshake received.");
            return 1;
        }

        using var doc = JsonDocument.Parse(line);
        byte[] key = Convert.FromBase64String(doc.RootElement.GetProperty("aesKeyB64").GetString()!);
        byte[] salt = Convert.FromBase64String(doc.RootElement.GetProperty("saltB64").GetString()!);
        int udpPort = doc.RootElement.GetProperty("udpPort").GetInt32();
        Console.WriteLine($"[Agent.Sim] Paired via {ssl.SslProtocol}; streaming encrypted UDP to {host}:{udpPort}...");

        using var udp = new UdpClient();
        uint seq = 1;
        var sw = Stopwatch.StartNew();

        // 1. PING -> PONG latency check
        uint pingTs = (uint)(sw.Elapsed.TotalMicroseconds);
        await SendUdpAsync(udp, host, udpPort, key, salt, MessageType.Ping, seq++, pingTs, Array.Empty<byte>());

        // 2. Synthetic mouse sweep
        for (int i = 0; i < 12; i++)
        {
            byte[] mouse = WireCodec.EncodeMouse(6, -3, 0, 0, 0);
            await SendUdpAsync(udp, host, udpPort, key, salt, MessageType.Mouse, seq++, (uint)sw.Elapsed.TotalMicroseconds, mouse);
            await Task.Delay(8);
        }

        // 3. Synthetic pen stroke (down -> move -> up)
        for (int i = 0; i <= 10; i++)
        {
            byte action = i == 0 ? (byte)1 : i == 10 ? (byte)3 : (byte)2;
            byte[] pen = WireCodec.EncodeSinglePenInput((ulong)sw.Elapsed.TotalMicroseconds, 0.25f + i * 0.04f, 0.45f, 38000, 900, -400, action);
            await SendUdpAsync(udp, host, udpPort, key, salt, MessageType.Input, seq++, (uint)sw.Elapsed.TotalMicroseconds, pen);
            await Task.Delay(8);
        }

        // 4. Synthetic UTF-8 text + RELEASE_ALL safety frame
        byte[] text = WireCodec.EncodeText(0, "Linkly Phase 2 OK");
        await SendUdpAsync(udp, host, udpPort, key, salt, MessageType.Text, seq++, (uint)sw.Elapsed.TotalMicroseconds, text);
        await SendUdpAsync(udp, host, udpPort, key, salt, MessageType.ReleaseAll, seq++, (uint)sw.Elapsed.TotalMicroseconds, Array.Empty<byte>());

        Console.WriteLine($"[Agent.Sim] Completed {seq - 1} AES-128-GCM frames cleanly.");
        return 0;
    }

    private static async Task SendUdpAsync(
        UdpClient udp,
        string host,
        int port,
        byte[] key,
        byte[] salt,
        MessageType type,
        uint seq,
        uint tsUs,
        byte[] payload)
    {
        var hdr = new PacketHeader(WireCodec.Magic, WireCodec.Version, type, 0x0001, seq, tsUs, (ushort)payload.Length);
        byte[] wire = WireCodec.SealFrame(key, salt, WireCodec.DirPhoneToPc, hdr, payload);
        await udp.SendAsync(wire, host, port);
    }
}
