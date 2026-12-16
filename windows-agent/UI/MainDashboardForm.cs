using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Linq;
using System.Threading.Tasks;
using System.Windows.Forms;
using LinklyAgent.Input;
using LinklyAgent.Media;
using LinklyAgent.Networking;
using LinklyAgent.Protocol;
using QRCoder;

namespace LinklyAgent.UI;

public sealed class MainDashboardForm : Form
{
    private readonly TlsPairingServer _tlsServer;
    private readonly RemoteRelayClient _remoteRelay;
    private readonly InputDispatcher _input;
    private readonly Action _openWebcamAction;

    private readonly Button _lanTabBtn;
    private readonly Button _remoteTabBtn;
    private readonly Panel _lanPanel;
    private readonly Panel _remotePanel;
    private readonly ComboBox _ipCombo;
    private readonly PictureBox _qrBox;
    private readonly Label _uriLabel;
    private readonly TextBox _relayUrlBox;
    private readonly Button _connectRelayBtn;
    private readonly Label _remoteStatusLabel;
    private readonly Label _remoteCodeLabel;
    private readonly Label _remoteCountdownLabel;
    private readonly Button _refreshCodeBtn;
    private readonly PictureBox _remoteQrBox;
    private readonly ListBox _trustedDevicesList;
    private readonly Button _revokeDeviceBtn;
    private readonly System.Windows.Forms.Timer _countdownTimer;
    private readonly Label _connValueLabel;
    private readonly Label _transportValueLabel;
    private readonly Label _usbValueLabel;
    private readonly Label _packetsValueLabel;
    private readonly Label _webcamBadgeLabel;
    private readonly Label _penBackendLabel;
    private readonly Label _fileStatusLabel;
    private readonly ProgressBar _fileProgressBar;
    private readonly ComboBox _fileFilterCombo;
    private readonly ListBox _transferListBox;
    private readonly Button _pauseResumeBtn;
    private readonly Button _cancelTransferBtn;
    private readonly Button _retryTransferBtn;
    private readonly TextBox _quickTextBox;
    private readonly Button _sendTextBtn;
    private readonly Label _textAckStatusLabel;
    private readonly Button _penModeBtn;
    private readonly ListBox _logList;

    private readonly List<FileTransferStatus> _transfers = new();
    private readonly Stopwatch _webcamWatch = Stopwatch.StartNew();
    private readonly Stopwatch _logThrottleWatch = Stopwatch.StartNew();
    private readonly Dictionary<string, long> _lastLogMsByCat = new(StringComparer.Ordinal);
    private int _webcamWindowFrames;
    private double _webcamFps;
    private long _packetCount;
    private string _currentUri = "";
    private string _currentRemoteUri = "";
    private uint? _selectedTransferId;

    public bool AllowExit { get; set; }

