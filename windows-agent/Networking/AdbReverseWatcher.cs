using System;
using System.Diagnostics;
using System.Threading;
using System.Threading.Tasks;

namespace LinklyAgent.Networking;

public sealed class AdbReverseWatcher : IDisposable
{
    private readonly int _port;
    private readonly CancellationTokenSource _cts = new();

    public string LatestStatus { get; private set; } = "USB: Checking adb...";
    public event Action<string>? StatusChanged;

    public AdbReverseWatcher(int port = TlsPairingServer.ControlPort)
    {
        _port = port;
    }

    public void Start() => _ = PollLoopAsync(_cts.Token);

    private async Task PollLoopAsync(CancellationToken ct)
    {
        while (!ct.IsCancellationRequested)
        {
            try
            {
                var devices = await RunAdbAsync("devices", ct).ConfigureAwait(false);
                if (devices.Contains("\tdevice", StringComparison.Ordinal))
                {
                    await RunAdbAsync($"reverse tcp:{_port} tcp:{_port}", ct).ConfigureAwait(false);
                    UpdateStatus($"USB Connected · adb reverse tcp:{_port}");
                }
                else
                {
                    UpdateStatus("USB: Waiting for Android device (enable USB debugging)");
                }
            }
            catch
            {
                UpdateStatus("USB: adb.exe not in PATH (Wi-Fi QR pairing active)");
            }

            try
            {
                await Task.Delay(TimeSpan.FromSeconds(3), ct).ConfigureAwait(false);
            }
            catch (OperationCanceledException)
            {
                break;
            }
        }
    }

    private void UpdateStatus(string next)
    {
        if (LatestStatus == next) return;
        LatestStatus = next;
        StatusChanged?.Invoke(next);
    }

    private static async Task<string> RunAdbAsync(string args, CancellationToken ct)
    {
        using var proc = new Process
        {
            StartInfo = new ProcessStartInfo("adb", args)
            {
                RedirectStandardOutput = true,
                RedirectStandardError = true,
                UseShellExecute = false,
                CreateNoWindow = true
            }
        };
        proc.Start();
        string output = await proc.StandardOutput.ReadToEndAsync(ct).ConfigureAwait(false);
        await proc.WaitForExitAsync(ct).ConfigureAwait(false);
        return output;
    }

    public void Dispose()
    {
        _cts.Cancel();
        _cts.Dispose();
    }
}
