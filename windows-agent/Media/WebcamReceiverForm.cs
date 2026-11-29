using System;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Windows.Forms;
using LinklyAgent.Protocol;

namespace LinklyAgent.Media;

public sealed class WebcamReceiverForm : Form
{
    private readonly PictureBox _videoBox;
    private readonly Label _hudLabel;
    private readonly CheckBox _mirrorCheck;
    private readonly Stopwatch _fpsWatch = Stopwatch.StartNew();
    private int _frameWindow;
    private double _fps;

    public WebcamReceiverForm()
    {
        Text = "Linkly Virtual Webcam (OBS Window Capture Ready)";
        Size = new Size(760, 560);
        MinimumSize = new Size(480, 360);
        StartPosition = FormStartPosition.CenterScreen;
        BackColor = Color.FromArgb(7, 11, 20);
        ForeColor = Color.FromArgb(241, 245, 249);
        DoubleBuffered = true;

        var topBar = new Panel
        {
            Dock = DockStyle.Top,
            Height = 40,
            BackColor = Color.FromArgb(13, 20, 36),
            Padding = new Padding(12, 8, 12, 8)
        };

        _hudLabel = new Label
        {
            Text = "Waiting for Android Linkly Webcam stream...",
            Font = new Font("Consolas", 9.5f, FontStyle.Bold),
            ForeColor = Color.FromArgb(52, 211, 153),
            AutoSize = true,
            Location = new Point(12, 11)
        };

        _mirrorCheck = new CheckBox
        {
            Text = "Mirror Horizontal",
            ForeColor = Color.FromArgb(203, 213, 225),
            AutoSize = true,
            Checked = false,
            Anchor = AnchorStyles.Top | AnchorStyles.Right,
            Location = new Point(600, 10)
        };

        topBar.Controls.Add(_hudLabel);
        topBar.Controls.Add(_mirrorCheck);

        _videoBox = new PictureBox
        {
            Dock = DockStyle.Fill,
            SizeMode = PictureBoxSizeMode.Zoom,
            BackColor = Color.Black
        };

        Controls.Add(_videoBox);
        Controls.Add(topBar);
    }

    public void UpdateFrame(MediaFrameHeader header, byte[] jpegBytes)
    {
        if (IsDisposed) return;
        if (InvokeRequired)
        {
            try { BeginInvoke(() => UpdateFrame(header, jpegBytes)); }
            catch { }
            return;
        }

        try
        {
            using var ms = new MemoryStream(jpegBytes);
            using var tmp = Image.FromStream(ms);
            var bmp = new Bitmap(tmp);
            if (_mirrorCheck.Checked)
            {
                bmp.RotateFlip(RotateFlipType.RotateNoneFlipX);
            }

            var old = _videoBox.Image;
            _videoBox.Image = bmp;
            old?.Dispose();

            _frameWindow++;
            if (_fpsWatch.ElapsedMilliseconds >= 1000)
            {
                _fps = _frameWindow * 1000.0 / _fpsWatch.ElapsedMilliseconds;
                _frameWindow = 0;
                _fpsWatch.Restart();
            }
            _hudLabel.Text = $"LIVE · {header.Width}x{header.Height} · {_fps:F1} fps · Frame #{header.FrameSeq}";
        }
        catch
        {
        }
    }
}