    public MainDashboardForm(
        TlsPairingServer tlsServer,
        RemoteRelayClient remoteRelay,
        InputDispatcher input,
        string initialUsb,
        Action openWebcamAction)
    {
        _tlsServer = tlsServer;
        _remoteRelay = remoteRelay;
        _input = input;
        _openWebcamAction = openWebcamAction;

        Text = $"Linkly Windows PC Agent — {tlsServer.PcName}";
        Size = new Size(980, 770);
        MinimumSize = new Size(880, 680);
        StartPosition = FormStartPosition.CenterScreen;
        BackColor = Color.FromArgb(11, 15, 25);
        ForeColor = Color.FromArgb(241, 245, 249);
        DoubleBuffered = true;
        AllowDrop = true;
        DragEnter += OnFormDragEnter;
        DragDrop += OnFormDragDrop;

        _tlsServer.OverwritePromptRequested += prompt => HandleOverwritePrompt(prompt);

        var leftPanel = new Panel
        {
            Location = new Point(16, 16),
            Size = new Size(340, 696),
            BackColor = Color.FromArgb(17, 24, 39),
            Anchor = AnchorStyles.Top | AnchorStyles.Bottom | AnchorStyles.Left
        };

        var title = new Label
        {
            Text = "Linkly PC Agent",
            Font = new Font("Segoe UI", 16f, FontStyle.Bold),
            ForeColor = Color.White,
            AutoSize = true,
            Location = new Point(18, 12)
        };

        var subTitle = new Label
        {
            Text = "Scan QR with Linkly Android · Drop files to send",
            Font = new Font("Segoe UI", 8.5f),
            ForeColor = Color.FromArgb(148, 163, 184),
            AutoSize = true,
            Location = new Point(20, 42)
        };

        _lanTabBtn = MakeButton("LAN / USB QR", new Point(18, 68), new Size(148, 28), Color.FromArgb(37, 99, 235));
        _lanTabBtn.Click += (_, _) => SwitchPairingTab(showRemote: false);

        _remoteTabBtn = MakeButton("Worldwide Remote", new Point(174, 68), new Size(148, 28), Color.FromArgb(30, 41, 59));
        _remoteTabBtn.Click += (_, _) => SwitchPairingTab(showRemote: true);

        _lanPanel = new Panel
        {
            Location = new Point(0, 102),
            Size = new Size(340, 588),
            BackColor = Color.Transparent
        };

        var ipHeader = new Label
        {
            Text = "Network Adapter IP (WSL / Virtual filtered out)",
            Font = new Font("Segoe UI", 8.5f, FontStyle.Bold),
            ForeColor = Color.FromArgb(147, 197, 253),
            AutoSize = true,
            Location = new Point(18, 6)
        };

        _ipCombo = new ComboBox
        {
            Location = new Point(18, 28),
            Size = new Size(236, 26),
            DropDownStyle = ComboBoxStyle.DropDownList,
            BackColor = Color.FromArgb(30, 41, 59),
            ForeColor = Color.White,
            FlatStyle = FlatStyle.Flat
        };
        _ipCombo.SelectedIndexChanged += (_, _) => OnSelectedAdapterChanged();

        var refreshIpBtn = MakeButton("Refresh", new Point(260, 27), new Size(62, 26), Color.FromArgb(51, 65, 85));
        refreshIpBtn.Click += (_, _) => LoadAdapters();

        _qrBox = new PictureBox
        {
            Location = new Point(50, 68),
            Size = new Size(240, 240),
            SizeMode = PictureBoxSizeMode.Zoom,
            BackColor = Color.White,
            Padding = new Padding(8)
        };

        _uriLabel = new Label
        {
            Location = new Point(18, 318),
            Size = new Size(304, 62),
            Font = new Font("Consolas", 8f),
            ForeColor = Color.FromArgb(148, 163, 184)
        };

        var copyBtn = MakeButton("Copy Pairing URI", new Point(18, 388), new Size(304, 34), Color.FromArgb(37, 99, 235));
        copyBtn.Click += (_, _) =>
        {
            if (!string.IsNullOrEmpty(_currentUri))
            {
                Clipboard.SetText(_currentUri);
                copyBtn.Text = "Copied linkly://pair URI";
                AppendLog("TLS", "Copied pairing URI to clipboard");
            }
        };

        var pinLabel = new Label
        {
            Text = $"TLS SHA-256 Pin:\n{tlsServer.FingerprintSha256Hex[..32]}\n{tlsServer.FingerprintSha256Hex[32..]}",
            Location = new Point(18, 434),
            Size = new Size(304, 54),
            Font = new Font("Consolas", 8f),
            ForeColor = Color.FromArgb(100, 116, 139)
        };

        _lanPanel.Controls.AddRange(new Control[]
        {
            ipHeader, _ipCombo, refreshIpBtn, _qrBox, _uriLabel, copyBtn, pinLabel
        });

        _remotePanel = new Panel
        {
            Location = new Point(0, 102),
            Size = new Size(340, 588),
            BackColor = Color.Transparent,
            Visible = false
        };

        var relayHeader = new Label
        {
            Text = "Relay Server URL (wss://)",
            Font = new Font("Segoe UI", 8.5f, FontStyle.Bold),
            ForeColor = Color.FromArgb(147, 197, 253),
            AutoSize = true,
            Location = new Point(18, 6)
        };

        _relayUrlBox = new TextBox
        {
            Location = new Point(18, 26),
            Size = new Size(218, 26),
            BackColor = Color.FromArgb(7, 11, 20),
            ForeColor = Color.White,
            BorderStyle = BorderStyle.FixedSingle,
            PlaceholderText = "wss://your-relay.onrender.com",
            Text = _remoteRelay.RelayUrl
        };

        _connectRelayBtn = MakeButton("Connect", new Point(242, 25), new Size(80, 27), Color.FromArgb(37, 99, 235));
        _connectRelayBtn.Click += (_, _) => _remoteRelay.ConfigureAndConnect(_relayUrlBox.Text);

        _remoteStatusLabel = new Label
        {
            Text = string.IsNullOrWhiteSpace(_remoteRelay.RelayUrl)
                ? "Relay not configured — deploy relay-server/ & enter wss:// URL"
                : "Connecting to relay...",
            Location = new Point(18, 58),
            Size = new Size(304, 28),
            Font = new Font("Segoe UI", 8f),
            ForeColor = Color.FromArgb(250, 204, 21)
        };

        _remoteCodeLabel = new Label
        {
            Text = "---- ----",
            Location = new Point(18, 88),
            Size = new Size(176, 30),
            Font = new Font("Consolas", 14f, FontStyle.Bold),
            ForeColor = Color.White
        };

        _remoteCountdownLabel = new Label
        {
            Text = "--:--",
            Location = new Point(196, 94),
            Size = new Size(64, 20),
            Font = new Font("Consolas", 9f, FontStyle.Bold),
            ForeColor = Color.FromArgb(148, 163, 184),
            TextAlign = ContentAlignment.MiddleRight
        };

        _refreshCodeBtn = MakeButton("New", new Point(266, 89), new Size(56, 26), Color.FromArgb(51, 65, 85));
        _refreshCodeBtn.Click += (_, _) => _remoteRelay.RefreshPairingCode();

        _remoteQrBox = new PictureBox
        {
            Location = new Point(75, 126),
            Size = new Size(190, 190),
            SizeMode = PictureBoxSizeMode.Zoom,
            BackColor = Color.White,
            Padding = new Padding(8)
        };

        var copyRemoteBtn = MakeButton("Copy Remote Pairing URI", new Point(18, 324), new Size(304, 30), Color.FromArgb(30, 64, 175));
        copyRemoteBtn.Click += (_, _) =>
        {
            if (!string.IsNullOrEmpty(_currentRemoteUri))
            {
                Clipboard.SetText(_currentRemoteUri);
                copyRemoteBtn.Text = "Copied linkly://remote URI";
                AppendLog("REMOTE", "Copied remote pairing URI to clipboard");
            }
        };

        var devicesHeader = new Label
        {
            Text = "Authorized Devices (DPAPI Encrypted)",
            Font = new Font("Segoe UI", 8.5f, FontStyle.Bold),
            ForeColor = Color.FromArgb(148, 163, 184),
            AutoSize = true,
            Location = new Point(18, 364)
        };

        _trustedDevicesList = new ListBox
        {
            Location = new Point(18, 384),
            Size = new Size(304, 146),
            BackColor = Color.FromArgb(7, 11, 20),
            ForeColor = Color.FromArgb(203, 213, 225),
            Font = new Font("Consolas", 8f),
            BorderStyle = BorderStyle.FixedSingle
        };

        _revokeDeviceBtn = MakeButton("Revoke Selected Device", new Point(18, 536), new Size(304, 30), Color.FromArgb(127, 29, 29));
        _revokeDeviceBtn.Click += (_, _) => RevokeSelectedRemoteDevice();

        _remotePanel.Controls.AddRange(new Control[]
        {
            relayHeader, _relayUrlBox, _connectRelayBtn, _remoteStatusLabel,
            _remoteCodeLabel, _remoteCountdownLabel, _refreshCodeBtn, _remoteQrBox,
            copyRemoteBtn, devicesHeader, _trustedDevicesList, _revokeDeviceBtn
        });

        _countdownTimer = new System.Windows.Forms.Timer { Interval = 1000 };
        _countdownTimer.Tick += (_, _) => RefreshCountdownLabel();
        _countdownTimer.Start();

        leftPanel.Controls.AddRange(new Control[]
        {
            title, subTitle, _lanTabBtn, _remoteTabBtn, _lanPanel, _remotePanel
        });

        var statusCard = new Panel
        {
            Location = new Point(372, 16),
            Size = new Size(576, 138),
            BackColor = Color.FromArgb(17, 24, 39),
            Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
        };

        var statusHeader = new Label
        {
            Text = "CONNECTION & STREAM STATUS",
            Font = new Font("Segoe UI", 8.5f, FontStyle.Bold),
            ForeColor = Color.FromArgb(148, 163, 184),
            AutoSize = true,
            Location = new Point(16, 10)
        };

        _connValueLabel = new Label
        {
            Text = "Phone: Waiting for connection...",
            Font = new Font("Segoe UI", 11f, FontStyle.Bold),
            ForeColor = Color.FromArgb(250, 204, 21),
            Location = new Point(16, 32),
            Size = new Size(380, 24)
        };

        _packetsValueLabel = new Label
        {
            Text = "Packets: 0",
            Font = new Font("Consolas", 10f, FontStyle.Bold),
            ForeColor = Color.FromArgb(96, 165, 250),
            Location = new Point(400, 34),
            Size = new Size(160, 22),
            TextAlign = ContentAlignment.MiddleRight
        };

        _transportValueLabel = new Label
        {
            Text = "Transport: Idle (TCP 48200 / UDP 48201)",
            Font = new Font("Segoe UI", 9f),
            ForeColor = Color.FromArgb(203, 213, 225),
            Location = new Point(16, 60),
            Size = new Size(544, 20)
        };

        _usbValueLabel = new Label
        {
            Text = initialUsb,
            Font = new Font("Segoe UI", 8.5f),
            ForeColor = Color.FromArgb(148, 163, 184),
            Location = new Point(16, 82),
            Size = new Size(544, 20)
        };

        _webcamBadgeLabel = new Label
        {
            Text = "Webcam: Idle (open Webcam on Android)",
            Font = new Font("Consolas", 8.5f, FontStyle.Bold),
            ForeColor = Color.FromArgb(148, 163, 184),
            Location = new Point(16, 106),
            Size = new Size(300, 20)
        };

        _penBackendLabel = new Label
        {
            Text = $"Pen: {_input.Pen.ActiveBackendLabel}",
            Font = new Font("Consolas", 8.5f, FontStyle.Bold),
            ForeColor = Color.FromArgb(52, 211, 153),
            Location = new Point(320, 106),
            Size = new Size(240, 20),
            TextAlign = ContentAlignment.MiddleRight
        };

        statusCard.Controls.AddRange(new Control[]
        {
            statusHeader, _connValueLabel, _packetsValueLabel, _transportValueLabel,
            _usbValueLabel, _webcamBadgeLabel, _penBackendLabel
        });

        var actionsCard = new Panel
        {
            Location = new Point(372, 164),
            Size = new Size(576, 336),
            BackColor = Color.FromArgb(17, 24, 39),
            Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
        };

        var actionsHeader = new Label
        {
            Text = "CONFIRMED TEXT, FILE SHARE & CONTROLS",
            Font = new Font("Segoe UI", 8.5f, FontStyle.Bold),
            ForeColor = Color.FromArgb(148, 163, 184),
            AutoSize = true,
            Location = new Point(16, 10)
        };

        _quickTextBox = new TextBox
        {
            Location = new Point(16, 32),
            Size = new Size(388, 26),
            BackColor = Color.FromArgb(7, 11, 20),
            ForeColor = Color.White,
            BorderStyle = BorderStyle.FixedSingle,
            PlaceholderText = "Send confirmed text to phone (clears only on TEXT_ACK)..."
        };
        _quickTextBox.KeyDown += (_, e) =>
        {
            if (e.KeyCode == Keys.Enter)
            {
                e.SuppressKeyPress = true;
                _ = SendConfirmedTextAsync();
            }
        };

        _sendTextBtn = MakeButton("Send Text", new Point(410, 31), new Size(88, 27), Color.FromArgb(37, 99, 235));
        _sendTextBtn.Click += (_, _) => _ = SendConfirmedTextAsync();

        _textAckStatusLabel = new Label
        {
            Text = "ACK Ready",
            Font = new Font("Consolas", 8f),
            ForeColor = Color.FromArgb(148, 163, 184),
            Location = new Point(502, 36),
            Size = new Size(64, 18)
        };

        var sendFileBtn = MakeButton("Send File...", new Point(16, 66), new Size(134, 32), Color.FromArgb(37, 99, 235));
        sendFileBtn.Click += (_, _) => PickAndSendFiles();

        var openFolderBtn = MakeButton("Received Folder", new Point(156, 66), new Size(134, 32), Color.FromArgb(14, 116, 144));
        openFolderBtn.Click += (_, _) => OpenReceivedFolder();

        var webcamBtn = MakeButton("Webcam Preview", new Point(296, 66), new Size(134, 32), Color.FromArgb(16, 185, 129));
        webcamBtn.Click += (_, _) => _openWebcamAction();

        _penModeBtn = MakeButton("Pen: Win Ink", new Point(436, 66), new Size(124, 32), Color.FromArgb(51, 65, 85));
        _penModeBtn.Click += (_, _) => TogglePenMode();

        _fileStatusLabel = new Label
        {
            Text = "File Share: Ready (SHA-256 verified · Downloads\\Linkly Received)",
            Font = new Font("Consolas", 8.5f),
            ForeColor = Color.FromArgb(147, 197, 253),
            Location = new Point(16, 104),
            Size = new Size(544, 18)
        };

        _fileProgressBar = new ProgressBar
        {
            Location = new Point(16, 126),
            Size = new Size(544, 12),
            Minimum = 0,
            Maximum = 100,
            Value = 0,
            Style = ProgressBarStyle.Continuous
        };

        _fileFilterCombo = new ComboBox
        {
            Location = new Point(16, 146),
            Size = new Size(120, 24),
            DropDownStyle = ComboBoxStyle.DropDownList,
            BackColor = Color.FromArgb(30, 41, 59),
            ForeColor = Color.White,
            FlatStyle = FlatStyle.Flat
        };
        _fileFilterCombo.Items.AddRange(new object[] { "All", "Received", "Sent", "History" });
        _fileFilterCombo.SelectedIndex = 0;
        _fileFilterCombo.SelectedIndexChanged += (_, _) => RefreshTransferList();

        _pauseResumeBtn = MakeButton("Pause", new Point(144, 145), new Size(92, 26), Color.FromArgb(51, 65, 85));
        _pauseResumeBtn.Click += (_, _) => ToggleSelectedTransferPause();

        _cancelTransferBtn = MakeButton("Cancel", new Point(242, 145), new Size(88, 26), Color.FromArgb(127, 29, 29));
        _cancelTransferBtn.Click += (_, _) => CancelSelectedTransfer();

        _retryTransferBtn = MakeButton("Retry", new Point(336, 145), new Size(84, 26), Color.FromArgb(30, 64, 175));
        _retryTransferBtn.Click += (_, _) => RetrySelectedTransfer();

        var releaseBtn = MakeButton("Release All Input", new Point(426, 145), new Size(134, 26), Color.FromArgb(127, 29, 29));
        releaseBtn.Click += (_, _) =>
        {
            _input.ReleaseAll();
            AppendLog("CTRL", "Released all held pen/mouse/keyboard states");
        };

        _transferListBox = new ListBox
        {
            Location = new Point(16, 178),
            Size = new Size(544, 146),
            BackColor = Color.FromArgb(7, 11, 20),
            ForeColor = Color.FromArgb(203, 213, 225),
            Font = new Font("Consolas", 8.5f),
            BorderStyle = BorderStyle.FixedSingle
        };
        _transferListBox.SelectedIndexChanged += (_, _) => OnTransferSelectionChanged();

        actionsCard.Controls.AddRange(new Control[]
        {
            actionsHeader, _quickTextBox, _sendTextBtn, _textAckStatusLabel,
            sendFileBtn, openFolderBtn, webcamBtn, _penModeBtn,
            _fileStatusLabel, _fileProgressBar, _fileFilterCombo,
            _pauseResumeBtn, _cancelTransferBtn, _retryTransferBtn, releaseBtn, _transferListBox
        });

        var logCard = new Panel
        {
            Location = new Point(372, 510),
            Size = new Size(576, 202),
            BackColor = Color.FromArgb(17, 24, 39),
            Anchor = AnchorStyles.Top | AnchorStyles.Bottom | AnchorStyles.Left | AnchorStyles.Right
        };

        var logHeader = new Label
        {
            Text = "LIVE EVENT LOG (PEN · FILE · WEBCAM · INPUT)",
            Font = new Font("Segoe UI", 8.5f, FontStyle.Bold),
            ForeColor = Color.FromArgb(148, 163, 184),
            AutoSize = true,
            Location = new Point(16, 10)
        };

        var clearLogBtn = MakeButton("Clear", new Point(500, 6), new Size(60, 22), Color.FromArgb(51, 65, 85));
        clearLogBtn.Font = new Font("Segoe UI", 8f, FontStyle.Bold);
        clearLogBtn.Click += (_, _) => _logList.Items.Clear();

        _logList = new ListBox
        {
            Location = new Point(16, 34),
            Size = new Size(544, 156),
            BackColor = Color.FromArgb(7, 11, 20),
            ForeColor = Color.FromArgb(203, 213, 225),
            Font = new Font("Consolas", 8.5f),
            BorderStyle = BorderStyle.FixedSingle,
            Anchor = AnchorStyles.Top | AnchorStyles.Bottom | AnchorStyles.Left | AnchorStyles.Right
        };

        logCard.Controls.AddRange(new Control[] { logHeader, clearLogBtn, _logList });

        Controls.AddRange(new Control[] { leftPanel, statusCard, actionsCard, logCard });

        _transfers.AddRange(_tlsServer.TransferHistory);
        RefreshTransferList();
        RefreshTrustedDevices(_remoteRelay.TrustedDevices);
        LoadAdapters();
        UpdatePenBackend(_input.Pen.ActiveBackendLabel);
        AppendLog("TLS", $"Agent ready · Active Pen backend: {_input.Pen.ActiveBackendLabel}");
    }

