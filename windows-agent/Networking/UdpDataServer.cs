using System;
using System.Net.Sockets;
using System.Threading;
using System.Threading.Tasks;
using LinklyAgent.Input;
using LinklyAgent.Protocol;

namespace LinklyAgent.Networking;

public sealed class UdpDataServer : IDisposable
{
    private readonly UdpClient _udp;
    private readonly InputDispatcher _input;
    private readonly CancellationTokenSource _cts = new();
    private SessionMaterial? _session;
    private ReplayWindow _replay = new();
    private uint _txSeq = 1;

    public event Action<string>? PacketActivity;
    public event Action<string, string>? PacketLogged;

    public UdpDataServer(int port, InputDispatcher input)
    {
        _udp = new UdpClient(port);
        _input = input;
    }

    public void BindSession(SessionMaterial session)
    {
        _session = session;
        _replay = new ReplayWindow();
        _txSeq = 1;
        PacketActivity?.Invoke($"Session key bound for {session.ClientEndpoint}");
    }

    public void Start() => _ = ReceiveLoopAsync(_cts.Token);

    private async Task ReceiveLoopAsync(CancellationToken ct)
    {
        while (!ct.IsCancellationRequested)
        {
            try
            {
                var result = await _udp.ReceiveAsync(ct).ConfigureAwait(false);
                var session = _session;
                if (session is null) continue;

                var (header, payload) = WireCodec.OpenFrame(
                    session.AesKey16,
                    session.Salt4,
                    WireCodec.DirPhoneToPc,
                    result.Buffer);

                if (!_replay.Accept(header.Seq)) continue;

                if (header.Type == MessageType.Ping)
                {
                    var pongHeader = new PacketHeader(
                        WireCodec.Magic,
                        WireCodec.Version,
                        MessageType.Pong,
                        0x0001,
                        _txSeq++,
                        header.TimestampUs,
                        0);
                    byte[] pong = WireCodec.SealFrame(
                        session.AesKey16,
                        session.Salt4,
                        WireCodec.DirPcToPhone,
                        pongHeader,
                        Array.Empty<byte>());
                    await _udp.SendAsync(pong, result.RemoteEndPoint, ct).ConfigureAwait(false);
                }
                else
                {
                    _input.DispatchPacket(header.Type, payload);
                    string cat = header.Type switch
                    {
                        MessageType.Input => "PEN",
                        MessageType.Mouse => "MOUSE",
                        MessageType.Key => "KEY",
                        MessageType.Text => "TEXT",
                        _ => "CTRL"
                    };
                    PacketLogged?.Invoke(cat, $"UDP {header.Type} ({payload.Length}B)");
                }
            }
            catch (OperationCanceledException)
            {
                break;
            }
            catch
            {
                // Ignore malformed or unauthenticated datagrams
            }
        }
    }

    public void Dispose()
    {
        _cts.Cancel();
        _input.ReleaseAll();
        _udp.Dispose();
        _cts.Dispose();
    }
}
