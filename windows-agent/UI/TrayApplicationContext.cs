using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Runtime.InteropServices;
using System.Threading;
using System.Windows.Forms;
using LinklyAgent.Input;
using LinklyAgent.Media;
using LinklyAgent.Networking;
using LinklyAgent.Protocol;

namespace LinklyAgent.UI;

public sealed class TrayApplicationContext : ApplicationContext
{
    private readonly NotifyIcon _trayIcon;
    private readonly InputDispatcher _input;
    private readonly TlsPairingServer _tlsServer;
    private readonly RemoteRelayClient _remoteRelay;
    private readonly UdpDataServer _udpServer;
    private readonly AdbReverseWatcher _adbWatcher;
    private readonly MainDashboardForm _dashboardForm;
    private readonly ToolStripMenuItem _statusItem;
    private readonly ToolStripMenuItem _usbItem;
    private readonly EventWaitHandle _showEvent;
    private readonly ManualResetEventSlim _exitWait = new(false);
    private readonly Thread _reopenWatcherThread;
    private WebcamReceiverForm? _webcamForm;
    private (MediaFrameHeader Header, byte[] Jpeg)? _lastWebcamFrame;

    public TrayApplicationContext(EventWaitHandle showEvent)
    {
        _showEvent = showEvent;
        _input = new InputDispatcher();
        _tlsServer = new TlsPairingServer(_input);
        _remoteRelay = new RemoteRelayClient(_tlsServer);
        _udpServer = new UdpDataServer(TlsPairingServer.UdpDataPort, _input);
        _adbWatcher = new AdbReverseWatcher(TlsPairingServer.ControlPort);

        _dashboardForm = new MainDashboardForm(_tlsServer, _remoteRelay, _input, _adbWatcher.LatestStatus, ShowWebcamWindow);

        _statusItem = new ToolStripMenuItem($"Listening on {_tlsServer.SelectedLanIp}:{TlsPairingServer.ControlPort}") { Enabled = false };
        _usbItem = new ToolStripMenuItem(_adbWatcher.LatestStatus) { Enabled = false };

        var menu = new ContextMenuStrip();
        menu.Items.Add(_statusItem);
        menu.Items.Add(_usbItem);
        menu.Items.Add(new ToolStripSeparator());
        menu.Items.Add("Open Linkly Dashboard...", null, (_, _) => _dashboardForm.ShowAndFocus());
        menu.Items.Add("Open Received Files Folder", null, (_, _) => _dashboardForm.OpenReceivedFolder());
        menu.Items.Add("Open Virtual Webcam Preview...", null, (_, _) => ShowWebcamWindow());
        menu.Items.Add("Copy Pairing URI", null, (_, _) => Clipboard.SetText(_tlsServer.BuildPairingUri()));
        menu.Items.Add("Release All Held Input", null, (_, _) => _input.ReleaseAll());
        menu.Items.Add(new ToolStripSeparator());
        menu.Items.Add("Exit Linkly Agent", null, (_, _) => ExitThread());

        _trayIcon = new NotifyIcon
        {
            Icon = CreateLinklyTrayIcon(),
            Text = "Linkly Windows PC Agent",
            ContextMenuStrip = menu,
            Visible = true
        };
        _trayIcon.DoubleClick += (_, _) => _dashboardForm.ShowAndFocus();

        _tlsServer.SessionEstablished += session => _udpServer.BindSession(session);
        _tlsServer.StatusChanged += status =>
        {
            if (!_dashboardForm.IsDisposed && _dashboardForm.IsHandleCreated)
            {
                _dashboardForm.BeginInvoke(() => _statusItem.Text = status);
            }
        };
        _tlsServer.ConnectionChanged += (client, transport) => _dashboardForm.UpdateConnection(client, transport);
        _tlsServer.PhoneBatteryUpdated += (pct, charging) => _dashboardForm.UpdatePhoneBattery(pct, charging);
        _tlsServer.FileTransferUpdated += status => _dashboardForm.UpdateFileTransfer(status);
        _tlsServer.PacketLogged += (cat, detail) => _dashboardForm.RecordPacketEvent(cat, detail);
        _udpServer.PacketLogged += (cat, detail) => _dashboardForm.RecordPacketEvent(cat, detail);
        _remoteRelay.RelayStatusChanged += (st, online) => _dashboardForm.UpdateRelayStatus(st, online);
        _remoteRelay.PairingCodeUpdated += (code, exp) => _dashboardForm.UpdateRemotePairingCode(code, exp);
        _remoteRelay.ApprovalRequested += req => _dashboardForm.PromptRemoteApproval(req);
        _remoteRelay.DevicesUpdated += devs => _dashboardForm.RefreshTrustedDevices(devs);
        _remoteRelay.PacketLogged += (cat, detail) => _dashboardForm.RecordPacketEvent(cat, detail);
        _input.Pen.BackendChanged += backend => _dashboardForm.UpdatePenBackend(backend);

        _tlsServer.WebcamFrameReceived += (header, jpeg) =>
        {
            _lastWebcamFrame = (header, jpeg);
            _dashboardForm.NotifyWebcamFrame(header);
            if (_webcamForm is not null && !_webcamForm.IsDisposed)
            {
                _webcamForm.UpdateFrame(header, jpeg);
            }
        };

        _adbWatcher.StatusChanged += usb =>
        {
            if (!_dashboardForm.IsDisposed && _dashboardForm.IsHandleCreated)
            {
                _dashboardForm.BeginInvoke(() => _usbItem.Text = usb);
            }
            _dashboardForm.UpdateUsbStatus(usb);
        };

        _reopenWatcherThread = new Thread(WatchReopenSignal) { IsBackground = true, Name = "LinklyReopenWatcher" };
        _reopenWatcherThread.Start();

        _tlsServer.Start();
        _udpServer.Start();
        _adbWatcher.Start();
        _remoteRelay.Start();

        _dashboardForm.ShowAndFocus();
    }