    private void SwitchPairingTab(bool showRemote)
    {
        _lanPanel.Visible = !showRemote;
        _remotePanel.Visible = showRemote;
        _lanTabBtn.BackColor = showRemote ? Color.FromArgb(30, 41, 59) : Color.FromArgb(37, 99, 235);
        _remoteTabBtn.BackColor = showRemote ? Color.FromArgb(37, 99, 235) : Color.FromArgb(30, 41, 59);
    }

    public void UpdateRelayStatus(string status, bool connectedToRelay)
    {
        if (IsDisposed) return;
        if (InvokeRequired)
        {
            if (!IsHandleCreated) return;
            BeginInvoke(() => UpdateRelayStatus(status, connectedToRelay));
            return;
        }
        _remoteStatusLabel.ForeColor = connectedToRelay ? Color.FromArgb(52, 211, 153) : Color.FromArgb(250, 204, 21);
        _remoteStatusLabel.Text = status;
        if (status.StartsWith("Connected · Remote", StringComparison.Ordinal))
        {
            _connValueLabel.Text = status;
            _connValueLabel.ForeColor = Color.FromArgb(52, 211, 153);
            _transportValueLabel.Text = "Transport: Worldwide Relay (WSS · E2E AES-128-GCM)";
        }
    }

    public void UpdateRemotePairingCode(string code, long expiresAtMs)
    {
        if (IsDisposed) return;
        if (InvokeRequired)
        {
            if (!IsHandleCreated) return;
            BeginInvoke(() => UpdateRemotePairingCode(code, expiresAtMs));
            return;
        }
        _remoteCodeLabel.Text = code.Length == 8 ? $"{code[..4]} {code[4..]}" : code;
        RefreshCountdownLabel();
        if (!string.IsNullOrEmpty(code) && WireCodec.IsValidRelayWebSocketUrl(_remoteRelay.RelayUrl))
        {
            _currentRemoteUri = WireCodec.BuildRemotePairingUri(
                _remoteRelay.RelayUrl,
                code,
                _tlsServer.FingerprintSha256Hex,
                _tlsServer.PcName);
            using var gen = new QRCodeGenerator();
            using var qrData = gen.CreateQrCode(_currentRemoteUri, QRCodeGenerator.ECCLevel.M);
            using var qrCode = new QRCode(qrData);
            var old = _remoteQrBox.Image;
            _remoteQrBox.Image = qrCode.GetGraphic(6, Color.Black, Color.White, true);
            old?.Dispose();
        }
    }

