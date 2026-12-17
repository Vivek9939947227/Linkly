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

    // Navigation & layout containers
    private readonly Panel _sidebar;
    private readonly Panel _stage;
    private readonly Label _brandTitle;
    private readonly Label _brandSub;
    private readonly List<GlassNavItem> _navItems = new();
    private readonly Panel[] _sectionPanels = new Panel[7];
    private readonly List<Label> _headingTitles = new();
    private readonly List<Label> _headingSubtitles = new();
    private readonly List<Label> _bodyPrimaryLabels = new();
    private readonly List<Label> _bodySecondaryLabels = new();
    private readonly List<Label> _bodyMutedLabels = new();
    private readonly LiquidPillBadge _sidebarStatusBadge;
    private readonly Label _sidebarTransportLabel;

    // Device Connection
    private readonly GlassActionButton _pairLanToggleBtn;
    private readonly GlassActionButton _pairRemoteToggleBtn;
    private readonly Panel _lanQrContainer;
    private readonly Panel _remoteQrContainer;
    private readonly PictureBox _qrBox;
    private readonly PictureBox _remoteQrBox;
    private readonly Label _remoteStatusLabel;
    private readonly Label _remoteCodeLabel;
    private readonly Label _remoteCountdownLabel;
    private readonly GlassActionButton _refreshCodeBtn;
    private readonly LiquidPillBadge _sessionBadge;
    private readonly Label _connValueLabel;
    private readonly Label _transportValueLabel;
    private readonly Label _usbValueLabel;
    private bool _isPhoneConnected;
    private byte? _phoneBatteryPct;
    private bool _phoneCharging;

    // Keyboard & Mouse + Clipboard Sync
    private readonly TextBox _quickTextBox;
    private readonly GlassActionButton _sendTextBtn;
    private readonly GlassActionButton _pushClipboardBtn;
    private readonly LiquidPillBadge _textAckBadge;
    private readonly Label _penBackendLabel;
    private readonly GlassActionButton _penModeBtn;

    // File Sharing
    private readonly Label _fileStatusLabel;
    private readonly LiquidProgressBar _fileProgressBar;
    private readonly ComboBox _fileFilterCombo;
    private readonly ListBox _transferListBox;
    private readonly GlassActionButton _pauseResumeBtn;
    private readonly GlassActionButton _cancelTransferBtn;
    private readonly GlassActionButton _retryTransferBtn;

    // Camera & Microphone
    private readonly LiquidPillBadge _webcamStatusBadge;

    // Settings
    private readonly GlassActionButton _systemThemeBtn;
    private readonly GlassActionButton _lightThemeBtn;
    private readonly GlassActionButton _darkThemeBtn;
    private readonly TextBox _relayUrlBox;
    private readonly GlassActionButton _connectRelayBtn;
    private readonly Label _settingsRelayStatusLabel;
    private readonly ListBox _trustedDevicesList;
    private readonly GlassActionButton _revokeDeviceBtn;
    private readonly ComboBox _backdropCombo;
    private readonly CheckBox _trayChk;
    private readonly CheckBox _autoSyncClipChk;
    private bool _minimizeToTrayOnClose = true;
    private bool _autoSyncClipboard;
    private string _lastPushedClipboardText = "";

    // Advanced Diagnostics state (hidden strictly inside Settings -> Advanced Diagnostics modal)
    private readonly ComboBox _ipCombo;
    private readonly Label _diagUriLabel;
    private readonly Label _diagPacketsLabel;
    private readonly ListBox _logList;
    private Form? _diagnosticsModal;

    private readonly System.Windows.Forms.Timer _countdownTimer;
    private readonly System.Windows.Forms.Timer _clipboardSyncTimer;
    private readonly List<FileTransferStatus> _transfers = new();
    private readonly Stopwatch _webcamWatch = Stopwatch.StartNew();
    private readonly Stopwatch _logThrottleWatch = Stopwatch.StartNew();
    private readonly Dictionary<string, long> _lastLogMsByCat = new(StringComparer.Ordinal);
    private int _webcamWindowFrames;
    private double _webcamFps;
    private long _packetCount;
    private readonly Action<FileOverwritePrompt> _overwritePromptHandler;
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
        Size = new Size(1040, 748);
        MinimumSize = new Size(900, 650);
        StartPosition = FormStartPosition.CenterScreen;
        BackColor = LinklyTheme.BgTop;
        ForeColor = LinklyTheme.TextPrimary;
        Font = LinklyTheme.UiFont(9.5f);
        DoubleBuffered = true;
        AllowDrop = true;
        DragEnter += OnFormDragEnter;
        DragDrop += OnFormDragDrop;

        _overwritePromptHandler = HandleOverwritePrompt;
        _tlsServer.OverwritePromptRequested += _overwritePromptHandler;

        // Diagnostics controls initialized cleanly off-form until modal opens
        _ipCombo = new ComboBox
        {
            DropDownStyle = ComboBoxStyle.DropDownList,
            FlatStyle = FlatStyle.Flat,
            Font = LinklyTheme.MonoFont(8.5f)
        };
        _ipCombo.SelectedIndexChanged += (_, _) => OnSelectedAdapterChanged();
        _diagUriLabel = new Label
        {
            Font = LinklyTheme.MonoFont(8f),
            BackColor = Color.Transparent
        };
        _diagPacketsLabel = new Label
        {
            Text = "Packets: 0",
            Font = LinklyTheme.MonoFont(9f, FontStyle.Bold),
            ForeColor = LinklyTheme.AccentPrimary,
            BackColor = Color.Transparent
        };
        _logList = new ListBox
        {
            Font = LinklyTheme.MonoFont(8.5f),
            BorderStyle = BorderStyle.FixedSingle
        };

        // ---- Slim 210px Fluent NavigationView Rail ----
        _sidebar = new Panel
        {
            Dock = DockStyle.Left,
            Width = 210,
            BackColor = LinklyTheme.SidebarBg,
            Padding = new Padding(12, 16, 12, 14)
        };
        _sidebar.Paint += (_, e) =>
        {
            using var p = new Pen(LinklyTheme.SidebarBorder, 1f);
            e.Graphics.DrawLine(p, _sidebar.Width - 1, 0, _sidebar.Width - 1, _sidebar.Height);
        };

        _brandTitle = new Label
        {
            Text = "Linkly",
            Font = LinklyTheme.UiFont(17f, FontStyle.Bold),
            ForeColor = LinklyTheme.TextPrimary,
            BackColor = Color.Transparent,
            Location = new Point(14, 14),
            AutoSize = true
        };
        _brandSub = new Label
        {
            Text = tlsServer.PcName,
            Font = LinklyTheme.UiFont(8.5f),
            ForeColor = LinklyTheme.TextMuted,
            BackColor = Color.Transparent,
            Location = new Point(15, 42),
            Size = new Size(180, 18)
        };

        var sidebarStatusCard = new GlassCard
        {
            Location = new Point(12, 68),
            Size = new Size(186, 62),
            CornerRadius = 8
        };
        _sidebarStatusBadge = new LiquidPillBadge
        {
            Text = "Phone · Ready",
            DotColor = LinklyTheme.Amber,
            Location = new Point(8, 8),
            Size = new Size(170, 26)
        };
        _sidebarTransportLabel = new Label
        {
            Text = "Ready on Wi-Fi",
            Font = LinklyTheme.UiFont(8f),
            ForeColor = LinklyTheme.TextSecondary,
            BackColor = Color.Transparent,
            Location = new Point(12, 38),
            Size = new Size(164, 16)
        };
        sidebarStatusCard.Controls.AddRange(new Control[] { _sidebarStatusBadge, _sidebarTransportLabel });

        (string label, FluentNavIcon icon)[] navDefs =
        {
            ("Connection", FluentNavIcon.Connection),
            ("Keyboard & Mouse", FluentNavIcon.Keyboard),
            ("File Sharing", FluentNavIcon.FileShare),
            ("Remote Control", FluentNavIcon.Remote),
            ("Second Screen", FluentNavIcon.Screen),
            ("Camera & Mic", FluentNavIcon.Camera),
            ("Settings", FluentNavIcon.Settings)
        };

        int navTop = 146;
        for (int i = 0; i < navDefs.Length; i++)
        {
            var section = (DashboardSection)i;
            var item = new GlassNavItem(navDefs[i].label, navDefs[i].icon)
            {
                Location = new Point(12, navTop + i * 42),
                Size = new Size(186, 38),
                Selected = i == 0
            };
            item.Click += (_, _) => SelectSection(section);
            _navItems.Add(item);
            _sidebar.Controls.Add(item);
        }

        _sidebar.Controls.AddRange(new Control[] { _brandTitle, _brandSub, sidebarStatusCard });

        // ---- Main Fluent Mica Stage ----
        _stage = new Panel
        {
            Dock = DockStyle.Fill,
            BackColor = LinklyTheme.BgTop,
            Padding = new Padding(28, 22, 28, 22)
        };
        _stage.Paint += (_, e) => LinklyTheme.PaintAuroraBackdrop(e.Graphics, _stage.ClientRectangle);

        for (int i = 0; i < _sectionPanels.Length; i++)
        {
            _sectionPanels[i] = new Panel
            {
                Dock = DockStyle.Fill,
                BackColor = Color.Transparent,
                Visible = i == 0,
                AutoScroll = true
            };
            _stage.Controls.Add(_sectionPanels[i]);
        }

        // =========================================================================
        // SECTION 0: DEVICE CONNECTION (Calm Fluent Home — zero jargon)
        // =========================================================================
        var connHeader = MakeSectionHeading("Connect Your Phone", "Pair once to type, draw, share files, and control playback smoothly.");

        var pairModeRow = new Panel { Location = new Point(0, 64), Size = new Size(760, 42), BackColor = Color.Transparent };
        _pairLanToggleBtn = MakeCapsuleButton("Nearby (Wi-Fi or USB)", new Point(0, 2), new Size(186, 34), isPrimary: true);
        _pairLanToggleBtn.Click += (_, _) => SwitchPairingTab(showRemote: false);
        _pairRemoteToggleBtn = MakeCapsuleButton("Connect Worldwide", new Point(194, 2), new Size(168, 34));
        _pairRemoteToggleBtn.Click += (_, _) => SwitchPairingTab(showRemote: true);
        pairModeRow.Controls.AddRange(new Control[] { _pairLanToggleBtn, _pairRemoteToggleBtn });

        var qrGlassCard = new GlassCard
        {
            Location = new Point(0, 114),
            Size = new Size(760, 326),
            CornerRadius = 10,
            Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
        };

        _lanQrContainer = new Panel { Dock = DockStyle.Fill, BackColor = Color.Transparent, Padding = new Padding(22) };
        var qrFrame = new Panel
        {
            Location = new Point(24, 24),
            Size = new Size(236, 236),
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

        var lanCardTitle = MakePrimaryLabel("Quick Pairing", 14f, FontStyle.Bold, new Point(288, 28));
        var lanFriendlyHint = MakeSecondaryLabel(
            "Open Linkly on your phone, tap Pair PC, and scan this QR code. Plugging in a USB cable also connects automatically.",
            9.5f,
            new Point(288, 62),
            new Size(430, 56));

        var copyLinkBtn = MakeCapsuleButton("Copy Pairing Link", new Point(288, 138), new Size(180, 36), isPrimary: true);
        copyLinkBtn.Click += (_, _) =>
        {
            if (!string.IsNullOrEmpty(_currentUri))
            {
                Clipboard.SetText(_currentUri);
                copyLinkBtn.Text = "Pairing Link Copied";
                AppendLog("PAIR", "Copied pairing link to clipboard");
            }
        };
        var dropHint = MakeMutedLabel(
            "Tip: Drop any file onto this window to send it directly to your phone.",
            8.5f,
            new Point(288, 194),
            new Size(430, 38));

        _lanQrContainer.Controls.AddRange(new Control[] { qrFrame, lanCardTitle, lanFriendlyHint, copyLinkBtn, dropHint });

        _remoteQrContainer = new Panel { Dock = DockStyle.Fill, BackColor = Color.Transparent, Visible = false };
        var remoteQrFrame = new Panel
        {
            Location = new Point(24, 24),
            Size = new Size(220, 220),
            BackColor = Color.White,
            Padding = new Padding(10)
        };
        _remoteQrBox = new PictureBox { Dock = DockStyle.Fill, SizeMode = PictureBoxSizeMode.Zoom, BackColor = Color.White };
        remoteQrFrame.Controls.Add(_remoteQrBox);

        var remoteTitle = MakePrimaryLabel("One-Time Remote Code", 14f, FontStyle.Bold, new Point(272, 26));
        _remoteStatusLabel = new Label
        {
            Text = string.IsNullOrWhiteSpace(_remoteRelay.RelayUrl)
                ? "Add your Remote Server address in Settings to pair from anywhere."
                : "Connecting to remote service...",
            Font = LinklyTheme.UiFont(9f),
            ForeColor = LinklyTheme.Amber,
            BackColor = Color.Transparent,
            Location = new Point(272, 58),
            Size = new Size(440, 36)
        };
        _remoteCodeLabel = new Label
        {
            Text = "---- ----",
            Font = LinklyTheme.MonoFont(20f, FontStyle.Bold),
            ForeColor = LinklyTheme.TextPrimary,
            BackColor = Color.Transparent,
            Location = new Point(270, 102),
            Size = new Size(216, 36)
        };
        _bodyPrimaryLabels.Add(_remoteCodeLabel);
        _remoteCountdownLabel = new Label
        {
            Text = "--:--",
            Font = LinklyTheme.MonoFont(10f, FontStyle.Bold),
            ForeColor = LinklyTheme.TextSecondary,
            BackColor = Color.Transparent,
            Location = new Point(496, 110),
            Size = new Size(80, 22)
        };
        _bodySecondaryLabels.Add(_remoteCountdownLabel);

        _refreshCodeBtn = MakeCapsuleButton("New Code", new Point(272, 152), new Size(118, 34));
        _refreshCodeBtn.Click += (_, _) => _remoteRelay.RefreshPairingCode();

        var copyRemoteBtn = MakeCapsuleButton("Copy Remote Link", new Point(400, 152), new Size(162, 34), isPrimary: true);
        copyRemoteBtn.Click += (_, _) =>
        {
            if (!string.IsNullOrEmpty(_currentRemoteUri))
            {
                Clipboard.SetText(_currentRemoteUri);
                copyRemoteBtn.Text = "Remote Link Copied";
                AppendLog("REMOTE", "Copied remote pairing link to clipboard");
            }
        };
        var goRelaySettingsBtn = MakeCapsuleButton("Remote Settings", new Point(272, 198), new Size(144, 34));
        goRelaySettingsBtn.Click += (_, _) => SelectSection(DashboardSection.Settings);

        _remoteQrContainer.Controls.AddRange(new Control[]
        {
            remoteQrFrame, remoteTitle, _remoteStatusLabel, _remoteCodeLabel,
            _remoteCountdownLabel, _refreshCodeBtn, copyRemoteBtn, goRelaySettingsBtn
        });

        qrGlassCard.Controls.AddRange(new Control[] { _lanQrContainer, _remoteQrContainer });

        var activeStatusCard = new GlassCard
        {
            Location = new Point(0, 454),
            Size = new Size(760, 154),
            CornerRadius = 10,
            Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
        };
        _sessionBadge = new LiquidPillBadge
        {
            Text = "Phone · Ready to connect",
            DotColor = LinklyTheme.Amber,
            Location = new Point(20, 16),
            Size = new Size(256, 28)
        };
        _connValueLabel = new Label
        {
            Text = "Ready for your phone",
            Font = LinklyTheme.UiFont(12.5f, FontStyle.Bold),
            ForeColor = LinklyTheme.TextPrimary,
            BackColor = Color.Transparent,
            Location = new Point(20, 52),
            Size = new Size(490, 24)
        };
        _bodyPrimaryLabels.Add(_connValueLabel);
        _transportValueLabel = MakeSecondaryLabel("Connect over Wi-Fi, USB cable, or Worldwide", 9.5f, new Point(20, 82), new Size(490, 22));
        _usbValueLabel = MakeMutedLabel(initialUsb, 8.5f, new Point(20, 108), new Size(490, 20));
        var releaseAllConnBtn = MakeCapsuleButton("Release Held Keys", new Point(564, 58), new Size(172, 36), isDanger: true);
        releaseAllConnBtn.Anchor = AnchorStyles.Top | AnchorStyles.Right;
        releaseAllConnBtn.Click += (_, _) =>
        {
            _input.ReleaseAll();
            AppendLog("CTRL", "Released all held pen/mouse/keyboard states");
        };
        activeStatusCard.Controls.AddRange(new Control[] { _sessionBadge, _connValueLabel, _transportValueLabel, _usbValueLabel, releaseAllConnBtn });

        _sectionPanels[(int)DashboardSection.Connection].Controls.AddRange(new Control[] { connHeader, pairModeRow, qrGlassCard, activeStatusCard });

        // =========================================================================
        // SECTION 1: KEYBOARD & MOUSE + PC -> PHONE CLIPBOARD SYNC
        // =========================================================================
        var kmHeader = MakeSectionHeading("Keyboard & Mouse", "Send text or PC clipboard content directly to your phone");

        var textCard = new GlassCard
        {
            Location = new Point(0, 68),
            Size = new Size(760, 160),
            CornerRadius = 10,
            Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
        };
        var textTitle = MakePrimaryLabel("Send Text & Clipboard to Phone", 11f, FontStyle.Bold, new Point(20, 16));
        var textSub = MakeSecondaryLabel("Typed text clears automatically once your phone confirms delivery.", 8.5f, new Point(20, 40), new Size(560, 18));
        _quickTextBox = new TextBox
        {
            Location = new Point(20, 72),
            Size = new Size(372, 30),
            BackColor = LinklyTheme.GlassInputBg,
            ForeColor = LinklyTheme.TextPrimary,
            BorderStyle = BorderStyle.FixedSingle,
            Font = LinklyTheme.UiFont(10f),
            PlaceholderText = "Type text to send to your phone..."
        };
        _quickTextBox.KeyDown += (_, e) =>
        {
            if (e.KeyCode == Keys.Enter)
            {
                e.SuppressKeyPress = true;
                _ = SendConfirmedTextAsync();
            }
        };
        _sendTextBtn = MakeCapsuleButton("Send Text", new Point(404, 68), new Size(108, 34), isPrimary: true);
        _sendTextBtn.Click += (_, _) => _ = SendConfirmedTextAsync();

        _pushClipboardBtn = MakeCapsuleButton("Send PC Clipboard", new Point(520, 68), new Size(148, 34));
        _pushClipboardBtn.Click += (_, _) => _ = PushPcClipboardToPhoneAsync();

        _textAckBadge = new LiquidPillBadge
        {
            Text = "Ready",
            DotColor = LinklyTheme.TextMuted,
            Location = new Point(20, 114),
            Size = new Size(180, 28)
        };
        textCard.Controls.AddRange(new Control[] { textTitle, textSub, _quickTextBox, _sendTextBtn, _pushClipboardBtn, _textAckBadge });

        var inputCard = new GlassCard
        {
            Location = new Point(0, 244),
            Size = new Size(760, 152),
            CornerRadius = 10,
            Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
        };
        var inputTitle = MakePrimaryLabel("Stylus & Pointer Controls", 11f, FontStyle.Bold, new Point(20, 16));
        _penBackendLabel = new Label
        {
            Text = $"Stylus Mode: {_input.Pen.ActiveBackendLabel}",
            Font = LinklyTheme.UiFont(9.5f),
            ForeColor = LinklyTheme.Emerald,
            BackColor = Color.Transparent,
            Location = new Point(20, 46),
            Size = new Size(460, 22)
        };
        _penModeBtn = MakeCapsuleButton("Pen Mode: Windows Ink", new Point(20, 86), new Size(206, 36), isPrimary: true);
        _penModeBtn.Click += (_, _) => TogglePenMode();

        var releaseKmBtn = MakeCapsuleButton("Release Held Keys", new Point(238, 86), new Size(176, 36), isDanger: true);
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
        var filesHeader = MakeSectionHeading("File Sharing", "Transfer files between your phone and Downloads\\Linkly Received");

        var filesTopCard = new GlassCard
        {
            Location = new Point(0, 68),
            Size = new Size(760, 130),
            CornerRadius = 10,
            Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
        };
        var sendFileBtn = MakeCapsuleButton("Send File to Phone...", new Point(20, 16), new Size(188, 36), isPrimary: true);
        sendFileBtn.Click += (_, _) => PickAndSendFiles();

        var openFolderBtn = MakeCapsuleButton("Open Received Folder", new Point(220, 16), new Size(184, 36));
        openFolderBtn.Click += (_, _) => OpenReceivedFolder();

        _fileStatusLabel = new Label
        {
            Text = "Ready — drag and drop files anywhere onto this window",
            Font = LinklyTheme.UiFont(9f),
            ForeColor = LinklyTheme.AccentPrimary,
            BackColor = Color.Transparent,
            Location = new Point(20, 68),
            Size = new Size(710, 20)
        };
        _fileProgressBar = new LiquidProgressBar
        {
            Location = new Point(20, 96),
            Size = new Size(716, 8),
            Value = 0,
            Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
        };
        filesTopCard.Controls.AddRange(new Control[] { sendFileBtn, openFolderBtn, _fileStatusLabel, _fileProgressBar });

        var filesListCard = new GlassCard
        {
            Location = new Point(0, 214),
            Size = new Size(760, 424),
            CornerRadius = 10,
            Anchor = AnchorStyles.Top | AnchorStyles.Bottom | AnchorStyles.Left | AnchorStyles.Right
        };
        _fileFilterCombo = new ComboBox
        {
            Location = new Point(20, 16),
            Size = new Size(140, 28),
            DropDownStyle = ComboBoxStyle.DropDownList,
            BackColor = LinklyTheme.GlassInputBg,
            ForeColor = LinklyTheme.TextPrimary,
            FlatStyle = FlatStyle.Flat
        };
        _fileFilterCombo.Items.AddRange(new object[] { "All", "Received", "Sent", "History" });
        _fileFilterCombo.SelectedIndex = 0;
        _fileFilterCombo.SelectedIndexChanged += (_, _) => RefreshTransferList();

        _pauseResumeBtn = MakeCapsuleButton("Pause", new Point(172, 14), new Size(92, 30));
        _pauseResumeBtn.Click += (_, _) => ToggleSelectedTransferPause();

        _cancelTransferBtn = MakeCapsuleButton("Cancel", new Point(274, 14), new Size(92, 30), isDanger: true);
        _cancelTransferBtn.Click += (_, _) => CancelSelectedTransfer();

        _retryTransferBtn = MakeCapsuleButton("Retry", new Point(376, 14), new Size(92, 30), isPrimary: true);
        _retryTransferBtn.Click += (_, _) => RetrySelectedTransfer();

        _transferListBox = new ListBox
        {
            Location = new Point(20, 58),
            Size = new Size(716, 344),
            BackColor = LinklyTheme.GlassInputBg,
            ForeColor = LinklyTheme.TextPrimary,
            Font = LinklyTheme.UiFont(9f),
            BorderStyle = BorderStyle.FixedSingle,
            Anchor = AnchorStyles.Top | AnchorStyles.Bottom | AnchorStyles.Left | AnchorStyles.Right
        };
        _transferListBox.SelectedIndexChanged += (_, _) => OnTransferSelectionChanged();
        filesListCard.Controls.AddRange(new Control[] { _fileFilterCombo, _pauseResumeBtn, _cancelTransferBtn, _retryTransferBtn, _transferListBox });

        _sectionPanels[(int)DashboardSection.FileSharing].Controls.AddRange(new Control[] { filesHeader, filesTopCard, filesListCard });

        // =========================================================================
        // SECTION 3: REMOTE CONTROL
        // =========================================================================
        var rcHeader = MakeSectionHeading("Remote Control", "View and interact with your PC display directly from your phone");
        var rcCard = MakeRoadmapCard(
            "COMING SOON",
            "Live Remote Desktop View",
            "Low-latency screen viewing and touch control are coming in the next update. Media playback, lock PC, keyboard, trackpad, stylus, webcam, and file transfers are live today.");
        _sectionPanels[(int)DashboardSection.RemoteControl].Controls.AddRange(new Control[] { rcHeader, rcCard });

        // =========================================================================
        // SECTION 4: SECOND SCREEN
        // =========================================================================
        var ssHeader = MakeSectionHeading("Second Screen", "Extend your Windows desktop onto your phone or tablet");
        var ssCard = MakeRoadmapCard(
            "UPCOMING",
            "Wireless Second Display",
            "Extended wireless monitor support is planned once the Windows display extension driver is bundled cleanly with Linkly.");
        _sectionPanels[(int)DashboardSection.SecondScreen].Controls.AddRange(new Control[] { ssHeader, ssCard });

        // =========================================================================
        // SECTION 5: CAMERA & MICROPHONE
        // =========================================================================
        var camHeader = MakeSectionHeading("Camera & Microphone", "Use your phone camera smoothly in video calls and streaming apps");
        var camCard = new GlassCard
        {
            Location = new Point(0, 68),
            Size = new Size(760, 190),
            CornerRadius = 10,
            Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
        };
        var camTitle = MakePrimaryLabel("Phone Camera Preview", 12.5f, FontStyle.Bold, new Point(20, 18));
        _webcamStatusBadge = new LiquidPillBadge
        {
            Text = "Idle — open Webcam on your phone to start",
            DotColor = LinklyTheme.TextMuted,
            Location = new Point(20, 52),
            Size = new Size(420, 28)
        };
        var openWebcamBtn = MakeCapsuleButton("Open Virtual Webcam Preview", new Point(20, 100), new Size(248, 38), isPrimary: true);
        openWebcamBtn.Click += (_, _) => _openWebcamAction();

        camCard.Controls.AddRange(new Control[] { camTitle, _webcamStatusBadge, openWebcamBtn });
        _sectionPanels[(int)DashboardSection.CameraMic].Controls.AddRange(new Control[] { camHeader, camCard });

        // =========================================================================
        // SECTION 6: SETTINGS (Windows 11 Settings-Style 64px Grouped Rows)
        // =========================================================================
        var setHeader = MakeSectionHeading("Settings", "Customize Windows 11 appearance, clipboard sync, remote access, and diagnostics");

        var themeRow = new GlassCard
        {
            Location = new Point(0, 68),
            Size = new Size(760, 74),
            CornerRadius = 10,
            Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
        };
        themeRow.Controls.Add(MakePrimaryLabel("Appearance Theme", 10.5f, FontStyle.Bold, new Point(20, 14)));
        themeRow.Controls.Add(MakeSecondaryLabel("Follow Windows Light/Dark or pick manually", 8.5f, new Point(20, 38), new Size(340, 20)));
        _systemThemeBtn = MakeCapsuleButton("System", new Point(458, 19), new Size(88, 34), isPrimary: true);
        _systemThemeBtn.Anchor = AnchorStyles.Top | AnchorStyles.Right;
        _systemThemeBtn.Click += (_, _) => ApplyTheme(LinklyThemeMode.System);
        _lightThemeBtn = MakeCapsuleButton("Light", new Point(554, 19), new Size(88, 34));
        _lightThemeBtn.Anchor = AnchorStyles.Top | AnchorStyles.Right;
        _lightThemeBtn.Click += (_, _) => ApplyTheme(LinklyThemeMode.Light);
        _darkThemeBtn = MakeCapsuleButton("Dark", new Point(650, 19), new Size(88, 34));
        _darkThemeBtn.Anchor = AnchorStyles.Top | AnchorStyles.Right;
        _darkThemeBtn.Click += (_, _) => ApplyTheme(LinklyThemeMode.Dark);
        themeRow.Controls.AddRange(new Control[] { _systemThemeBtn, _lightThemeBtn, _darkThemeBtn });

        var clipSyncRow = new GlassCard
        {
            Location = new Point(0, 152),
            Size = new Size(760, 64),
            CornerRadius = 10,
            Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
        };
        clipSyncRow.Controls.Add(MakePrimaryLabel("Universal Clipboard Sync", 10.5f, FontStyle.Bold, new Point(20, 12)));
        clipSyncRow.Controls.Add(MakeSecondaryLabel("Automatically copy new PC text onto your phone clipboard", 8.5f, new Point(20, 36), new Size(440, 18)));
        _autoSyncClipChk = new CheckBox
        {
            Text = "Auto-sync",
            Checked = false,
            ForeColor = LinklyTheme.TextPrimary,
            BackColor = Color.Transparent,
            Font = LinklyTheme.UiFont(9f, FontStyle.Bold),
            Location = new Point(628, 20),
            Anchor = AnchorStyles.Top | AnchorStyles.Right,
            AutoSize = true
        };
        _autoSyncClipChk.CheckedChanged += (_, _) => _autoSyncClipboard = _autoSyncClipChk.Checked;
        clipSyncRow.Controls.Add(_autoSyncClipChk);

        var relaySettingsCard = new GlassCard
        {
            Location = new Point(0, 226),
            Size = new Size(760, 240),
            CornerRadius = 10,
            Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
        };
        var relayLbl = MakePrimaryLabel("Worldwide Remote Server", 10.5f, FontStyle.Bold, new Point(20, 16));
        _relayUrlBox = new TextBox
        {
            Location = new Point(20, 46),
            Size = new Size(582, 28),
            BackColor = LinklyTheme.GlassInputBg,
            ForeColor = LinklyTheme.TextPrimary,
            BorderStyle = BorderStyle.FixedSingle,
            PlaceholderText = "Enter your remote server URL...",
            Text = _remoteRelay.RelayUrl
        };
        _connectRelayBtn = MakeCapsuleButton("Connect", new Point(614, 44), new Size(124, 30), isPrimary: true);
        _connectRelayBtn.Click += (_, _) => _remoteRelay.ConfigureAndConnect(_relayUrlBox.Text);

        _settingsRelayStatusLabel = new Label
        {
            Text = string.IsNullOrWhiteSpace(_remoteRelay.RelayUrl) ? "Not configured" : "Connecting...",
            Font = LinklyTheme.UiFont(8.5f),
            ForeColor = LinklyTheme.Amber,
            BackColor = Color.Transparent,
            Location = new Point(20, 78),
            Size = new Size(710, 20)
        };
        var trustedLbl = MakeSecondaryLabel("Authorized Devices", 9.5f, new Point(20, 102), new Size(260, 20));
        trustedLbl.Font = LinklyTheme.UiFont(9.5f, FontStyle.Bold);
        _trustedDevicesList = new ListBox
        {
            Location = new Point(20, 126),
            Size = new Size(582, 96),
            BackColor = LinklyTheme.GlassInputBg,
            ForeColor = LinklyTheme.TextPrimary,
            Font = LinklyTheme.UiFont(9f),
            BorderStyle = BorderStyle.FixedSingle
        };
        _revokeDeviceBtn = MakeCapsuleButton("Remove", new Point(614, 126), new Size(124, 34), isDanger: true);
        _revokeDeviceBtn.Click += (_, _) => RevokeSelectedRemoteDevice();

        relaySettingsCard.Controls.AddRange(new Control[]
        {
            relayLbl, _relayUrlBox, _connectRelayBtn, _settingsRelayStatusLabel,
            trustedLbl, _trustedDevicesList, _revokeDeviceBtn
        });

        var prefsCard = new GlassCard
        {
            Location = new Point(0, 476),
            Size = new Size(760, 152),
            CornerRadius = 10,
            Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
        };
        var backdropLbl = MakePrimaryLabel(
            WindowGlassHelper.IsWindows11OrNewer ? "Window Material" : "Surface Style",
            10f,
            FontStyle.Bold,
            new Point(20, 18));
        _backdropCombo = new ComboBox
        {
            Location = new Point(518, 16),
            Size = new Size(220, 26),
            DropDownStyle = ComboBoxStyle.DropDownList,
            BackColor = LinklyTheme.GlassInputBg,
            ForeColor = LinklyTheme.TextPrimary,
            FlatStyle = FlatStyle.Flat,
            Anchor = AnchorStyles.Top | AnchorStyles.Right
        };
        _backdropCombo.Items.AddRange(new object[] { "Mica (Default)", "Acrylic", "Mica Alt" });
        _backdropCombo.SelectedIndex = 0;
        _backdropCombo.SelectedIndexChanged += (_, _) => WindowGlassHelper.ApplyBackdrop(this, _backdropCombo.SelectedIndex);

        _trayChk = new CheckBox
        {
            Text = "Minimize to System Tray when closing window",
            Checked = _minimizeToTrayOnClose,
            ForeColor = LinklyTheme.TextPrimary,
            BackColor = Color.Transparent,
            Font = LinklyTheme.UiFont(9f),
            Location = new Point(20, 56),
            AutoSize = true
        };
        _trayChk.CheckedChanged += (_, _) => _minimizeToTrayOnClose = _trayChk.Checked;

        var openDiagBtn = MakeCapsuleButton("Advanced Diagnostics  ›", new Point(20, 96), new Size(232, 36));
        openDiagBtn.Click += (_, _) => OpenDiagnosticsModal();
        var diagDesc = MakeMutedLabel(
            "Network adapters, ports, security fingerprint, and packet telemetry.",
            8.5f,
            new Point(266, 102),
            new Size(460, 28));

        prefsCard.Controls.AddRange(new Control[] { backdropLbl, _backdropCombo, _trayChk, openDiagBtn, diagDesc });

        _sectionPanels[(int)DashboardSection.Settings].Controls.AddRange(new Control[] { setHeader, themeRow, clipSyncRow, relaySettingsCard, prefsCard });

        Controls.Add(_stage);
        Controls.Add(_sidebar);

        _countdownTimer = new System.Windows.Forms.Timer { Interval = 1000 };
        _countdownTimer.Tick += (_, _) => RefreshCountdownLabel();
        _countdownTimer.Start();

        _clipboardSyncTimer = new System.Windows.Forms.Timer { Interval = 900 };
        _clipboardSyncTimer.Tick += (_, _) => PollPcClipboardForAutoSync();
        _clipboardSyncTimer.Start();

        _transfers.AddRange(_tlsServer.TransferHistory);
        RefreshTransferList();
        RefreshTrustedDevices(_remoteRelay.TrustedDevices);
        LoadAdapters();
        UpdatePenBackend(_input.Pen.ActiveBackendLabel);
        ApplyTheme(LinklyThemeMode.System);
        AppendLog("READY", $"Agent ready · Pen mode: {_input.Pen.ActiveBackendLabel}");
    }

    protected override void OnHandleCreated(EventArgs e)
    {
        base.OnHandleCreated(e);
        WindowGlassHelper.ApplyBackdrop(this, _backdropCombo.SelectedIndex);
    }

    private void ApplyTheme(LinklyThemeMode mode)
    {
        LinklyTheme.SetTheme(mode);

        BackColor = LinklyTheme.BgTop;
        ForeColor = LinklyTheme.TextPrimary;
        _sidebar.BackColor = LinklyTheme.SidebarBg;
        _stage.BackColor = LinklyTheme.BgTop;
        _brandTitle.ForeColor = LinklyTheme.TextPrimary;
        _brandSub.ForeColor = LinklyTheme.TextMuted;
        _sidebarTransportLabel.ForeColor = LinklyTheme.TextSecondary;
        _trayChk.ForeColor = LinklyTheme.TextPrimary;
        _autoSyncClipChk.ForeColor = LinklyTheme.TextPrimary;

        foreach (var l in _headingTitles) l.ForeColor = LinklyTheme.TextPrimary;
        foreach (var l in _headingSubtitles) l.ForeColor = LinklyTheme.TextSecondary;
        foreach (var l in _bodyPrimaryLabels) l.ForeColor = LinklyTheme.TextPrimary;
        foreach (var l in _bodySecondaryLabels) l.ForeColor = LinklyTheme.TextSecondary;
        foreach (var l in _bodyMutedLabels) l.ForeColor = LinklyTheme.TextMuted;

        foreach (var box in new Control[] { _quickTextBox, _relayUrlBox, _fileFilterCombo, _transferListBox, _trustedDevicesList, _backdropCombo, _ipCombo, _logList })
        {
            box.BackColor = LinklyTheme.GlassInputBg;
            box.ForeColor = LinklyTheme.TextPrimary;
        }

        _systemThemeBtn.IsPrimaryAccent = mode == LinklyThemeMode.System;
        _lightThemeBtn.IsPrimaryAccent = mode == LinklyThemeMode.Light;
        _darkThemeBtn.IsPrimaryAccent = mode == LinklyThemeMode.Dark;

        if (IsHandleCreated)
        {
            WindowGlassHelper.ApplyBackdrop(this, _backdropCombo.SelectedIndex);
        }

        Invalidate(true);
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
        _pairLanToggleBtn.IsPrimaryAccent = !showRemote;
        _pairRemoteToggleBtn.IsPrimaryAccent = showRemote;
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
            Text = "Linkly — Advanced Diagnostics",
            Size = new Size(700, 580),
            MinimumSize = new Size(580, 480),
            StartPosition = FormStartPosition.CenterParent,
            BackColor = LinklyTheme.BgTop,
            ForeColor = LinklyTheme.TextPrimary,
            Font = LinklyTheme.UiFont(9f)
        };
        _diagnosticsModal.HandleCreated += (_, _) => WindowGlassHelper.ApplyBackdrop(_diagnosticsModal, 0);
        _diagnosticsModal.Paint += (_, e) => LinklyTheme.PaintAuroraBackdrop(e.Graphics, _diagnosticsModal.ClientRectangle);

        var adapterCard = new GlassCard
        {
            Location = new Point(18, 18),
            Size = new Size(648, 212),
            CornerRadius = 10,
            Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
        };
        var ipHeader = new Label
        {
            Text = "Network Adapter IP (WSL & Virtual Adapters Filtered)",
            Font = LinklyTheme.UiFont(9f, FontStyle.Bold),
            ForeColor = LinklyTheme.AccentPrimary,
            BackColor = Color.Transparent,
            Location = new Point(18, 14),
            AutoSize = true
        };
        _ipCombo.Location = new Point(18, 42);
        _ipCombo.Size = new Size(346, 28);
        _ipCombo.BackColor = LinklyTheme.GlassInputBg;
        _ipCombo.ForeColor = LinklyTheme.TextPrimary;

        var refreshIpBtn = MakeCapsuleButton("Refresh IPs", new Point(374, 40), new Size(108, 30));
        refreshIpBtn.Click += (_, _) => LoadAdapters();

        _diagPacketsLabel.Location = new Point(490, 44);
        _diagPacketsLabel.Size = new Size(140, 22);
        _diagPacketsLabel.TextAlign = ContentAlignment.MiddleRight;

        _diagUriLabel.Location = new Point(18, 82);
        _diagUriLabel.Size = new Size(612, 44);
        _diagUriLabel.ForeColor = LinklyTheme.TextSecondary;

        var pinLabel = new Label
        {
            Text = $"TLS SHA-256 Pin: {_tlsServer.FingerprintSha256Hex[..32]}\n                 {_tlsServer.FingerprintSha256Hex[32..]}",
            Location = new Point(18, 130),
            Size = new Size(460, 36),
            Font = LinklyTheme.MonoFont(8f),
            ForeColor = LinklyTheme.TextMuted,
            BackColor = Color.Transparent
        };

        var copyBtn = MakeCapsuleButton("Copy Pairing URI", new Point(488, 134), new Size(142, 34), isPrimary: true);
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
            BackColor = Color.Transparent,
            Location = new Point(18, 176),
            Size = new Size(612, 20)
        };

        adapterCard.Controls.AddRange(new Control[] { ipHeader, _ipCombo, refreshIpBtn, _diagPacketsLabel, _diagUriLabel, pinLabel, copyBtn, portInfo });

        var logCard = new GlassCard
        {
            Location = new Point(18, 244),
            Size = new Size(648, 276),
            CornerRadius = 10,
            Anchor = AnchorStyles.Top | AnchorStyles.Bottom | AnchorStyles.Left | AnchorStyles.Right
        };
        var logTitle = new Label
        {
            Text = "Live Packet & Protocol Log",
            Font = LinklyTheme.UiFont(9f, FontStyle.Bold),
            ForeColor = LinklyTheme.TextSecondary,
            BackColor = Color.Transparent,
            Location = new Point(18, 16),
            AutoSize = true
        };
        var clearBtn = MakeCapsuleButton("Clear Log", new Point(536, 10), new Size(94, 28));
        clearBtn.Anchor = AnchorStyles.Top | AnchorStyles.Right;
        clearBtn.Click += (_, _) => _logList.Items.Clear();

        _logList.Location = new Point(18, 46);
        _logList.Size = new Size(612, 214);
        _logList.BackColor = LinklyTheme.GlassInputBg;
        _logList.ForeColor = LinklyTheme.TextPrimary;
        _logList.Anchor = AnchorStyles.Top | AnchorStyles.Bottom | AnchorStyles.Left | AnchorStyles.Right;
        logCard.Controls.AddRange(new Control[] { logTitle, clearBtn, _logList });

        _diagnosticsModal.Controls.AddRange(new Control[] { adapterCard, logCard });
        _diagnosticsModal.FormClosed += (_, _) =>
        {
            adapterCard.Controls.Remove(_ipCombo);
            adapterCard.Controls.Remove(_diagUriLabel);
            adapterCard.Controls.Remove(_diagPacketsLabel);
            logCard.Controls.Remove(_logList);
            _diagnosticsModal = null;
        };
        _diagnosticsModal.Show(this);
    }

    public void UpdatePhoneBattery(byte percent, bool isCharging)
    {
        if (IsDisposed) return;
        if (InvokeRequired)
        {
            if (!IsHandleCreated) return;
            BeginInvoke(() => UpdatePhoneBattery(percent, isCharging));
            return;
        }
        _phoneBatteryPct = percent;
        _phoneCharging = isCharging;
        RefreshBatteryStatusPills();
    }

    private void RefreshBatteryStatusPills()
    {
        if (!_isPhoneConnected)
        {
            _sessionBadge.DotColor = LinklyTheme.Amber;
            _sessionBadge.Text = "Phone · Ready to connect";
            _sessionBadge.Invalidate();
            _sidebarStatusBadge.DotColor = LinklyTheme.Amber;
            _sidebarStatusBadge.Text = "Phone · Ready";
            _sidebarStatusBadge.Invalidate();
            return;
        }

        string pillText = _phoneBatteryPct is { } pct
            ? (_phoneCharging ? $"Phone · {pct}% Charging · Connected" : $"Phone · {pct}% · Connected")
            : "Phone · Connected";
        string railText = _phoneBatteryPct is { } rPct
            ? (_phoneCharging ? $"Phone · {rPct}% Chg" : $"Phone · {rPct}%")
            : "Phone · Connected";

        _sessionBadge.DotColor = LinklyTheme.Emerald;
        _sessionBadge.Text = pillText;
        _sessionBadge.Invalidate();

        _sidebarStatusBadge.DotColor = LinklyTheme.Emerald;
        _sidebarStatusBadge.Text = railText;
        _sidebarStatusBadge.Invalidate();
    }

    private void PollPcClipboardForAutoSync()
    {
        if (!_autoSyncClipboard || !_isPhoneConnected) return;
        try
        {
            if (!Clipboard.ContainsText()) return;
            string current = Clipboard.GetText();
            if (string.IsNullOrWhiteSpace(current) || current == _lastPushedClipboardText || current.Length > 16000) return;
            _lastPushedClipboardText = current;
            _ = _tlsServer.SendClipboardTextToPhoneAsync(current);
        }
        catch
        {
        }
    }

    private async Task PushPcClipboardToPhoneAsync()
    {
        string text = "";
        try
        {
            if (Clipboard.ContainsText()) text = Clipboard.GetText();
        }
        catch
        {
        }
        if (string.IsNullOrWhiteSpace(text))
        {
            _textAckBadge.DotColor = LinklyTheme.Amber;
            _textAckBadge.Text = "Clipboard empty";
            _textAckBadge.Invalidate();
            return;
        }

        _pushClipboardBtn.Enabled = false;
        _lastPushedClipboardText = text;
        bool ok = await _tlsServer.SendClipboardTextToPhoneAsync(text);
        if (IsDisposed) return;

        BeginInvoke(() =>
        {
            _pushClipboardBtn.Enabled = true;
            _textAckBadge.DotColor = ok ? LinklyTheme.Emerald : LinklyTheme.Rose;
            _textAckBadge.Text = ok ? "Clipboard Sent" : "Connect Phone First";
            _textAckBadge.Invalidate();
        });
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
            _isPhoneConnected = true;
            _connValueLabel.Text = status;
            _connValueLabel.ForeColor = LinklyTheme.Emerald;
            _transportValueLabel.Text = "Connected Worldwide";
            _sidebarTransportLabel.Text = "Worldwide Link";
            RefreshBatteryStatusPills();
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
            _trustedDevicesList.Items.Add($"{d.DeviceName} · Authorized {d.AuthorizedUtc.ToLocalTime():MM-dd HH:mm}");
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
            Text = "Approve Remote Phone?",
            Size = new Size(450, 232),
            FormBorderStyle = FormBorderStyle.FixedDialog,
            StartPosition = FormStartPosition.CenterParent,
            MaximizeBox = false,
            MinimizeBox = false,
            TopMost = true,
            BackColor = LinklyTheme.BgTop,
            ForeColor = LinklyTheme.TextPrimary
        };
        dialog.HandleCreated += (_, _) => WindowGlassHelper.ApplyBackdrop(dialog, 0);
        dialog.Paint += (_, e) => LinklyTheme.PaintAuroraBackdrop(e.Graphics, dialog.ClientRectangle);
        var msg = new Label
        {
            Text = $"Phone: {req.DeviceName}\nCode: {req.Code}\n\nAllow this phone to connect remotely?",
            Location = new Point(22, 20),
            Size = new Size(394, 92),
            BackColor = Color.Transparent,
            ForeColor = LinklyTheme.TextPrimary,
            Font = LinklyTheme.UiFont(9.5f)
        };
        bool approved = false;
        var approveBtn = MakeCapsuleButton("Approve", new Point(22, 130), new Size(190, 38), isPrimary: true);
        approveBtn.Click += (_, _) => { approved = true; dialog.Close(); };

        var denyBtn = MakeCapsuleButton("Deny", new Point(224, 130), new Size(190, 38), isDanger: true);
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
        _textAckBadge.DotColor = LinklyTheme.Amber;
        _textAckBadge.Text = "Sending...";
        _textAckBadge.Invalidate();

        bool ok = await _tlsServer.SendTextToPhoneAsync(text, 3000);
        if (IsDisposed) return;

        BeginInvoke(() =>
        {
            _sendTextBtn.Enabled = true;
            if (ok)
            {
                _quickTextBox.Text = "";
                _textAckBadge.DotColor = LinklyTheme.Emerald;
                _textAckBadge.Text = "Delivered";
                _textAckBadge.Invalidate();
                AppendLog("TEXT", "Confirmed text delivery to phone");
            }
            else
            {
                _textAckBadge.DotColor = LinklyTheme.Rose;
                _textAckBadge.Text = "Retry";
                _textAckBadge.Invalidate();
                AppendLog("TEXT", "Delivery timeout — draft kept for retry");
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
            Size = new Size(440, 200),
            FormBorderStyle = FormBorderStyle.FixedDialog,
            StartPosition = FormStartPosition.CenterParent,
            MaximizeBox = false,
            MinimizeBox = false,
            BackColor = LinklyTheme.BgTop,
            ForeColor = LinklyTheme.TextPrimary
        };
        dialog.HandleCreated += (_, _) => WindowGlassHelper.ApplyBackdrop(dialog, 0);
        dialog.Paint += (_, e) => LinklyTheme.PaintAuroraBackdrop(e.Graphics, dialog.ClientRectangle);

        var msg = new Label
        {
            Text = $"\"{prompt.FileName}\" ({FileTransferManager.FormatBytes(prompt.TotalBytes)}) already exists in Downloads\\Linkly Received. How should it be saved?",
            Location = new Point(22, 18),
            Size = new Size(382, 56),
            BackColor = Color.Transparent,
            ForeColor = LinklyTheme.TextPrimary,
            Font = LinklyTheme.UiFont(9.5f)
        };

        FileOverwriteChoice chosen = FileOverwriteChoice.Rename;
        var overwriteBtn = MakeCapsuleButton("Overwrite", new Point(22, 98), new Size(118, 36), isPrimary: true);
        overwriteBtn.Click += (_, _) => { chosen = FileOverwriteChoice.Overwrite; dialog.DialogResult = DialogResult.OK; dialog.Close(); };

        var renameBtn = MakeCapsuleButton("Auto-Rename", new Point(150, 98), new Size(128, 36));
        renameBtn.Click += (_, _) => { chosen = FileOverwriteChoice.Rename; dialog.DialogResult = DialogResult.OK; dialog.Close(); };

        var skipBtn = MakeCapsuleButton("Skip", new Point(288, 98), new Size(114, 36), isDanger: true);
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
            Title = "Select files to send to Linkly",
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

        _isPhoneConnected = !string.Equals(clientLabel, "Disconnected", StringComparison.OrdinalIgnoreCase);
        if (!_isPhoneConnected) _phoneBatteryPct = null;

        _connValueLabel.Text = _isPhoneConnected ? clientLabel : "Ready for your phone";
        _connValueLabel.ForeColor = _isPhoneConnected ? LinklyTheme.Emerald : LinklyTheme.TextPrimary;

        string friendlyTransport = transport.Contains("ADB", StringComparison.OrdinalIgnoreCase) || transport.Contains("USB", StringComparison.OrdinalIgnoreCase)
            ? "Connected via USB Cable"
            : transport.Contains("Remote", StringComparison.OrdinalIgnoreCase) || transport.Contains("WSS", StringComparison.OrdinalIgnoreCase)
                ? "Connected Worldwide"
                : _isPhoneConnected
                    ? "Connected on Wi-Fi"
                    : "Connect over Wi-Fi, USB cable, or Worldwide";
        _transportValueLabel.Text = friendlyTransport;
        _sidebarTransportLabel.Text = _isPhoneConnected ? friendlyTransport : "Ready on Wi-Fi";
        RefreshBatteryStatusPills();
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
            _fileStatusLabel.Text = $"Could not transfer {status.FileName}: {status.Error}";
        }
        else if (status.Completed)
        {
            _fileStatusLabel.ForeColor = LinklyTheme.Emerald;
            string verified = status.Sha256Verified ? " · Verified" : "";
            _fileStatusLabel.Text = $"Completed: {status.FileName} ({FileTransferManager.FormatBytes(status.TotalBytes)}){verified}";
        }
        else
        {
            _fileStatusLabel.ForeColor = LinklyTheme.AccentPrimary;
            _fileStatusLabel.Text = $"{status.FileName} — {status.Percent}% ({status.State})";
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
            string verified = st.Sha256Verified ? " · Verified" : "";
            string ts = st.TimestampUtc == default ? "" : $" · {st.TimestampUtc.ToLocalTime():HH:mm:ss}";
            _transferListBox.Items.Add($"[{st.Direction}] {st.FileName} · {st.Percent}% ({st.State}){verified}{ts}");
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
        _penBackendLabel.Text = $"Stylus Mode: {backendLabel}";
        _penModeBtn.Text = _input.Pen.Mode == PenInjectionMode.MouseFallback
            ? "Pen Mode: Mouse Fallback"
            : "Pen Mode: Windows Ink";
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
        _webcamStatusBadge.DotColor = LinklyTheme.Emerald;
        _webcamStatusBadge.Text = $"Live Camera · {header.Width}x{header.Height} · {_webcamFps:F0} fps";
        _webcamStatusBadge.Invalidate();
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

    private Panel MakeSectionHeading(string title, string subtitle)
    {
        var panel = new Panel { Location = new Point(0, 0), Size = new Size(760, 56), BackColor = Color.Transparent };
        var titleLbl = new Label
        {
            Text = title,
            Font = LinklyTheme.UiFont(17f, FontStyle.Bold),
            ForeColor = LinklyTheme.TextPrimary,
            BackColor = Color.Transparent,
            Location = new Point(0, 0),
            AutoSize = true
        };
        var subLbl = new Label
        {
            Text = subtitle,
            Font = LinklyTheme.UiFont(9.5f),
            ForeColor = LinklyTheme.TextSecondary,
            BackColor = Color.Transparent,
            Location = new Point(0, 32),
            AutoSize = true
        };
        _headingTitles.Add(titleLbl);
        _headingSubtitles.Add(subLbl);
        panel.Controls.Add(titleLbl);
        panel.Controls.Add(subLbl);
        return panel;
    }

    private Label MakePrimaryLabel(string text, float size, FontStyle style, Point loc)
    {
        var lbl = new Label
        {
            Text = text,
            Font = LinklyTheme.UiFont(size, style),
            ForeColor = LinklyTheme.TextPrimary,
            BackColor = Color.Transparent,
            Location = loc,
            AutoSize = true
        };
        _bodyPrimaryLabels.Add(lbl);
        return lbl;
    }

    private Label MakeSecondaryLabel(string text, float size, Point loc, Size bounds)
    {
        var lbl = new Label
        {
            Text = text,
            Font = LinklyTheme.UiFont(size),
            ForeColor = LinklyTheme.TextSecondary,
            BackColor = Color.Transparent,
            Location = loc,
            Size = bounds
        };
        _bodySecondaryLabels.Add(lbl);
        return lbl;
    }

    private Label MakeMutedLabel(string text, float size, Point loc, Size bounds)
    {
        var lbl = new Label
        {
            Text = text,
            Font = LinklyTheme.UiFont(size),
            ForeColor = LinklyTheme.TextMuted,
            BackColor = Color.Transparent,
            Location = loc,
            Size = bounds
        };
        _bodyMutedLabels.Add(lbl);
        return lbl;
    }

    private GlassCard MakeRoadmapCard(string pill, string title, string body)
    {
        var card = new GlassCard
        {
            Location = new Point(0, 68),
            Size = new Size(760, 186),
            CornerRadius = 10,
            Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
        };
        card.Controls.Add(new LiquidPillBadge
        {
            Text = pill,
            DotColor = LinklyTheme.AccentPrimary,
            Location = new Point(20, 20),
            Size = new Size(140, 28)
        });
        card.Controls.Add(MakePrimaryLabel(title, 13f, FontStyle.Bold, new Point(20, 58)));
        card.Controls.Add(MakeSecondaryLabel(body, 9.5f, new Point(20, 92), new Size(700, 68)));
        return card;
    }

    private static GlassActionButton MakeCapsuleButton(string text, Point loc, Size size, bool isPrimary = false, bool isDanger = false)
    {
        return new GlassActionButton
        {
            Text = text,
            Location = loc,
            Size = size,
            CornerRadius = 6,
            IsPrimaryAccent = isPrimary,
            IsDanger = isDanger
        };
    }

    protected override void Dispose(bool disposing)
    {
        if (disposing)
        {
            _tlsServer.OverwritePromptRequested -= _overwritePromptHandler;
            _countdownTimer.Stop();
            _countdownTimer.Dispose();
            _clipboardSyncTimer.Stop();
            _clipboardSyncTimer.Dispose();
            var qrImg = _qrBox.Image;
            _qrBox.Image = null;
            qrImg?.Dispose();
            var remoteQrImg = _remoteQrBox.Image;
            _remoteQrBox.Image = null;
            remoteQrImg?.Dispose();
            _diagnosticsModal?.Dispose();
            _diagnosticsModal = null;
            _ipCombo.Dispose();
            _diagUriLabel.Dispose();
            _diagPacketsLabel.Dispose();
            _logList.Dispose();
        }
        base.Dispose(disposing);
    }
}
