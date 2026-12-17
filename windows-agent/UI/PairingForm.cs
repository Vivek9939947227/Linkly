using System;
using System.Drawing;
using System.Windows.Forms;
using QRCoder;

namespace LinklyAgent.UI;

public sealed class PairingForm : Form
{
    private readonly PictureBox _qrBox;
    private readonly LiquidPillBadge _statusBadge;
    private readonly Label _usbLabel;
    private readonly string _pairingUri;

    public PairingForm(string pcName, string pairingUri, string sha256Hex, string initialStatus, string initialUsb)
    {
        _pairingUri = pairingUri;
        Text = $"Linkly PC Agent — {pcName}";
        Size = new Size(460, 610);
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = false;
        StartPosition = FormStartPosition.CenterScreen;
        BackColor = LinklyTheme.BgTop;
        ForeColor = LinklyTheme.TextPrimary;
        Font = LinklyTheme.UiFont(9.5f);
        DoubleBuffered = true;
        Paint += (_, e) => LinklyTheme.PaintAuroraBackdrop(e.Graphics, ClientRectangle);

        var title = new Label
        {
            Text = "Pair Android with Linkly",
            Font = LinklyTheme.UiFont(16f, FontStyle.Bold),
            ForeColor = LinklyTheme.TextPrimary,
            BackColor = Color.Transparent,
            AutoSize = true,
            Location = new Point(26, 20)
        };
        var subtitle = new Label
        {
            Text = $"Scan with Linkly on your phone to connect to {pcName}",
            Font = LinklyTheme.UiFont(9f),
            ForeColor = LinklyTheme.TextSecondary,
            BackColor = Color.Transparent,
            Location = new Point(26, 50),
            Size = new Size(392, 20)
        };

        var card = new GlassCard
        {
            Location = new Point(24, 82),
            Size = new Size(396, 408),
            CornerRadius = 10,
            AccentGlow = false
        };

        var qrFrame = new Panel
        {
            Size = new Size(236, 236),
            Location = new Point(80, 22),
            BackColor = Color.White,
            Padding = new Padding(10)
        };
        _qrBox = new PictureBox
        {
            Dock = DockStyle.Fill,
            SizeMode = PictureBoxSizeMode.Zoom,
            BackColor = Color.White
        };

        using (var gen = new QRCodeGenerator())
        using (var qrData = gen.CreateQrCode(pairingUri, QRCodeGenerator.ECCLevel.M))
        using (var qrCode = new QRCode(qrData))
        {
            _qrBox.Image = qrCode.GetGraphic(6, Color.Black, Color.White, true);
        }
        qrFrame.Controls.Add(_qrBox);

        _statusBadge = new LiquidPillBadge
        {
            Text = initialStatus,
            DotColor = LinklyTheme.Emerald,
            Location = new Point(20, 272),
            Size = new Size(356, 32)
        };

        _usbLabel = new Label
        {
            Text = initialUsb,
            Font = LinklyTheme.UiFont(8.5f),
            ForeColor = LinklyTheme.TextSecondary,
            BackColor = Color.Transparent,
            Location = new Point(22, 312),
            Size = new Size(352, 20)
        };

        var fpLabel = new Label
        {
            Text = $"SHA-256 Pin:\n{sha256Hex[..32]}\n{sha256Hex[32..]}",
            Font = LinklyTheme.MonoFont(8f),
            ForeColor = LinklyTheme.TextMuted,
            BackColor = Color.Transparent,
            Location = new Point(22, 340),
            Size = new Size(352, 54)
        };

        card.Controls.AddRange(new Control[] { qrFrame, _statusBadge, _usbLabel, fpLabel });

        var copyBtn = new GlassActionButton
        {
            Text = "Copy Pairing Link",
            Location = new Point(24, 506),
            Size = new Size(396, 40),
            CornerRadius = 6,
            IsPrimaryAccent = true
        };
        copyBtn.Click += (_, _) =>
        {
            Clipboard.SetText(_pairingUri);
            copyBtn.Text = "Pairing Link Copied";
        };

        Controls.AddRange(new Control[] { title, subtitle, card, copyBtn });
    }

    protected override void OnHandleCreated(EventArgs e)
    {
        base.OnHandleCreated(e);
        WindowGlassHelper.ApplyBackdrop(this, 0);
    }

    public void UpdateStatus(string status)
    {
        if (InvokeRequired) { BeginInvoke(() => UpdateStatus(status)); return; }
        _statusBadge.Text = status;
        _statusBadge.Invalidate();
    }

    public void UpdateUsbStatus(string usb)
    {
        if (IsDisposed) return;
        if (InvokeRequired) { BeginInvoke(() => UpdateUsbStatus(usb)); return; }
        _usbLabel.Text = usb;
    }

    protected override void Dispose(bool disposing)
    {
        if (disposing)
        {
            var img = _qrBox.Image;
            _qrBox.Image = null;
            img?.Dispose();
        }
        base.Dispose(disposing);
    }
}