    public void RefreshTrustedDevices(IReadOnlyList<TrustedRemoteDevice> devices)
    {
        if (IsDisposed) return;
        if (InvokeRequired)
        {
            if (!IsHandleCreated) return;
            BeginInvoke(() => RefreshTrustedDevices(devices));
            return;
        }
        _trustedDevicesList.BeginUpdate();
        _trustedDevicesList.Items.Clear();
        foreach (var d in devices)
        {
            _trustedDevicesList.Items.Add($"{d.DeviceName} [{d.DeviceId[..Math.Min(8, d.DeviceId.Length)]}] · {d.AuthorizedUtc.ToLocalTime():MM-dd HH:mm}");
        }
        _trustedDevicesList.EndUpdate();
    }

    public void PromptRemoteApproval(RemoteApprovalRequest req)
    {
        if (IsDisposed) return;
        if (InvokeRequired)
        {
            if (!IsHandleCreated) return;
            BeginInvoke(() => PromptRemoteApproval(req));
            return;
        }
        using var dialog = new Form
        {
            Text = "Approve Worldwide Remote Device?",
            Size = new Size(440, 215),
            FormBorderStyle = FormBorderStyle.FixedDialog,
            StartPosition = FormStartPosition.CenterParent,
            MaximizeBox = false,
            MinimizeBox = false,
            TopMost = true,
            BackColor = Color.FromArgb(17, 24, 39),
            ForeColor = Color.White
        };
        var msg = new Label
        {
            Text = $"Device: {req.DeviceName}\nRemote IP: {req.RemoteIp}\nCode: {req.Code}\n\nAllow this phone to control this PC remotely?",
            Location = new Point(16, 16),
            Size = new Size(392, 92),
            Font = new Font("Segoe UI", 9.5f)
        };
        bool approved = false;
        var approveBtn = MakeButton("Approve Device", new Point(16, 122), new Size(190, 36), Color.FromArgb(16, 185, 129));
        approveBtn.Click += (_, _) => { approved = true; dialog.Close(); };

        var denyBtn = MakeButton("Deny", new Point(218, 122), new Size(190, 36), Color.FromArgb(185, 28, 28));
        denyBtn.Click += (_, _) => { approved = false; dialog.Close(); };

        dialog.Controls.AddRange(new Control[] { msg, approveBtn, denyBtn });
        dialog.ShowDialog(this);
        _ = _remoteRelay.RespondToApprovalAsync(req.RequestId, approved);
    }

