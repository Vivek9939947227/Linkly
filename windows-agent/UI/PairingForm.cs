using System;
using System.Drawing;
using System.Windows.Forms;
using QRCoder;

namespace LinklyAgent.UI;

public sealed class PairingForm : Form
{
    private readonly Label _statusLabel;
    private readonly Label _usbLabel;
    private readonly string _pairingUri;

    public PairingForm(string pcName, string pairingUri, string sha256Hex, string initialStatus, string initialUsb)
    {
        _pairingUri = pairingUri;
        Text = $"Linkly PC Agent — {pcName}";
        Size = new Size(440, 560);
        FormBorderStyle = FormBorderStyle.FixedDialog;
        MaximizeBox = false;
        StartPosition = FormStartPosition.CenterScreen;
        BackColor = Color.FromArgb(11, 15, 25);
        ForeColor = Color.FromArgb(241, 245, 249);

        var title = new Label
        {
            Text = "Pair Android with Linkly",
            Font = new Font("Segoe UI", 15f, FontStyle.Bold),
            AutoSize = true,
            Location = new Point(24, 20)
        };

        var qrBox = new PictureBox
        {
            Size = new Size(248, 248),
            Location = new Point(88, 66),
            SizeMode = PictureBoxSizeMode.Zoom,
            BackColor = Color.White,
            Padding = new Padding(8)
        };

        using (var gen = new QRCodeGenerator())
        using (var qrData = gen.CreateQrCode(pairingUri, QRCodeGenerator.ECCLevel.M))
        using (var qrCode = new QRCode(qrData))
        {
            qrBox.Image = qrCode.GetGraphic(6, Color.Black, Color.White, true);
        }

        _statusLabel = new Label
        {
            Text = initialStatus,
            Font = new Font("Segoe UI", 9.5f, FontStyle.Bold),
            ForeColor = Color.FromArgb(52, 211, 153),
            Location = new Point(24, 330),
            Size = new Size(376, 22)
        };

        _usbLabel = new Label
        {
            Text = initialUsb,
            Font = new Font("Segoe UI", 9f),
            ForeColor = Color.FromArgb(148, 163, 184),
            Location = new Point(24, 354),
            Size = new Size(376, 22)
        };

        var fpLabel = new Label
        {
            Text = $"TLS 1.2+ SHA-256 Pin:\n{sha256Hex[..32]}\n{sha256Hex[32..]}",
            Font = new Font("Consolas", 8.5f),
            ForeColor = Color.FromArgb(148, 163, 184),
            Location = new Point(24, 386),
            Size = new Size(376, 54)
        };

        var copyBtn = new Button
        {
            Text = "Copy Pairing URI",
            Location = new Point(24, 456),
            Size = new Size(376, 38),
            FlatStyle = FlatStyle.Flat,
            BackColor = Color.FromArgb(37, 99, 235),
            ForeColor = Color.White,
            Font = new Font("Segoe UI", 9.5f, FontStyle.Bold)
        };
        copyBtn.FlatAppearance.BorderSize = 0;
        copyBtn.Click += (_, _) =>
        {
            Clipboard.SetText(_pairingUri);
            copyBtn.Text = "Copied linkly://pair URI";
        };

        Controls.AddRange(new Control[] { title, qrBox, _statusLabel, _usbLabel, fpLabel, copyBtn });
    }

    public void UpdateStatus(string status)
    {
        if (InvokeRequired) { BeginInvoke(() => UpdateStatus(status)); return; }
        _statusLabel.Text = status;
    }

    public void UpdateUsbStatus(string usb)
    {
        if (InvokeRequired) { BeginInvoke(() => UpdateUsbStatus(usb)); return; }
        _usbLabel.Text = usb;
    }
}
