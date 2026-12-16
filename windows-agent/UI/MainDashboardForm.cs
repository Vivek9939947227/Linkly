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
    private enum DashboardSection
    {
        Connection = 0,
        KeyboardMouse = 1,
        FileSharing = 2,
        RemoteControl = 3,
        SecondScreen = 4,
        CameraMic = 5,
        Settings = 6
    }

    private readonly TlsPairingServer _tlsServer;
    private readonly RemoteRelayClient _remoteRelay;
    private readonly InputDispatcher _input;
    private readonly Action _openWebcamAction;

    // Navigation & section hosts
    private readonly List<GlassNavItem> _navItems = new();
    private readonly Panel[] _sectionPanels = new Panel[7];
    private readonly Label _sidebarStatusDot;
    private readonly Label _sidebarStatusLabel;
    private readonly Label _sidebarTransportLabel;

    // Device Connection (calm main view — zero raw IPs/ports/pins)
    private readonly GlassActionButton _pairLanToggleBtn;
    private readonly GlassActionButton _pairRemoteToggleBtn;
    private readonly Panel _lanQrContainer;
    private readonly Panel _remoteQrContainer;
    private readonly PictureBox _qrBox;
    private readonly Label _lanFriendlyHint;
    private readonly PictureBox _remoteQrBox;
    private readonly Label _remoteStatusLabel;
    private readonly Label _remoteCodeLabel;
    private readonly Label _remoteCountdownLabel;
    private readonly GlassActionButton _refreshCodeBtn;
    private readonly Label _connValueLabel;
    private readonly Label _transportValueLabel;
    private readonly Label _usbValueLabel;

    // Keyboard & Mouse
    private readonly TextBox _quickTextBox;
    private readonly GlassActionButton _sendTextBtn;
    private readonly Label _textAckStatusLabel;
    private readonly Label _penBackendLabel;
    private readonly GlassActionButton _penModeBtn;

    // File Sharing
    private readonly Label _fileStatusLabel;
    private readonly ProgressBar _fileProgressBar;
    private readonly ComboBox _fileFilterCombo;
    private readonly ListBox _transferListBox;
    private readonly GlassActionButton _pauseResumeBtn;
    private readonly GlassActionButton _cancelTransferBtn;
    private readonly GlassActionButton _retryTransferBtn;

    // Camera & Microphone
    private readonly Label _webcamBadgeLabel;

    // Settings
    private readonly TextBox _relayUrlBox;
    private readonly GlassActionButton _connectRelayBtn;
    private readonly Label _settingsRelayStatusLabel;
    private readonly ListBox _trustedDevicesList;
    private readonly GlassActionButton _revokeDeviceBtn;
    private readonly ComboBox _backdropCombo;
    private bool _minimizeToTrayOnClose = true;

    // Advanced Diagnostics state (only shown in Settings -> Advanced Diagnostics modal)
    private readonly ComboBox _ipCombo;
    private readonly Label _diagUriLabel;
    private readonly Label _diagPacketsLabel;
    private readonly ListBox _logList;
    private Form? _diagnosticsModal;

    private readonly System.Windows.Forms.Timer _countdownTimer;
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

        Text = $"Linkly — {tlsServer.PcName}";
        Size = new Size(1020, 740);
        MinimumSize = new Size(900, 650);
        StartPosition = FormStartPosition.CenterScreen;
        BackColor = LinklyTheme.ObsidianBg;
        ForeColor = LinklyTheme.TextPrimary;
        Font = LinklyTheme.UiFont(9.5f);
        DoubleBuffered = true;
        AllowDrop = true;
        DragEnter += OnFormDragEnter;
        DragDrop += OnFormDragDrop;

        _tlsServer.OverwritePromptRequested += prompt => HandleOverwritePrompt(prompt);

        // Diagnostics controls initialized cleanly off-form until modal opens
        _ipCombo = new ComboBox
        {
            DropDownStyle = ComboBoxStyle.DropDownList,
            BackColor = Color.FromArgb(24, 34, 54),
            ForeColor = LinklyTheme.TextPrimary,
            FlatStyle = FlatStyle.Flat,
            Font = LinklyTheme.MonoFont(8.5f)
        };
        _ipCombo.SelectedIndexChanged += (_, _) => OnSelectedAdapterChanged();
        _diagUriLabel = new Label
        {
            Font = LinklyTheme.MonoFont(8f),
            ForeColor = LinklyTheme.TextSecondary
        };
        _diagPacketsLabel = new Label
        {
            Text = "Packets: 0",
            Font = LinklyTheme.MonoFont(9f, FontStyle.Bold),
            ForeColor = LinklyTheme.AccentCyan
        };
        _logList = new ListBox
        {
            BackColor = Color.FromArgb(8, 12, 22),
            ForeColor = Color.FromArgb(203, 213, 225),
            Font = LinklyTheme.MonoFont(8.5f),
            BorderStyle = BorderStyle.FixedSingle
        };

        // ---- Left Glass Navigation Sidebar ----
        var sidebar = new Panel
        {
            Dock = DockStyle.Left,
            Width = 236,
            BackColor = LinklyTheme.SidebarBg,
            Padding = new Padding(14, 18, 14, 16)
        };
        sidebar.Paint += (_, e) =>
        {
            using var p = new Pen(Color.FromArgb(32, 46, 72), 1f);
            e.Graphics.DrawLine(p, sidebar.Width - 1, 0, sidebar.Width - 1, sidebar.Height);
        };

        var brandTitle = new Label
        {
            Text = "Linkly",
            Font = LinklyTheme.UiFont(17f, FontStyle.Bold),
            ForeColor = LinklyTheme.TextPrimary,
            Location = new Point(16, 18),
            AutoSize = true
        };
        var brandSub = new Label
        {
            Text = tlsServer.PcName,
            Font = LinklyTheme.UiFont(8.5f),
            ForeColor = LinklyTheme.TextMuted,
            Location = new Point(17, 46),
            Size = new Size(200, 18)
        };

        var sidebarStatusCard = new GlassCard
        {
            Location = new Point(14, 74),
            Size = new Size(208, 56),
            CornerRadius = 12
        };
        _sidebarStatusDot = new Label
        {
            Text = "●",
            Font = LinklyTheme.UiFont(10f, FontStyle.Bold),
            ForeColor = LinklyTheme.Amber,
            Location = new Point(10, 10),
            Size = new Size(18, 18)
        };
        _sidebarStatusLabel = new Label
        {
            Text = "Waiting for phone",
            Font = LinklyTheme.UiFont(9f, FontStyle.Bold),
            ForeColor = LinklyTheme.TextPrimary,
            Location = new Point(28, 10),
            Size = new Size(170, 18)
        };
        _sidebarTransportLabel = new Label
        {
            Text = "Ready on local network",
            Font = LinklyTheme.UiFont(8f),
            ForeColor = LinklyTheme.TextSecondary,
            Location = new Point(12, 30),
            Size = new Size(184, 16)
        };
        sidebarStatusCard.Controls.AddRange(new Control[] { _sidebarStatusDot, _sidebarStatusLabel, _sidebarTransportLabel });

        string[] navLabels =
        {
            "Device Connection",
            "Keyboard & Mouse",
            "File Sharing",
            "Remote Control",
            "Second Screen",
            "Camera & Microphone",
            "Settings"
        };

        int navTop = 148;
        for (int i = 0; i < navLabels.Length; i++)
        {
            var section = (DashboardSection)i;
            var item = new GlassNavItem(navLabels[i])
            {
                Location = new Point(14, navTop + i * 44),
                Size = new Size(208, 38),
                Selected = i == 0
            };
            if (section is DashboardSection.RemoteControl or DashboardSection.SecondScreen)
            {
                item.BadgeText = "Phase 6";
            }
            item.Click += (_, _) => SelectSection(section);
            _navItems.Add(item);
            sidebar.Controls.Add(item);
        }

        var footerHint = new Label
        {
            Text = "End-to-End AES-128-GCM",
            Font = LinklyTheme.UiFont(8f),
            ForeColor = LinklyTheme.TextMuted,
            Location = new Point(16, 0),
            Size = new Size(200, 20),
            Dock = DockStyle.Bottom
        };

        sidebar.Controls.AddRange(new Control[] { brandTitle, brandSub, sidebarStatusCard, footerHint });

        // ---- Main Content Stage ----
        var stage = new Panel
        {
            Dock = DockStyle.Fill,
            BackColor = LinklyTheme.ObsidianBg,
            Padding = new Padding(24, 20, 24, 20)
        };

        for (int i = 0; i < _sectionPanels.Length; i++)
        {
            _sectionPanels[i] = new Panel
            {
                Dock = DockStyle.Fill,
                BackColor = Color.Transparent,
                Visible = i == 0,
                AutoScroll = true
            };
            stage.Controls.Add(_sectionPanels[i]);
        }

        // =========================================================================
        // SECTION 0: DEVICE CONNECTION (Clean glass cards, zero raw IPs/ports)
        // =========================================================================
        var connHeader = MakeSectionHeading("Device Connection", "Scan QR with Linkly Android or connect worldwide");

        var pairModeRow = new Panel { Location = new Point(0, 62), Size = new Size(710, 42), BackColor = Color.Transparent };
        _pairLanToggleBtn = MakeButton("Local QR (Wi-Fi / USB)", new Point(0, 2), new Size(184, 34), LinklyTheme.AccentBlue, LinklyTheme.AccentBlueHover);
        _pairLanToggleBtn.Click += (_, _) => SwitchPairingTab(showRemote: false);
        _pairRemoteToggleBtn = MakeButton("Worldwide Remote", new Point(194, 2), new Size(176, 34), LinklyTheme.GlassFillElevated, LinklyTheme.GlassBorderHover);
        _pairRemoteToggleBtn.Click += (_, _) => SwitchPairingTab(showRemote: true);
        pairModeRow.Controls.AddRange(new Control[] { _pairLanToggleBtn, _pairRemoteToggleBtn });

        var qrGlassCard = new GlassCard
        {
            Location = new Point(0, 114),
            Size = new Size(710, 342),
            Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
        };

        _lanQrContainer = new Panel { Dock = DockStyle.Fill, BackColor = Color.Transparent, Padding = new Padding(20) };
        var qrFrame = new Panel
        {
            Location = new Point(22, 22),
            Size = new Size(248, 248),
            BackColor = Color.White,
            Padding = new Padding(10)
        };
        _qrBox = new PictureBox
        {
            Dock = DockStyle.Fill,
            SizeMode = PictureBoxSizeMode.Zoom,
            BackColor = Color.White
        };
        qrFrame.Controls.Add(_qrBox);

        var lanCardTitle = new Label
        {
            Text = "Instant Local Pairing",
            Font = LinklyTheme.UiFont(13f, FontStyle.Bold),
            ForeColor = LinklyTheme.TextPrimary,
            Location = new Point(292, 28),
            AutoSize = true
        };
        _lanFriendlyHint = new Label
        {
            Text = "Open Linkly on Android, tap Pair PC, and scan this code. Both local Wi-Fi and direct USB cable use encrypted pairing.",
            Font = LinklyTheme.UiFont(9.5f),
            ForeColor = LinklyTheme.TextSecondary,
            Location = new Point(292, 60),
            Size = new Size(380, 64)
        };
        var copyLinkBtn = MakeButton("Copy Pairing Link", new Point(292, 144), new Size(184, 38), LinklyTheme.AccentBlue, LinklyTheme.AccentBlueHover);
        copyLinkBtn.Click += (_, _) =>
        {
            if (!string.IsNullOrEmpty(_currentUri))
            {
                Clipboard.SetText(_currentUri);
                copyLinkBtn.Text = "Pairing Link Copied";
                AppendLog("TLS", "Copied pairing URI to clipboard");
            }
        };
        var diagShortcutBtn = MakeButton("Network Diagnostics...", new Point(292, 194), new Size(184, 34), LinklyTheme.GlassFillElevated, LinklyTheme.GlassBorderHover);
        diagShortcutBtn.Click += (_, _) => OpenDiagnosticsModal();
        var dropHint = new Label
        {
            Text = "Tip: Drag and drop any file anywhere on this window to send it straight to your phone.",
            Font = LinklyTheme.UiFont(8.5f),
            ForeColor = LinklyTheme.TextMuted,
            Location = new Point(292, 246),
            Size = new Size(380, 44)
        };
        _lanQrContainer.Controls.AddRange(new Control[] { qrFrame, lanCardTitle, _lanFriendlyHint, copyLinkBtn, diagShortcutBtn, dropHint });

        _remoteQrContainer = new Panel { Dock = DockStyle.Fill, BackColor = Color.Transparent, Visible = false };
        var remoteQrFrame = new Panel
        {
            Location = new Point(22, 22),
            Size = new Size(224, 224),
            BackColor = Color.White,
            Padding = new Padding(10)
        };
        _remoteQrBox = new PictureBox { Dock = DockStyle.Fill, SizeMode = PictureBoxSizeMode.Zoom, BackColor = Color.White };
        remoteQrFrame.Controls.Add(_remoteQrBox);

        var remoteTitle = new Label
        {
            Text = "Worldwide One-Time Code",
            Font = LinklyTheme.UiFont(13f, FontStyle.Bold),
            ForeColor = LinklyTheme.TextPrimary,
            Location = new Point(272, 26),
            AutoSize = true
        };
        _remoteStatusLabel = new Label
        {
            Text = string.IsNullOrWhiteSpace(_remoteRelay.RelayUrl)
                ? "Configure your Relay Server in Settings to pair outside your home network."
                : "Connecting to Relay...",
            Font = LinklyTheme.UiFont(9f),
            ForeColor = LinklyTheme.Amber,
            Location = new Point(272, 56),
            Size = new Size(410, 38)
        };
        _remoteCodeLabel = new Label
        {
            Text = "---- ----",
            Font = LinklyTheme.MonoFont(20f, FontStyle.Bold),
            ForeColor = LinklyTheme.TextPrimary,
            Location = new Point(270, 104),
            Size = new Size(210, 36)
        };
        _remoteCountdownLabel = new Label
        {
            Text = "--:--",
            Font = LinklyTheme.MonoFont(10f, FontStyle.Bold),
            ForeColor = LinklyTheme.TextSecondary,
            Location = new Point(488, 112),
            Size = new Size(76, 22)
        };
        _refreshCodeBtn = MakeButton("New Code", new Point(272, 154), new Size(124, 36), LinklyTheme.GlassFillElevated, LinklyTheme.GlassBorderHover);
        _refreshCodeBtn.Click += (_, _) => _remoteRelay.RefreshPairingCode();

        var copyRemoteBtn = MakeButton("Copy Remote Link", new Point(406, 154), new Size(158, 36), LinklyTheme.AccentBlue, LinklyTheme.AccentBlueHover);
        copyRemoteBtn.Click += (_, _) =>
        {
            if (!string.IsNullOrEmpty(_currentRemoteUri))
            {
                Clipboard.SetText(_currentRemoteUri);
                copyRemoteBtn.Text = "Remote Link Copied";
                AppendLog("REMOTE", "Copied remote pairing URI to clipboard");
            }
        };
        var goRelaySettingsBtn = MakeButton("Relay Settings", new Point(272, 202), new Size(140, 34), LinklyTheme.GlassFillElevated, LinklyTheme.GlassBorderHover);
        goRelaySettingsBtn.Click += (_, _) => SelectSection(DashboardSection.Settings);
        _remoteQrContainer.Controls.AddRange(new Control[]
        {
            remoteQrFrame, remoteTitle, _remoteStatusLabel, _remoteCodeLabel,
            _remoteCountdownLabel, _refreshCodeBtn, copyRemoteBtn, goRelaySettingsBtn
        });

        qrGlassCard.Controls.AddRange(new Control[] { _lanQrContainer, _remoteQrContainer });

        var activeStatusCard = new GlassCard
        {
            Location = new Point(0, 472),
            Size = new Size(710, 168),
            Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
        };
        var activeTitle = new Label
        {
            Text = "ACTIVE SESSION",
            Font = LinklyTheme.UiFont(8f, FontStyle.Bold),
            ForeColor = LinklyTheme.TextMuted,
            Location = new Point(20, 16),
            AutoSize = true
        };
        _connValueLabel = new Label
        {
            Text = "Waiting for Android phone...",
            Font = LinklyTheme.UiFont(12.5f, FontStyle.Bold),
            ForeColor = LinklyTheme.Amber,
            Location = new Point(20, 40),
            Size = new Size(460, 26)
        };
        _transportValueLabel = new Label
        {
            Text = "Ready for encrypted Wi-Fi, USB, or Worldwide link",
            Font = LinklyTheme.UiFont(9.5f),
            ForeColor = LinklyTheme.TextSecondary,
            Location = new Point(20, 72),
            Size = new Size(460, 22)
        };
        _usbValueLabel = new Label
        {
            Text = initialUsb,
            Font = LinklyTheme.UiFont(8.5f),
            ForeColor = LinklyTheme.TextMuted,
            Location = new Point(20, 98),
            Size = new Size(460, 20)
        };
        var releaseAllConnBtn = MakeButton("Release All Input", new Point(526, 54), new Size(160, 38), LinklyTheme.DangerBg, LinklyTheme.DangerHover);
        releaseAllConnBtn.Anchor = AnchorStyles.Top | AnchorStyles.Right;
        releaseAllConnBtn.Click += (_, _) =>
        {
            _input.ReleaseAll();
            AppendLog("CTRL", "Released all held pen/mouse/keyboard states");
        };
        activeStatusCard.Controls.AddRange(new Control[] { activeTitle, _connValueLabel, _transportValueLabel, _usbValueLabel, releaseAllConnBtn });

        _sectionPanels[(int)DashboardSection.Connection].Controls.AddRange(new Control[] { connHeader, pairModeRow, qrGlassCard, activeStatusCard });

        // =========================================================================
        // SECTION 1: KEYBOARD & MOUSE
        // =========================================================================
        var kmHeader = MakeSectionHeading("Keyboard & Mouse", "Confirmed TEXT_ACK delivery and Windows Ink stylus routing");

        var textCard = new GlassCard
        {
            Location = new Point(0, 68),
            Size = new Size(710, 148),
            Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
        };
        var textTitle = new Label
        {
            Text = "Send Confirmed Text to Phone",
            Font = LinklyTheme.UiFont(11f, FontStyle.Bold),
            ForeColor = LinklyTheme.TextPrimary,
            Location = new Point(20, 16),
            AutoSize = true
        };
        var textSub = new Label
        {
            Text = "Input clears automatically only after your phone replies with TEXT_ACK.",
            Font = LinklyTheme.UiFont(8.5f),
            ForeColor = LinklyTheme.TextSecondary,
            Location = new Point(20, 40),
            Size = new Size(560, 18)
        };
        _quickTextBox = new TextBox
        {
            Location = new Point(20, 70),
            Size = new Size(470, 30),
            BackColor = Color.FromArgb(8, 12, 22),
            ForeColor = LinklyTheme.TextPrimary,
            BorderStyle = BorderStyle.FixedSingle,
            Font = LinklyTheme.UiFont(10f),
            PlaceholderText = "Type text to send reliably to phone..."
        };
        _quickTextBox.KeyDown += (_, e) =>
        {
            if (e.KeyCode == Keys.Enter)
            {
                e.SuppressKeyPress = true;
                _ = SendConfirmedTextAsync();
            }
        };
        _sendTextBtn = MakeButton("Send Text", new Point(502, 68), new Size(104, 34), LinklyTheme.AccentBlue, LinklyTheme.AccentBlueHover);
        _sendTextBtn.Click += (_, _) => _ = SendConfirmedTextAsync();
        _textAckStatusLabel = new Label
        {
            Text = "Ready",
            Font = LinklyTheme.MonoFont(8.5f, FontStyle.Bold),
            ForeColor = LinklyTheme.TextMuted,
            Location = new Point(614, 76),
            Size = new Size(80, 20)
        };
        textCard.Controls.AddRange(new Control[] { textTitle, textSub, _quickTextBox, _sendTextBtn, _textAckStatusLabel });

        var inputCard = new GlassCard
        {
            Location = new Point(0, 232),
            Size = new Size(710, 164),
            Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
        };
        var inputTitle = new Label
        {
            Text = "Stylus & Pointer Controls",
            Font = LinklyTheme.UiFont(11f, FontStyle.Bold),
            ForeColor = LinklyTheme.TextPrimary,
            Location = new Point(20, 18),
            AutoSize = true
        };
        _penBackendLabel = new Label
        {
            Text = $"Active Pen Backend: {_input.Pen.ActiveBackendLabel}",
            Font = LinklyTheme.UiFont(9.5f),
            ForeColor = LinklyTheme.Emerald,
            Location = new Point(20, 48),
            Size = new Size(440, 22)
        };
        _penModeBtn = MakeButton("Pen: Win Ink", new Point(20, 88), new Size(170, 38), LinklyTheme.AccentBlue, LinklyTheme.AccentBlueHover);
        _penModeBtn.Click += (_, _) => TogglePenMode();

        var releaseKmBtn = MakeButton("Release All Held Input", new Point(204, 88), new Size(190, 38), LinklyTheme.DangerBg, LinklyTheme.DangerHover);
        releaseKmBtn.Click += (_, _) =>
        {
            _input.ReleaseAll();
            AppendLog("CTRL", "Released all held pen/mouse/keyboard states");
        };
        inputCard.Controls.AddRange(new Control[] { inputTitle, _penBackendLabel, _penModeBtn, releaseKmBtn });

        _sectionPanels[(int)DashboardSection.KeyboardMouse].Controls.AddRange(new Control[] { kmHeader, textCard, inputCard });

        // =========================================================================
        // SECTION 2: FILE SHARING
        // =========================================================================
        var filesHeader = MakeSectionHeading("File Sharing", "SHA-256 verified transfers between Android and Downloads\\Linkly Received");

        var filesTopCard = new GlassCard
        {
            Location = new Point(0, 68),
            Size = new Size(710, 128),
            Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
        };
        var sendFileBtn = MakeButton("Send File to Phone...", new Point(20, 18), new Size(184, 38), LinklyTheme.AccentBlue, LinklyTheme.AccentBlueHover);
        sendFileBtn.Click += (_, _) => PickAndSendFiles();

        var openFolderBtn = MakeButton("Open Received Folder", new Point(216, 18), new Size(176, 38), LinklyTheme.GlassFillElevated, LinklyTheme.GlassBorderHover);
        openFolderBtn.Click += (_, _) => OpenReceivedFolder();

        _fileStatusLabel = new Label
        {
            Text = "Ready for drag-and-drop or Android uploads (SHA-256 verified)",
            Font = LinklyTheme.UiFont(9f),
            ForeColor = LinklyTheme.AccentCyan,
            Location = new Point(20, 70),
            Size = new Size(660, 20)
        };
        _fileProgressBar = new ProgressBar
        {
            Location = new Point(20, 96),
            Size = new Size(666, 10),
            Minimum = 0,
            Maximum = 100,
            Value = 0,
            Style = ProgressBarStyle.Continuous
        };
        filesTopCard.Controls.AddRange(new Control[] { sendFileBtn, openFolderBtn, _fileStatusLabel, _fileProgressBar });

        var filesListCard = new GlassCard
        {
            Location = new Point(0, 212),
            Size = new Size(710, 412),
            Anchor = AnchorStyles.Top | AnchorStyles.Bottom | AnchorStyles.Left | AnchorStyles.Right
        };
        _fileFilterCombo = new ComboBox
        {
            Location = new Point(20, 16),
            Size = new Size(140, 28),
            DropDownStyle = ComboBoxStyle.DropDownList,
            BackColor = Color.FromArgb(24, 34, 54),
            ForeColor = LinklyTheme.TextPrimary,
            FlatStyle = FlatStyle.Flat
        };
        _fileFilterCombo.Items.AddRange(new object[] { "All", "Received", "Sent", "History" });
        _fileFilterCombo.SelectedIndex = 0;
        _fileFilterCombo.SelectedIndexChanged += (_, _) => RefreshTransferList();

        _pauseResumeBtn = MakeButton("Pause", new Point(174, 15), new Size(92, 30), LinklyTheme.GlassFillElevated, LinklyTheme.GlassBorderHover);
        _pauseResumeBtn.Click += (_, _) => ToggleSelectedTransferPause();

        _cancelTransferBtn = MakeButton("Cancel", new Point(276, 15), new Size(92, 30), LinklyTheme.DangerBg, LinklyTheme.DangerHover);
        _cancelTransferBtn.Click += (_, _) => CancelSelectedTransfer();

        _retryTransferBtn = MakeButton("Retry", new Point(378, 15), new Size(92, 30), LinklyTheme.AccentBlue, LinklyTheme.AccentBlueHover);
        _retryTransferBtn.Click += (_, _) => RetrySelectedTransfer();

        _transferListBox = new ListBox
        {
            Location = new Point(20, 58),
            Size = new Size(666, 332),
            BackColor = Color.FromArgb(8, 12, 22),
            ForeColor = Color.FromArgb(203, 213, 225),
            Font = LinklyTheme.MonoFont(8.5f),
            BorderStyle = BorderStyle.FixedSingle,
            Anchor = AnchorStyles.Top | AnchorStyles.Bottom | AnchorStyles.Left | AnchorStyles.Right
        };
        _transferListBox.SelectedIndexChanged += (_, _) => OnTransferSelectionChanged();
        filesListCard.Controls.AddRange(new Control[] { _fileFilterCombo, _pauseResumeBtn, _cancelTransferBtn, _retryTransferBtn, _transferListBox });

        _sectionPanels[(int)DashboardSection.FileSharing].Controls.AddRange(new Control[] { filesHeader, filesTopCard, filesListCard });

        // =========================================================================
        // SECTION 3: REMOTE CONTROL (Honest Phase 6 Preview)
        // =========================================================================
        var rcHeader = MakeSectionHeading("Remote Control", "Desktop display streaming and bidirectional touch control");
        var rcCard = MakePhase6PreviewCard(
            "Remote Screen Control — Coming in Phase 6",
            "Hardware-accelerated desktop capture (DXGI Desktop Duplication / H.264) and remote touch-to-desktop mapping are scheduled for Phase 6. Your encrypted session transport and approval controls are already active.",
            "Status: Ready for Phase 6 Display Encoder");
        _sectionPanels[(int)DashboardSection.RemoteControl].Controls.AddRange(new Control[] { rcHeader, rcCard });

        // =========================================================================
        // SECTION 4: SECOND SCREEN (Honest Phase 6 Preview)
        // =========================================================================
        var ssHeader = MakeSectionHeading("Second Screen", "Extend Windows onto your Android tablet or phone display");
        var ssCard = MakePhase6PreviewCard(
            "Extended Second Screen — Coming in Phase 6",
            "Extended monitor mode requires a signed Windows Indirect Display Driver (IddCx) paired with the encrypted stream. Driver installation and multi-monitor layout controls arrive in Phase 6.",
            "Requirement: Windows IddCx Virtual Display Driver (Phase 6)");
        _sectionPanels[(int)DashboardSection.SecondScreen].Controls.AddRange(new Control[] { ssHeader, ssCard });

        // =========================================================================
        // SECTION 5: CAMERA & MICROPHONE
        // =========================================================================
        var camHeader = MakeSectionHeading("Camera & Microphone", "Live Camera2 preview from Android and virtual audio/video routing");
        var camCard = new GlassCard
        {
            Location = new Point(0, 68),
            Size = new Size(710, 214),
            Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
        };
        var camTitle = new Label
        {
            Text = "Virtual Webcam Receiver",
            Font = LinklyTheme.UiFont(12f, FontStyle.Bold),
            ForeColor = LinklyTheme.TextPrimary,
            Location = new Point(20, 18),
            AutoSize = true
        };
        _webcamBadgeLabel = new Label
        {
            Text = "Webcam: Idle (open Webcam on Android to start streaming)",
            Font = LinklyTheme.UiFont(9.5f),
            ForeColor = LinklyTheme.TextSecondary,
            Location = new Point(20, 50),
            Size = new Size(640, 22)
        };
        var openWebcamBtn = MakeButton("Open Virtual Webcam Preview", new Point(20, 90), new Size(240, 40), LinklyTheme.AccentBlue, LinklyTheme.AccentBlueHover);
        openWebcamBtn.Click += (_, _) => _openWebcamAction();

        var camNote = new Label
        {
            Text = "OS-level DirectShow/MediaFoundation virtual webcam and virtual microphone drivers are planned for Phase 6.",
            Font = LinklyTheme.UiFont(8.5f),
            ForeColor = LinklyTheme.TextMuted,
            Location = new Point(20, 150),
            Size = new Size(650, 36)
        };
        camCard.Controls.AddRange(new Control[] { camTitle, _webcamBadgeLabel, openWebcamBtn, camNote });
        _sectionPanels[(int)DashboardSection.CameraMic].Controls.AddRange(new Control[] { camHeader, camCard });

        // =========================================================================
        // SECTION 6: SETTINGS & ADVANCED DIAGNOSTICS
        // =========================================================================
        var setHeader = MakeSectionHeading("Settings", "Worldwide relay, trusted devices, backdrop appearance, and diagnostics");

        var relaySettingsCard = new GlassCard
        {
            Location = new Point(0, 68),
            Size = new Size(710, 290),
            Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
        };
        var relayLbl = new Label
        {
            Text = "Worldwide Relay Server (wss://)",
            Font = LinklyTheme.UiFont(10.5f, FontStyle.Bold),
            ForeColor = LinklyTheme.TextPrimary,
            Location = new Point(20, 16),
            AutoSize = true
        };
        _relayUrlBox = new TextBox
        {
            Location = new Point(20, 46),
            Size = new Size(540, 28),
            BackColor = Color.FromArgb(8, 12, 22),
            ForeColor = LinklyTheme.TextPrimary,
            BorderStyle = BorderStyle.FixedSingle,
            PlaceholderText = "wss://your-relay.onrender.com",
            Text = _remoteRelay.RelayUrl
        };
        _connectRelayBtn = MakeButton("Connect", new Point(572, 44), new Size(116, 30), LinklyTheme.AccentBlue, LinklyTheme.AccentBlueHover);
        _connectRelayBtn.Click += (_, _) => _remoteRelay.ConfigureAndConnect(_relayUrlBox.Text);

        _settingsRelayStatusLabel = new Label
        {
            Text = string.IsNullOrWhiteSpace(_remoteRelay.RelayUrl)
                ? "Relay not configured"
                : "Connecting...",
            Font = LinklyTheme.UiFont(8.5f),
            ForeColor = LinklyTheme.Amber,
            Location = new Point(20, 82),
            Size = new Size(660, 20)
        };
        var trustedLbl = new Label
        {
            Text = "Authorized Remote Devices (DPAPI Protected)",
            Font = LinklyTheme.UiFont(9.5f, FontStyle.Bold),
            ForeColor = LinklyTheme.TextSecondary,
            Location = new Point(20, 112),
            AutoSize = true
        };
        _trustedDevicesList = new ListBox
        {
            Location = new Point(20, 136),
            Size = new Size(540, 132),
            BackColor = Color.FromArgb(8, 12, 22),
            ForeColor = Color.FromArgb(203, 213, 225),
            Font = LinklyTheme.MonoFont(8.5f),
            BorderStyle = BorderStyle.FixedSingle
        };
        _revokeDeviceBtn = MakeButton("Revoke Device", new Point(572, 136), new Size(116, 34), LinklyTheme.DangerBg, LinklyTheme.DangerHover);
        _revokeDeviceBtn.Click += (_, _) => RevokeSelectedRemoteDevice();

        relaySettingsCard.Controls.AddRange(new Control[]
        {
            relayLbl, _relayUrlBox, _connectRelayBtn, _settingsRelayStatusLabel,
            trustedLbl, _trustedDevicesList, _revokeDeviceBtn
        });

        var prefsCard = new GlassCard
        {
            Location = new Point(0, 374),
            Size = new Size(710, 198),
            Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
        };
        var prefsTitle = new Label
        {
            Text = "Appearance & System Behavior",
            Font = LinklyTheme.UiFont(10.5f, FontStyle.Bold),
            ForeColor = LinklyTheme.TextPrimary,
            Location = new Point(20, 16),
            AutoSize = true
        };
        var backdropLbl = new Label
        {
            Text = WindowGlassHelper.IsWindows11OrNewer
                ? "Windows 11 Glass Backdrop"
                : "Dark Surface Mode (Windows 10 Fallback)",
            Font = LinklyTheme.UiFont(9f),
            ForeColor = LinklyTheme.TextSecondary,
            Location = new Point(20, 50),
            Size = new Size(260, 22)
        };
        _backdropCombo = new ComboBox
        {
            Location = new Point(288, 46),
            Size = new Size(190, 26),
            DropDownStyle = ComboBoxStyle.DropDownList,
            BackColor = Color.FromArgb(24, 34, 54),
            ForeColor = LinklyTheme.TextPrimary,
            FlatStyle = FlatStyle.Flat
        };
        _backdropCombo.Items.AddRange(new object[] { "Mica (Subtle Glass)", "Acrylic (Translucent)" });
        _backdropCombo.SelectedIndex = 0;
        _backdropCombo.SelectedIndexChanged += (_, _) => WindowGlassHelper.ApplyBackdrop(this, _backdropCombo.SelectedIndex == 1);

        var trayChk = new CheckBox
        {
            Text = "Minimize to System Tray when closing window",
            Checked = _minimizeToTrayOnClose,
            ForeColor = LinklyTheme.TextPrimary,
            Font = LinklyTheme.UiFont(9f),
            Location = new Point(20, 88),
            AutoSize = true
        };
        trayChk.CheckedChanged += (_, _) => _minimizeToTrayOnClose = trayChk.Checked;

        var openDiagBtn = MakeButton("Open Advanced Diagnostics...", new Point(20, 130), new Size(236, 38), LinklyTheme.GlassFillElevated, LinklyTheme.GlassBorderHover);
        openDiagBtn.Click += (_, _) => OpenDiagnosticsModal();

        var diagDesc = new Label
        {
            Text = "View raw network adapters, TCP/UDP ports, TLS SHA-256 certificate pin, and live packet log.",
            Font = LinklyTheme.UiFont(8.5f),
            ForeColor = LinklyTheme.TextMuted,
            Location = new Point(268, 134),
            Size = new Size(420, 34)
        };
        prefsCard.Controls.AddRange(new Control[] { prefsTitle, backdropLbl, _backdropCombo, trayChk, openDiagBtn, diagDesc });

        _sectionPanels[(int)DashboardSection.Settings].Controls.AddRange(new Control[] { setHeader, relaySettingsCard, prefsCard });

        Controls.Add(stage);
        Controls.Add(sidebar);

        _countdownTimer = new System.Windows.Forms.Timer { Interval = 1000 };
        _countdownTimer.Tick += (_, _) => RefreshCountdownLabel();
        _countdownTimer.Start();

        _transfers.AddRange(_tlsServer.TransferHistory);
        RefreshTransferList();
        RefreshTrustedDevices(_remoteRelay.TrustedDevices);
        LoadAdapters();
        UpdatePenBackend(_input.Pen.ActiveBackendLabel);
        AppendLog("TLS", $"Agent ready · Active Pen backend: {_input.Pen.ActiveBackendLabel}");
    }

    protected override void OnHandleCreated(EventArgs e)
    {
        base.OnHandleCreated(e);
        WindowGlassHelper.ApplyBackdrop(this, _backdropCombo.SelectedIndex == 1);
    }

    private void SelectSection(DashboardSection target)
    {
        int idx = (int)target;
        for (int i = 0; i < _sectionPanels.Length; i++)
        {
            _sectionPanels[i].Visible = i == idx;
            _navItems[i].Selected = i == idx;
        }
    }

    private void SwitchPairingTab(bool showRemote)
    {
        _lanQrContainer.Visible = !showRemote;
        _remoteQrContainer.Visible = showRemote;
        _pairLanToggleBtn.NormalColor = showRemote ? LinklyTheme.GlassFillElevated : LinklyTheme.AccentBlue;
        _pairLanToggleBtn.HoverColor = showRemote ? LinklyTheme.GlassBorderHover : LinklyTheme.AccentBlueHover;
        _pairRemoteToggleBtn.NormalColor = showRemote ? LinklyTheme.AccentBlue : LinklyTheme.GlassFillElevated;
        _pairRemoteToggleBtn.HoverColor = showRemote ? LinklyTheme.AccentBlueHover : LinklyTheme.GlassBorderHover;
        _pairLanToggleBtn.Invalidate();
        _pairRemoteToggleBtn.Invalidate();
    }

    private void OpenDiagnosticsModal()
    {
        if (_diagnosticsModal is not null && !_diagnosticsModal.IsDisposed)
        {
            _diagnosticsModal.Activate();
            return;
        }

        _diagnosticsModal = new Form
        {
            Text = "Linkly — Advanced Network & Packet Diagnostics",
            Size = new Size(680, 560),
            MinimumSize = new Size(580, 480),
            StartPosition = FormStartPosition.CenterParent,
            BackColor = LinklyTheme.ObsidianBg,
            ForeColor = LinklyTheme.TextPrimary,
            Font = LinklyTheme.UiFont(9f)
        };
        _diagnosticsModal.HandleCreated += (_, _) => WindowGlassHelper.ApplyBackdrop(_diagnosticsModal, false);

        var adapterCard = new GlassCard
        {
            Location = new Point(16, 16),
            Size = new Size(632, 206),
            Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
        };
        var ipHeader = new Label
        {
            Text = "Network Adapter IP (WSL & Virtual Adapters Filtered)",
            Font = LinklyTheme.UiFont(9f, FontStyle.Bold),
            ForeColor = LinklyTheme.AccentCyan,
            Location = new Point(16, 14),
            AutoSize = true
        };
        _ipCombo.Location = new Point(16, 40);
        _ipCombo.Size = new Size(340, 28);

        var refreshIpBtn = MakeButton("Refresh IPs", new Point(366, 39), new Size(100, 28), LinklyTheme.GlassFillElevated, LinklyTheme.GlassBorderHover);
        refreshIpBtn.Click += (_, _) => LoadAdapters();

        _diagPacketsLabel.Location = new Point(474, 43);
        _diagPacketsLabel.Size = new Size(144, 22);
        _diagPacketsLabel.TextAlign = ContentAlignment.MiddleRight;

        _diagUriLabel.Location = new Point(16, 78);
        _diagUriLabel.Size = new Size(600, 44);

        var pinLabel = new Label
        {
            Text = $"TLS SHA-256 Pin: {_tlsServer.FingerprintSha256Hex[..32]}\n                 {_tlsServer.FingerprintSha256Hex[32..]}",
            Location = new Point(16, 126),
            Size = new Size(460, 36),
            Font = LinklyTheme.MonoFont(8f),
            ForeColor = LinklyTheme.TextMuted
        };

        var copyBtn = MakeButton("Copy Pairing URI", new Point(478, 130), new Size(138, 32), LinklyTheme.AccentBlue, LinklyTheme.AccentBlueHover);
        copyBtn.Click += (_, _) =>
        {
            if (!string.IsNullOrEmpty(_currentUri))
            {
                Clipboard.SetText(_currentUri);
                copyBtn.Text = "Copied!";
            }
        };

        var portInfo = new Label
        {
            Text = $"Control TCP Port: {TlsPairingServer.ControlPort} · Data UDP Port: {TlsPairingServer.UdpDataPort}",
            Font = LinklyTheme.MonoFont(8f),
            ForeColor = LinklyTheme.TextSecondary,
            Location = new Point(16, 172),
            Size = new Size(600, 20)
        };

        adapterCard.Controls.AddRange(new Control[] { ipHeader, _ipCombo, refreshIpBtn, _diagPacketsLabel, _diagUriLabel, pinLabel, copyBtn, portInfo });

        var logCard = new GlassCard
        {
            Location = new Point(16, 236),
            Size = new Size(632, 272),
            Anchor = AnchorStyles.Top | AnchorStyles.Bottom | AnchorStyles.Left | AnchorStyles.Right
        };
        var logTitle = new Label
        {
            Text = "Live Packet & Protocol Log",
            Font = LinklyTheme.UiFont(9f, FontStyle.Bold),
            ForeColor = LinklyTheme.TextSecondary,
            Location = new Point(16, 14),
            AutoSize = true
        };
        var clearBtn = MakeButton("Clear Log", new Point(526, 10), new Size(90, 26), LinklyTheme.GlassFillElevated, LinklyTheme.GlassBorderHover);
        clearBtn.Anchor = AnchorStyles.Top | AnchorStyles.Right;
        clearBtn.Click += (_, _) => _logList.Items.Clear();

        _logList.Location = new Point(16, 44);
        _logList.Size = new Size(600, 212);
        _logList.Anchor = AnchorStyles.Top | AnchorStyles.Bottom | AnchorStyles.Left | AnchorStyles.Right;
        logCard.Controls.AddRange(new Control[] { logTitle, clearBtn, _logList });

        _diagnosticsModal.Controls.AddRange(new Control[] { adapterCard, logCard });
        _diagnosticsModal.FormClosed += (_, _) =>
        {
            adapterCard.Controls.Remove(_ipCombo);
            adapterCard.Controls.Remove(_diagUriLabel);
            adapterCard.Controls.Remove(_diagPacketsLabel);
            logCard.Controls.Remove(_logList);
        };
        _diagnosticsModal.Show(this);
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
        Color color = connectedToRelay ? LinklyTheme.Emerald : LinklyTheme.Amber;
        _remoteStatusLabel.ForeColor = color;
        _remoteStatusLabel.Text = status;
        _settingsRelayStatusLabel.ForeColor = color;
        _settingsRelayStatusLabel.Text = status;
        if (status.StartsWith("Connected · Remote", StringComparison.Ordinal))
        {
            _connValueLabel.Text = status;
            _connValueLabel.ForeColor = LinklyTheme.Emerald;
            _transportValueLabel.Text = "Worldwide E2E Relay (AES-128-GCM)";
            _sidebarStatusDot.ForeColor = LinklyTheme.Emerald;
            _sidebarStatusLabel.Text = "Connected · Remote";
            _sidebarTransportLabel.Text = "Encrypted Relay";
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
            Size = new Size(440, 224),
            FormBorderStyle = FormBorderStyle.FixedDialog,
            StartPosition = FormStartPosition.CenterParent,
            MaximizeBox = false,
            MinimizeBox = false,
            TopMost = true,
            BackColor = LinklyTheme.ObsidianBg,
            ForeColor = LinklyTheme.TextPrimary
        };
        dialog.HandleCreated += (_, _) => WindowGlassHelper.ApplyBackdrop(dialog, false);
        var msg = new Label
        {
            Text = $"Device: {req.DeviceName}\nRemote IP: {req.RemoteIp}\nCode: {req.Code}\n\nAllow this phone to control this PC remotely?",
            Location = new Point(20, 18),
            Size = new Size(388, 92),
            Font = LinklyTheme.UiFont(9.5f)
        };
        bool approved = false;
        var approveBtn = MakeButton("Approve Device", new Point(20, 126), new Size(188, 38), Color.FromArgb(16, 150, 108), Color.FromArgb(20, 175, 126));
        approveBtn.Click += (_, _) => { approved = true; dialog.Close(); };

        var denyBtn = MakeButton("Deny", new Point(220, 126), new Size(188, 38), LinklyTheme.DangerBg, LinklyTheme.DangerHover);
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
            _remoteCountdownLabel.ForeColor = LinklyTheme.Rose;
            _remoteCountdownLabel.Text = "Expired";
        }
        else
        {
            _remoteCountdownLabel.ForeColor = LinklyTheme.Emerald;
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
        _textAckStatusLabel.ForeColor = LinklyTheme.Amber;
        _textAckStatusLabel.Text = "Pending";

        bool ok = await _tlsServer.SendTextToPhoneAsync(text, 3000);
        if (IsDisposed) return;

        BeginInvoke(() =>
        {
            _sendTextBtn.Enabled = true;
            if (ok)
            {
                _quickTextBox.Text = "";
                _textAckStatusLabel.ForeColor = LinklyTheme.Emerald;
                _textAckStatusLabel.Text = "TEXT_ACK";
                AppendLog("TEXT", "Confirmed TEXT_ACK from phone");
            }
            else
            {
                _textAckStatusLabel.ForeColor = LinklyTheme.Rose;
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
            Size = new Size(430, 190),
            FormBorderStyle = FormBorderStyle.FixedDialog,
            StartPosition = FormStartPosition.CenterParent,
            MaximizeBox = false,
            MinimizeBox = false,
            BackColor = LinklyTheme.ObsidianBg,
            ForeColor = LinklyTheme.TextPrimary
        };
        dialog.HandleCreated += (_, _) => WindowGlassHelper.ApplyBackdrop(dialog, false);

        var msg = new Label
        {
            Text = $"\"{prompt.FileName}\" ({FileTransferManager.FormatBytes(prompt.TotalBytes)}) already exists in Downloads\\Linkly Received. How should it be saved?",
            Location = new Point(20, 18),
            Size = new Size(376, 54),
            Font = LinklyTheme.UiFont(9.5f)
        };

        FileOverwriteChoice chosen = FileOverwriteChoice.Rename;
        var overwriteBtn = MakeButton("Overwrite", new Point(20, 96), new Size(116, 36), LinklyTheme.AccentBlue, LinklyTheme.AccentBlueHover);
        overwriteBtn.Click += (_, _) => { chosen = FileOverwriteChoice.Overwrite; dialog.DialogResult = DialogResult.OK; dialog.Close(); };

        var renameBtn = MakeButton("Auto-Rename", new Point(146, 96), new Size(124, 36), LinklyTheme.GlassFillElevated, LinklyTheme.GlassBorderHover);
        renameBtn.Click += (_, _) => { chosen = FileOverwriteChoice.Rename; dialog.DialogResult = DialogResult.OK; dialog.Close(); };

        var skipBtn = MakeButton("Skip", new Point(280, 96), new Size(112, 36), LinklyTheme.DangerBg, LinklyTheme.DangerHover);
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
        if (!AllowExit && _minimizeToTrayOnClose && e.CloseReason == CloseReason.UserClosing)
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
        _connValueLabel.Text = connected ? $"Connected: {clientLabel}" : "Waiting for Android phone...";
        _connValueLabel.ForeColor = connected ? LinklyTheme.Emerald : LinklyTheme.Amber;

        string friendlyTransport = transport.Contains("ADB", StringComparison.OrdinalIgnoreCase) || transport.Contains("USB", StringComparison.OrdinalIgnoreCase)
            ? "Connected via USB Cable"
            : transport.Contains("Remote", StringComparison.OrdinalIgnoreCase) || transport.Contains("WSS", StringComparison.OrdinalIgnoreCase)
                ? "Worldwide E2E Relay"
                : connected
                    ? "Local Wi-Fi (Encrypted)"
                    : "Ready for encrypted Wi-Fi, USB, or Worldwide link";
        _transportValueLabel.Text = friendlyTransport;

        _sidebarStatusDot.ForeColor = connected ? LinklyTheme.Emerald : LinklyTheme.Amber;
        _sidebarStatusLabel.Text = connected ? clientLabel : "Waiting for phone";
        _sidebarTransportLabel.Text = friendlyTransport;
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
            _fileStatusLabel.ForeColor = LinklyTheme.Rose;
            _fileStatusLabel.Text = $"File Error ({status.FileName}): {status.Error}";
        }
        else if (status.Completed)
        {
            _fileStatusLabel.ForeColor = LinklyTheme.Emerald;
            string sha = status.Sha256Verified ? " [SHA-256 Verified]" : "";
            _fileStatusLabel.Text = $"Done [{status.Direction}]: {status.FileName} ({FileTransferManager.FormatBytes(status.TotalBytes)}){sha}";
        }
        else
        {
            _fileStatusLabel.ForeColor = LinklyTheme.AccentCyan;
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
        _pauseResumeBtn.Text = st?.State == TransferState.Paused ? "Resume" : "Pause";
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
        _penBackendLabel.Text = $"Active Pen Backend: {backendLabel}";
        _penModeBtn.Text = _input.Pen.Mode == PenInjectionMode.MouseFallback
            ? "Pen: Mouse Fallback"
            : "Pen: Windows Ink";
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
        _webcamBadgeLabel.ForeColor = LinklyTheme.Emerald;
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
                _diagPacketsLabel.Text = $"Packets: {total:N0}";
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
        _diagUriLabel.Text = $"Host: {opt.IpAddress}:{TlsPairingServer.ControlPort}\n{_currentUri}";

        using var gen = new QRCodeGenerator();
        using var qrData = gen.CreateQrCode(_currentUri, QRCodeGenerator.ECCLevel.M);
        using var qrCode = new QRCode(qrData);
        var old = _qrBox.Image;
        _qrBox.Image = qrCode.GetGraphic(6, Color.Black, Color.White, true);
        old?.Dispose();
    }

    private static Panel MakeSectionHeading(string title, string subtitle)
    {
        var panel = new Panel { Location = new Point(0, 0), Size = new Size(710, 56), BackColor = Color.Transparent };
        panel.Controls.Add(new Label
        {
            Text = title,
            Font = LinklyTheme.UiFont(17f, FontStyle.Bold),
            ForeColor = LinklyTheme.TextPrimary,
            Location = new Point(0, 0),
            AutoSize = true
        });
        panel.Controls.Add(new Label
        {
            Text = subtitle,
            Font = LinklyTheme.UiFont(9.5f),
            ForeColor = LinklyTheme.TextSecondary,
            Location = new Point(0, 32),
            AutoSize = true
        });
        return panel;
    }

    private static GlassCard MakePhase6PreviewCard(string title, string body, string statusLine)
    {
        var card = new GlassCard
        {
            Location = new Point(0, 68),
            Size = new Size(710, 210),
            Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
        };
        card.Controls.Add(new Label
        {
            Text = title,
            Font = LinklyTheme.UiFont(13f, FontStyle.Bold),
            ForeColor = LinklyTheme.TextPrimary,
            Location = new Point(22, 24),
            AutoSize = true
        });
        card.Controls.Add(new Label
        {
            Text = body,
            Font = LinklyTheme.UiFont(9.5f),
            ForeColor = LinklyTheme.TextSecondary,
            Location = new Point(22, 62),
            Size = new Size(650, 72)
        });
        card.Controls.Add(new Label
        {
            Text = statusLine,
            Font = LinklyTheme.MonoFont(9f, FontStyle.Bold),
            ForeColor = LinklyTheme.AccentCyan,
            Location = new Point(22, 152),
            AutoSize = true
        });
        return card;
    }

    private static GlassActionButton MakeButton(string text, Point loc, Size size, Color normalBg, Color hoverBg)
    {
        return new GlassActionButton
        {
            Text = text,
            Location = loc,
            Size = size,
            NormalColor = normalBg,
            HoverColor = hoverBg,
            BorderTint = ControlPaint.Light(normalBg, 0.25f)
        };
    }

    protected override void Dispose(bool disposing)
    {
        if (disposing)
        {
            _countdownTimer.Dispose();
            _diagnosticsModal?.Dispose();
        }
        base.Dispose(disposing);
    }
}