    private void RefreshCountdownLabel()
    {
        long exp = _remoteRelay.CodeExpiresAtMs;
        if (exp <= 0 || string.IsNullOrEmpty(_remoteRelay.CurrentPairingCode))
        {
            _remoteCountdownLabel.Text = "--:--";
            return;
        }
        long remainingSec = Math.Max(0L, (exp - DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()) / 1000L);
        if (remainingSec == 0)
        {
            _remoteCountdownLabel.ForeColor = Color.FromArgb(248, 113, 113);
            _remoteCountdownLabel.Text = "Expired";
        }
        else
        {
            _remoteCountdownLabel.ForeColor = Color.FromArgb(52, 211, 153);
            _remoteCountdownLabel.Text = $"{remainingSec / 60:D2}:{remainingSec % 60:D2}";
        }
    }

    private void RevokeSelectedRemoteDevice()
    {
        var devices = _remoteRelay.TrustedDevices;
        int idx = _trustedDevicesList.SelectedIndex;
        if (idx >= 0 && idx < devices.Count)
        {
            _ = _remoteRelay.RevokeDeviceAsync(devices[idx].DeviceId);
        }
    }

    private async Task SendConfirmedTextAsync()
    {
        string text = _quickTextBox.Text;
        if (string.IsNullOrEmpty(text)) return;

        _sendTextBtn.Enabled = false;
        _textAckStatusLabel.ForeColor = Color.FromArgb(250, 204, 21);
        _textAckStatusLabel.Text = "Pending";

        bool ok = await _tlsServer.SendTextToPhoneAsync(text, 3000);
        if (IsDisposed) return;

        BeginInvoke(() =>
        {
            _sendTextBtn.Enabled = true;
            if (ok)
            {
                _quickTextBox.Text = "";
                _textAckStatusLabel.ForeColor = Color.FromArgb(52, 211, 153);
                _textAckStatusLabel.Text = "TEXT_ACK";
                AppendLog("TEXT", "Confirmed TEXT_ACK from phone");
            }
            else
            {
                _textAckStatusLabel.ForeColor = Color.FromArgb(248, 113, 113);
                _textAckStatusLabel.Text = "Retry";
                AppendLog("TEXT", "TEXT_ACK timeout — draft kept for retry");
            }
        });
    }

