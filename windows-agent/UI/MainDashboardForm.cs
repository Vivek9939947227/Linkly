using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.IO;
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
    private readonly InputDispatcher _input;
    private readonly Action _openWebcamAction;

    private readonly ComboBox _ipCombo;
    private readonly PictureBox _qrBox;
    private readonly Label _uriLabel;
    private readonly Label _connValueLabel;
    private readonly Label _transportValueLabel;
    private readonly Label _usbValueLabel;
    private readonly Label _packetsValueLabel;
    private readonly Label _webcamBadgeLabel;
    private readonly Label _penBackendLabel;
    private readonly Label _fileStatusLabel;
    private readonly ProgressBar _fileProgressBar;
    private readonly Button _penModeBtn;
    private readonly ListBox _logList;

    private readonly Stopwatch _webcamWatch = Stopwatch.StartNew();
    private readonly Stopwatch _logThrottleWatch = Stopwatch.StartNew();
    private readonly Dictionary<string, long> _lastLogMsByCat = new(StringComparer.Ordinal);
    private int _webcamWindowFrames;
    private double _webcamFps;
    private long _packetCount;
    private string _currentUri = "";

    public bool AllowExit { get; set; }

    public MainDashboardForm(
        TlsPairingServer tlsServer,
        InputDispatcher input,
        string initialUsb,
        Action openWebcamAction)
    {
        _tlsServer = tlsServer;
        _input = input;
        _openWebcamAction = openWebcamAction;

        Text = $"Linkly Windows PC Agent — {tlsServer.PcName}";
        Size = new Size(940, 700);
        MinimumSize = new Size(840, 640);
        StartPosition = FormStartPosition.CenterScreen;
        BackColor = Color.FromArgb(11, 15, 25);
        ForeColor = Color.FromArgb(241, 245, 249);
        DoubleBuffered = true;
        AllowDrop = true;
        DragEnter += OnFormDragEnter;
        DragDrop += OnFormDragDrop;

        var leftPanel = new Panel
        {
            Location = new Point(16, 16),
            Size = new Size(340, 628),
            BackColor = Color.FromArgb(17, 24, 39),
            Anchor = AnchorStyles.Top | AnchorStyles.Bottom | AnchorStyles.Left
        };

        var title = new Label
        {
            Text = "Linkly PC Agent",
            Font = new Font("Segoe UI", 16f, FontStyle.Bold),
            ForeColor = Color.White,
            AutoSize = true,
            Location = new Point(18, 16)
        };

        var subTitle = new Label
        {
            Text = "Scan QR with Linkly Android · Drop files to send",
            Font = new Font("Segoe UI", 8.5f),
            ForeColor = Color.FromArgb(148, 163, 184),
            AutoSize = true,
            Location = new Point(20, 48)
        };

        var ipHeader = new Label
        {
            Text = "Network Adapter IP (WSL / Virtual filtered out)",
            Font = new Font("Segoe UI", 8.5f, FontStyle.Bold),
            ForeColor = Color.FromArgb(147, 197, 253),
            AutoSize = true,
            Location = new Point(18, 76)
        };

        _ipCombo = new ComboBox
        {
            Location = new Point(18, 98),
            Size = new Size(236, 26),
            DropDownStyle = ComboBoxStyle.DropDownList,
            BackColor = Color.FromArgb(30, 41, 59),
            ForeColor = Color.White,
            FlatStyle = FlatStyle.Flat
        };
        _ipCombo.SelectedIndexChanged += (_, _) => OnSelectedAdapterChanged();

        var refreshIpBtn = MakeButton("Refresh", new Point(260, 97), new Size(62, 26), Color.FromArgb(51, 65, 85));
        refreshIpBtn.Click += (_, _) => LoadAdapters();

        _qrBox = new PictureBox
        {
            Location = new Point(50, 140),
            Size = new Size(240, 240),
            SizeMode = PictureBoxSizeMode.Zoom,
            BackColor = Color.White,
            Padding = new Padding(8)
        };

        _uriLabel = new Label
        {
            Location = new Point(18, 392),
            Size = new Size(304, 62),
            Font = new Font("Consolas", 8f),
            ForeColor = Color.FromArgb(148, 163, 184)
        };

        var copyBtn = MakeButton("Copy Pairing URI", new Point(18, 464), new Size(304, 36), Color.FromArgb(37, 99, 235));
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
            Location = new Point(18, 512),
            Size = new Size(304, 54),
            Font = new Font("Consolas", 8f),
            ForeColor = Color.FromArgb(100, 116, 139)
        };

        leftPanel.Controls.AddRange(new Control[]
        {
            title, subTitle, ipHeader, _ipCombo, refreshIpBtn, _qrBox, _uriLabel, copyBtn, pinLabel
        });

        var statusCard = new Panel
        {
            Location = new Point(372, 16),
            Size = new Size(536, 144),
            BackColor = Color.FromArgb(17, 24, 39),
            Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
        };

        var statusHeader = new Label
        {
            Text = "CONNECTION & STREAM STATUS",
            Font = new Font("Segoe UI", 8.5f, FontStyle.Bold),
            ForeColor = Color.FromArgb(148, 163, 184),
            AutoSize = true,
            Location = new Point(16, 12)
        };

        _connValueLabel = new Label
        {
            Text = "Phone: Waiting for connection...",
            Font = new Font("Segoe UI", 11f, FontStyle.Bold),
            ForeColor = Color.FromArgb(250, 204, 21),
            Location = new Point(16, 36),
            Size = new Size(340, 24)
        };

        _packetsValueLabel = new Label
        {
            Text = "Packets: 0",
            Font = new Font("Consolas", 10f, FontStyle.Bold),
            ForeColor = Color.FromArgb(96, 165, 250),
            Location = new Point(360, 38),
            Size = new Size(160, 22),
            TextAlign = ContentAlignment.MiddleRight
        };

        _transportValueLabel = new Label
        {
            Text = "Transport: Idle (TCP 48200 / UDP 48201)",
            Font = new Font("Segoe UI", 9f),
            ForeColor = Color.FromArgb(203, 213, 225),
            Location = new Point(16, 66),
            Size = new Size(504, 20)
        };

        _usbValueLabel = new Label
        {
            Text = initialUsb,
            Font = new Font("Segoe UI", 8.5f),
            ForeColor = Color.FromArgb(148, 163, 184),
            Location = new Point(16, 88),
            Size = new Size(504, 20)
        };

        _webcamBadgeLabel = new Label
        {
            Text = "Webcam: Idle (open Webcam on Android)",
            Font = new Font("Consolas", 8.5f, FontStyle.Bold),
            ForeColor = Color.FromArgb(148, 163, 184),
            Location = new Point(16, 112),
            Size = new Size(280, 20)
        };

        _penBackendLabel = new Label
        {
            Text = $"Pen: {_input.Pen.ActiveBackendLabel}",
            Font = new Font("Consolas", 8.5f, FontStyle.Bold),
            ForeColor = Color.FromArgb(52, 211, 153),
            Location = new Point(300, 112),
            Size = new Size(220, 20),
            TextAlign = ContentAlignment.MiddleRight
        };

        statusCard.Controls.AddRange(new Control[]
        {
            statusHeader, _connValueLabel, _packetsValueLabel, _transportValueLabel,
            _usbValueLabel, _webcamBadgeLabel, _penBackendLabel
        });

        var actionsCard = new Panel
        {
            Location = new Point(372, 172),
            Size = new Size(536, 194),
            BackColor = Color.FromArgb(17, 24, 39),
            Anchor = AnchorStyles.Top | AnchorStyles.Left | AnchorStyles.Right
        };

        var actionsHeader = new Label
        {
            Text = "FILE SHARE & QUICK CONTROLS (DRAG & DROP FILES HERE TO SEND)",
            Font = new Font("Segoe UI", 8.5f, FontStyle.Bold),
            ForeColor = Color.FromArgb(148, 163, 184),
            AutoSize = true,
            Location = new Point(16, 10)
        };

        var sendFileBtn = MakeButton("Send File to Phone...", new Point(16, 34), new Size(248, 34), Color.FromArgb(37, 99, 235));
        sendFileBtn.Click += (_, _) => PickAndSendFiles();

        var openFolderBtn = MakeButton("Open Received Folder", new Point(272, 34), new Size(248, 34), Color.FromArgb(14, 116, 144));
        openFolderBtn.Click += (_, _) => OpenReceivedFolder();

        var webcamBtn = MakeButton("Open Virtual Webcam Preview", new Point(16, 74), new Size(248, 34), Color.FromArgb(16, 185, 129));
        webcamBtn.Click += (_, _) => _openWebcamAction();

        _penModeBtn = MakeButton("Pen Mode: Auto (Windows Ink)", new Point(272, 74), new Size(248, 34), Color.FromArgb(51, 65, 85));
        _penModeBtn.Click += (_, _) => TogglePenMode();

        var releaseBtn = MakeButton("Release All Input", new Point(16, 114), new Size(504, 28), Color.FromArgb(127, 29, 29));
        releaseBtn.Click += (_, _) =>
        {
            _input.ReleaseAll();
            AppendLog("CTRL", "Released all held pen/mouse/keyboard states");
        };

        _fileStatusLabel = new Label
        {
            Text = "File Share: Ready (saves to Downloads\\Linkly Received)",
            Font = new Font("Consolas", 8.5f),
            ForeColor = Color.FromArgb(147, 197, 253),
            Location = new Point(16, 148),
            Size = new Size(504, 18)
        };

        _fileProgressBar = new ProgressBar
        {
            Location = new Point(16, 170),
            Size = new Size(504, 14),
            Minimum = 0,
            Maximum = 100,
            Value = 0,
            Style = ProgressBarStyle.Continuous
        };

        actionsCard.Controls.AddRange(new Control[]
        {
            actionsHeader, sendFileBtn, openFolderBtn, webcamBtn, _penModeBtn, releaseBtn, _fileStatusLabel, _fileProgressBar
        });

        var logCard = new Panel
        {
            Location = new Point(372, 378),
            Size = new Size(536, 266),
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

        var clearLogBtn = MakeButton("Clear", new Point(460, 6), new Size(60, 22), Color.FromArgb(51, 65, 85));
        clearLogBtn.Font = new Font("Segoe UI", 8f, FontStyle.Bold);
        clearLogBtn.Click += (_, _) => _logList.Items.Clear();

        _logList = new ListBox
        {
            Location = new Point(16, 34),
            Size = new Size(504, 218),
            BackColor = Color.FromArgb(7, 11, 20),
            ForeColor = Color.FromArgb(203, 213, 225),
            Font = new Font("Consolas", 8.5f),
            BorderStyle = BorderStyle.FixedSingle,
            Anchor = AnchorStyles.Top | AnchorStyles.Bottom | AnchorStyles.Left | AnchorStyles.Right
        };

        logCard.Controls.AddRange(new Control[] { logHeader, clearLogBtn, _logList });

        Controls.AddRange(new Control[] { leftPanel, statusCard, actionsCard, logCard });

        LoadAdapters();
        UpdatePenBackend(_input.Pen.ActiveBackendLabel);
        AppendLog("TLS", $"Agent ready · Active Pen backend: {_input.Pen.ActiveBackendLabel}");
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

        _fileProgressBar.Value = Math.Clamp(status.Percent, 0, 100);
        if (!string.IsNullOrEmpty(status.Error))
        {
            _fileStatusLabel.ForeColor = Color.FromArgb(248, 113, 113);
            _fileStatusLabel.Text = $"File Error ({status.FileName}): {status.Error}";
        }
        else if (status.Completed)
        {
            _fileStatusLabel.ForeColor = Color.FromArgb(52, 211, 153);
            _fileStatusLabel.Text = $"Done [{status.Direction}]: {status.FileName} ({FileTransferManager.FormatBytes(status.TotalBytes)})";
        }
        else
        {
            _fileStatusLabel.ForeColor = Color.FromArgb(147, 197, 253);
            _fileStatusLabel.Text = $"{status.Direction}: {status.FileName} — {status.Percent}% ({FileTransferManager.FormatBytes(status.BytesTransferred)} / {FileTransferManager.FormatBytes(status.TotalBytes)})";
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
            ? "Pen Mode: Mouse Fallback"
            : "Pen Mode: Auto (Windows Ink)";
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
}