    private void WatchReopenSignal()
    {
        var handles = new WaitHandle[] { _showEvent, _exitWait.WaitHandle };
        while (WaitHandle.WaitAny(handles) == 0)
        {
            if (!_dashboardForm.IsDisposed)
            {
                _dashboardForm.ShowAndFocus();
            }
        }
    }

    private void ShowWebcamWindow()
    {
        if (_dashboardForm.InvokeRequired)
        {
            _dashboardForm.BeginInvoke(ShowWebcamWindow);
            return;
        }
        if (_webcamForm is null || _webcamForm.IsDisposed)
        {
            _webcamForm = new WebcamReceiverForm();
        }
        _webcamForm.Show();
        _webcamForm.Activate();
        if (_lastWebcamFrame is { } latest)
        {
            _webcamForm.UpdateFrame(latest.Header, latest.Jpeg);
        }
    }

    [DllImport("user32.dll", SetLastError = true)]
    private static extern bool DestroyIcon(IntPtr hIcon);

    private static Icon CreateLinklyTrayIcon()
    {
        using var bmp = new Bitmap(32, 32);
        using var g = Graphics.FromImage(bmp);
        g.SmoothingMode = SmoothingMode.AntiAlias;
        using var bg = new SolidBrush(Color.FromArgb(37, 99, 235));
        g.FillEllipse(bg, 2, 2, 28, 28);
        using var fg = new SolidBrush(Color.White);
        g.FillRectangle(fg, 10, 8, 4, 16);
        g.FillRectangle(fg, 10, 20, 13, 4);
        IntPtr hIcon = bmp.GetHicon();
        try
        {
            using var temp = Icon.FromHandle(hIcon);
            return (Icon)temp.Clone();
        }
        finally
        {
            DestroyIcon(hIcon);
        }
    }

    protected override void ExitThreadCore()
    {
        _exitWait.Set();
        _trayIcon.Visible = false;
        _trayIcon.ContextMenuStrip?.Dispose();
        _trayIcon.Icon?.Dispose();
        _trayIcon.Dispose();
        _dashboardForm.AllowExit = true;
        _dashboardForm.Close();
        _webcamForm?.Close();
        _webcamForm?.Dispose();
        _remoteRelay.Dispose();
        _adbWatcher.Dispose();
        _udpServer.Dispose();
        _tlsServer.Dispose();
        _input.Dispose();
        _exitWait.Dispose();
        base.ExitThreadCore();
    }
}