    private void HandleOverwritePrompt(FileOverwritePrompt prompt)
    {
        if (IsDisposed) return;
        if (InvokeRequired)
        {
            BeginInvoke(() => HandleOverwritePrompt(prompt));
            return;
        }

        using var dialog = new Form
        {
            Text = "File Already Exists",
            Size = new Size(420, 180),
            FormBorderStyle = FormBorderStyle.FixedDialog,
            StartPosition = FormStartPosition.CenterParent,
            MaximizeBox = false,
            MinimizeBox = false,
            BackColor = Color.FromArgb(17, 24, 39),
            ForeColor = Color.White
        };

        var msg = new Label
        {
            Text = $"\"{prompt.FileName}\" ({FileTransferManager.FormatBytes(prompt.TotalBytes)}) already exists in Downloads\\Linkly Received. How should it be saved?",
            Location = new Point(16, 18),
            Size = new Size(376, 52),
            Font = new Font("Segoe UI", 9.5f)
        };

        FileOverwriteChoice chosen = FileOverwriteChoice.Rename;
        var overwriteBtn = MakeButton("Overwrite", new Point(16, 92), new Size(116, 34), Color.FromArgb(37, 99, 235));
        overwriteBtn.Click += (_, _) => { chosen = FileOverwriteChoice.Overwrite; dialog.DialogResult = DialogResult.OK; dialog.Close(); };

        var renameBtn = MakeButton("Auto-Rename", new Point(142, 92), new Size(124, 34), Color.FromArgb(51, 65, 85));
        renameBtn.Click += (_, _) => { chosen = FileOverwriteChoice.Rename; dialog.DialogResult = DialogResult.OK; dialog.Close(); };

        var skipBtn = MakeButton("Skip", new Point(276, 92), new Size(112, 34), Color.FromArgb(127, 29, 29));
        skipBtn.Click += (_, _) => { chosen = FileOverwriteChoice.Skip; dialog.DialogResult = DialogResult.OK; dialog.Close(); };

        dialog.Controls.AddRange(new Control[] { msg, overwriteBtn, renameBtn, skipBtn });
        dialog.ShowDialog(this);
        _tlsServer.ResolveIncomingOverwrite(prompt.TransferId, chosen);
    }

    private void OnFormDragEnter(object? sender, DragEventArgs e)
    {
        if (e.Data is not null && e.Data.GetDataPresent(DataFormats.FileDrop))
        {
            e.Effect = DragDropEffects.Copy;
        }
    }

    private void OnFormDragDrop(object? sender, DragEventArgs e)
    {
        if (e.Data?.GetData(DataFormats.FileDrop) is string[] files && files.Length > 0)
        {
            QueueFilesToPhone(files);
        }
    }

    private void PickAndSendFiles()
    {
        using var dialog = new OpenFileDialog
        {
            Title = "Select files to send to Linkly Android",
            Multiselect = true,
            Filter = "All files (*.*)|*.*"
        };
        if (dialog.ShowDialog(this) == DialogResult.OK && dialog.FileNames.Length > 0)
        {
            QueueFilesToPhone(dialog.FileNames);
        }
    }

    private void QueueFilesToPhone(string[] filePaths)
    {
        _ = Task.Run(async () =>
        {
            foreach (string path in filePaths)
            {
                if (File.Exists(path))
                {
                    await _tlsServer.SendFileToPhoneAsync(path).ConfigureAwait(false);
                }
            }
        });
    }

    public void OpenReceivedFolder()
    {
        try
        {
            string folder = _tlsServer.ReceivedFilesFolder;
            Directory.CreateDirectory(folder);
            Process.Start(new ProcessStartInfo("explorer.exe", folder) { UseShellExecute = true });
        }
        catch (Exception ex)
        {
            AppendLog("FILE", $"Could not open folder: {ex.Message}");
        }
    }

    protected override void OnFormClosing(FormClosingEventArgs e)
    {
        if (!AllowExit && e.CloseReason == CloseReason.UserClosing)
        {
            e.Cancel = true;
            Hide();
            return;
        }
        base.OnFormClosing(e);
    }

    public void ShowAndFocus()
    {
        if (IsDisposed) return;
        if (InvokeRequired)
        {
            if (!IsHandleCreated) return;
            BeginInvoke(ShowAndFocus);
            return;
        }
        if (!Visible) Show();
        if (WindowState == FormWindowState.Minimized) WindowState = FormWindowState.Normal;
        Activate();
        BringToFront();
    }

    public void UpdateConnection(string clientLabel, string transport)
    {
        if (IsDisposed) return;
        if (InvokeRequired)
        {
            if (!IsHandleCreated) return;
            BeginInvoke(() => UpdateConnection(clientLabel, transport));
            return;
        }

        bool connected = !string.Equals(clientLabel, "Disconnected", StringComparison.OrdinalIgnoreCase);
        _connValueLabel.Text = connected ? $"Connected: {clientLabel}" : "Phone: Waiting for connection...";
        _connValueLabel.ForeColor = connected ? Color.FromArgb(52, 211, 153) : Color.FromArgb(250, 204, 21);
        _transportValueLabel.Text = $"Transport: {transport}";
    }

    public void UpdateUsbStatus(string usb)
    {
        if (IsDisposed) return;
        if (InvokeRequired)
        {
            if (!IsHandleCreated) return;
            BeginInvoke(() => UpdateUsbStatus(usb));
            return;
        }
        _usbValueLabel.Text = usb;
    }

    public void UpdateFileTransfer(FileTransferStatus status)
    {
        if (IsDisposed) return;
        if (InvokeRequired)
        {
            if (!IsHandleCreated) return;
            BeginInvoke(() => UpdateFileTransfer(status));
            return;
        }

        int idx = _transfers.FindIndex(x => x.TransferId == status.TransferId && x.Direction == status.Direction);
        if (idx >= 0) _transfers[idx] = status;
        else _transfers.Insert(0, status);
        if (_transfers.Count > 50) _transfers.RemoveRange(50, _transfers.Count - 50);

        _fileProgressBar.Value = Math.Clamp(status.Percent, 0, 100);
        if (!string.IsNullOrEmpty(status.Error))
        {
            _fileStatusLabel.ForeColor = Color.FromArgb(248, 113, 113);
            _fileStatusLabel.Text = $"File Error ({status.FileName}): {status.Error}";
        }
        else if (status.Completed)
        {
            _fileStatusLabel.ForeColor = Color.FromArgb(52, 211, 153);
            string sha = status.Sha256Verified ? " [SHA-256 Verified]" : "";
            _fileStatusLabel.Text = $"Done [{status.Direction}]: {status.FileName} ({FileTransferManager.FormatBytes(status.TotalBytes)}){sha}";
        }
        else
        {
            _fileStatusLabel.ForeColor = Color.FromArgb(147, 197, 253);
            _fileStatusLabel.Text = $"{status.Direction}: {status.FileName} — {status.Percent}% [{status.State}]";
        }
        RefreshTransferList();
    }

    private List<FileTransferStatus> GetFilteredTransfers()
    {
        string mode = _fileFilterCombo.SelectedItem as string ?? "All";
        return mode switch
        {
            "Received" => _transfers.Where(x => x.Direction == "Phone -> PC").ToList(),
            "Sent" => _transfers.Where(x => x.Direction == "PC -> Phone").ToList(),
            "History" => _transfers.Where(x => x.State is TransferState.Completed or TransferState.Cancelled or TransferState.Failed).ToList(),
            _ => _transfers.ToList()
        };
    }

    private void RefreshTransferList()
    {
        var items = GetFilteredTransfers();
        _transferListBox.BeginUpdate();
        _transferListBox.Items.Clear();
        int reselect = -1;
        for (int i = 0; i < items.Count; i++)
        {
            var st = items[i];
            string shaBadge = st.Sha256Verified ? " [SHA256 OK]" : "";
            string ts = st.TimestampUtc == default ? "" : $" · {st.TimestampUtc.ToLocalTime():HH:mm:ss}";
            _transferListBox.Items.Add($"#{st.TransferId} [{st.Direction}] {st.FileName} · {st.Percent}% ({st.State}){shaBadge}{ts}");
            if (_selectedTransferId == st.TransferId) reselect = i;
        }
        _transferListBox.EndUpdate();
        if (reselect >= 0) _transferListBox.SelectedIndex = reselect;
        UpdateTransferActionButtons();
    }

    private FileTransferStatus? GetSelectedTransfer()
    {
        var items = GetFilteredTransfers();
        int idx = _transferListBox.SelectedIndex;
        return idx >= 0 && idx < items.Count ? items[idx] : null;
    }

    private void OnTransferSelectionChanged()
    {
        _selectedTransferId = GetSelectedTransfer()?.TransferId;
        UpdateTransferActionButtons();
    }

    private void UpdateTransferActionButtons()
    {
        var st = GetSelectedTransfer();
        if (st is null)
        {
            _pauseResumeBtn.Text = "Pause";
            return;
        }
        _pauseResumeBtn.Text = st.State == TransferState.Paused ? "Resume" : "Pause";
    }

    private void ToggleSelectedTransferPause()
    {
        var st = GetSelectedTransfer();
        if (st is null) return;
        if (st.State == TransferState.Paused) _tlsServer.ResumeTransfer(st.TransferId);
        else if (st.State == TransferState.Transferring) _tlsServer.PauseTransfer(st.TransferId);
    }

    private void CancelSelectedTransfer()
    {
        var st = GetSelectedTransfer();
        if (st is not null) _tlsServer.CancelTransfer(st.TransferId);
    }

    private void RetrySelectedTransfer()
    {
        var st = GetSelectedTransfer();
        if (st is not null && st.Direction == "PC -> Phone" && !string.IsNullOrEmpty(st.SavedPath) && File.Exists(st.SavedPath))
        {
            QueueFilesToPhone(new[] { st.SavedPath });
        }
    }

    public void UpdatePenBackend(string backendLabel)
    {
        if (IsDisposed) return;
        if (InvokeRequired)
        {
            if (!IsHandleCreated) return;
            BeginInvoke(() => UpdatePenBackend(backendLabel));
            return;
        }
        _penBackendLabel.Text = $"Pen: {backendLabel}";
        _penModeBtn.Text = _input.Pen.Mode == PenInjectionMode.MouseFallback
            ? "Pen: Mouse"
            : "Pen: Win Ink";
    }

    public void NotifyWebcamFrame(MediaFrameHeader header)
    {
        if (IsDisposed) return;
        if (InvokeRequired)
        {
            if (!IsHandleCreated) return;
            BeginInvoke(() => NotifyWebcamFrame(header));
            return;
        }

        _webcamWindowFrames++;
        if (_webcamWatch.ElapsedMilliseconds >= 1000)
        {
            _webcamFps = _webcamWindowFrames * 1000.0 / _webcamWatch.ElapsedMilliseconds;
            _webcamWindowFrames = 0;
            _webcamWatch.Restart();
        }
        _webcamBadgeLabel.ForeColor = Color.FromArgb(52, 211, 153);
        _webcamBadgeLabel.Text = $"Webcam: LIVE {_webcamFps:F1} fps · {header.Width}x{header.Height}";
    }

    public void RecordPacketEvent(string category, string detail)
    {
        if (IsDisposed || !IsHandleCreated) return;
        long total = System.Threading.Interlocked.Increment(ref _packetCount);
        long nowMs = _logThrottleWatch.ElapsedMilliseconds;

        bool highRate = category is "PEN" or "MOUSE" or "WEBCAM";
        bool shouldLogLine = true;
        lock (_lastLogMsByCat)
        {
            if (highRate && _lastLogMsByCat.TryGetValue(category, out long prev) && (nowMs - prev) < 350)
            {
                shouldLogLine = false;
            }
            else
            {
                _lastLogMsByCat[category] = nowMs;
            }
        }

        if (!shouldLogLine && (total % 10 != 0)) return;

        try
        {
            BeginInvoke(() =>
            {
                if (IsDisposed) return;
                _packetsValueLabel.Text = $"Packets: {total:N0}";
                if (shouldLogLine) AppendLog(category, detail);
            });
        }
        catch
        {
        }
    }

    private void AppendLog(string category, string detail)
    {
        string line = $"[{DateTime.Now:HH:mm:ss}] [{category}] {detail}";
        _logList.Items.Insert(0, line);
        while (_logList.Items.Count > 200)
        {
            _logList.Items.RemoveAt(_logList.Items.Count - 1);
        }
    }

    private void TogglePenMode()
    {
        _input.Pen.Mode = _input.Pen.Mode == PenInjectionMode.AutoWindowsInk
            ? PenInjectionMode.MouseFallback
            : PenInjectionMode.AutoWindowsInk;
        UpdatePenBackend(_input.Pen.ActiveBackendLabel);
        AppendLog("PEN", $"Switched mode -> {_input.Pen.ActiveBackendLabel}");
    }

    private void LoadAdapters()
    {
        var adapters = TlsPairingServer.GetCandidateAdapters();
        _ipCombo.BeginUpdate();
        _ipCombo.Items.Clear();
        int selectedIdx = 0;
        for (int i = 0; i < adapters.Count; i++)
        {
            _ipCombo.Items.Add(adapters[i]);
            if (adapters[i].IpAddress == _tlsServer.SelectedLanIp) selectedIdx = i;
        }
        _ipCombo.EndUpdate();
        if (_ipCombo.Items.Count > 0)
        {
            _ipCombo.SelectedIndex = selectedIdx;
            OnSelectedAdapterChanged();
        }
    }

    private void OnSelectedAdapterChanged()
    {
        if (_ipCombo.SelectedItem is not NetworkAdapterOption opt) return;
        _tlsServer.SelectedLanIp = opt.IpAddress;
        _currentUri = _tlsServer.BuildPairingUri(opt.IpAddress);
        _uriLabel.Text = $"Host: {opt.IpAddress}:{TlsPairingServer.ControlPort}\n{_currentUri}";

        using var gen = new QRCodeGenerator();
        using var qrData = gen.CreateQrCode(_currentUri, QRCodeGenerator.ECCLevel.M);
        using var qrCode = new QRCode(qrData);
        var old = _qrBox.Image;
        _qrBox.Image = qrCode.GetGraphic(6, Color.Black, Color.White, true);
        old?.Dispose();
    }

    private static Button MakeButton(string text, Point loc, Size size, Color bg)
    {
        var btn = new Button
        {
            Text = text,
            Location = loc,
            Size = size,
            FlatStyle = FlatStyle.Flat,
            BackColor = bg,
            ForeColor = Color.White,
            Font = new Font("Segoe UI", 9f, FontStyle.Bold),
            Cursor = Cursors.Hand
        };
        btn.FlatAppearance.BorderSize = 0;
        return btn;
    }

    protected override void Dispose(bool disposing)
    {
        if (disposing)
        {
            _countdownTimer.Dispose();
        }
        base.Dispose(disposing);
    }
}
