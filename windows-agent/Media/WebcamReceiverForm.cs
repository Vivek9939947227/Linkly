using LinklyAgent.UI;
using System;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Threading;
using System.Windows.Forms;
using LinklyAgent.Protocol;

namespace LinklyAgent.Media;

public sealed class WebcamReceiverForm : Form
{
    private readonly PictureBox _videoBox;
    private readonly Label _hudLabel;
    private readonly CheckBox _mirrorCheck;
    private readonly Font _hudFont;
    private readonly Stopwatch _fpsWatch = Stopwatch.StartNew();
    private int _pendingUiFrames;
    private int _frameWindow;
    private double _fps;

    public WebcamReceiverForm()
    {
        Text = "Linkly Virtual Webcam (OBS Window Capture Ready)";
        Size = new Size(760, 560);
        MinimumSize = new Size(480, 360);
        StartPosition = FormStartPosition.CenterScreen;
        BackColor = LinklyTheme.BgTop;
        ForeColor = LinklyTheme.TextPrimary;
        DoubleBuffered = true;
        _hudFont = LinklyTheme.UiFont(9f, FontStyle.Bold);

        var topBar = new Panel
        {
            Dock = DockStyle.Top,
            Height = 44,
            BackColor = LinklyTheme.GlassFill,
            Padding = new Padding(14, 10, 14, 10)
        };

        _hudLabel = new Label
        {
            Text = "Waiting for Phone Camera stream...",
            Font = _hudFont,
            ForeColor = LinklyTheme.Emerald,
            AutoSize = true,
            Location = new Point(14, 13)
        };

        _mirrorCheck = new CheckBox
        {
            Text = "Mirror Horizontal",
            ForeColor = LinklyTheme.TextPrimary,
            AutoSize = true,
            Checked = false,
            Anchor = AnchorStyles.Top | AnchorStyles.Right,
            Location = new Point(600, 12)
        };

        topBar.Controls.Add(_hudLabel);
        topBar.Controls.Add(_mirrorCheck);

        _videoBox = new PictureBox
        {
            Dock = DockStyle.Fill,
            SizeMode = PictureBoxSizeMode.Zoom,
            BackColor = Color.FromArgb(16, 16, 16)
        };

        Controls.Add(_videoBox);
        Controls.Add(topBar);
        HandleCreated += (_, _) => WindowGlassHelper.ApplyBackdrop(this, 0);
    }

    public void UpdateFrame(MediaFrameHeader header, byte[] jpegBytes)
    {
        if (IsDisposed) return;
        if (InvokeRequired)
        {
            if (!IsHandleCreated) return;
            // Drop stale video frames (>2 queued) so input/UI loop never stalls
            if (Interlocked.Increment(ref _pendingUiFrames) > 2)
            {
                Interlocked.Decrement(ref _pendingUiFrames);
                return;
            }
            try
            {
                BeginInvoke(() =>
                {
                    try
                    {
                        ApplyDecodedFrame(header, jpegBytes);
                    }
                    finally
                    {
                        Interlocked.Decrement(ref _pendingUiFrames);
                    }
                });
            }
            catch
            {
                Interlocked.Decrement(ref _pendingUiFrames);
            }
            return;
        }

        ApplyDecodedFrame(header, jpegBytes);
    }

    private void ApplyDecodedFrame(MediaFrameHeader header, byte[] jpegBytes)
    {
        if (IsDisposed) return;
        Bitmap? bmp = null;
        try
        {
            using var ms = new MemoryStream(jpegBytes);
            using var tmp = Image.FromStream(ms);
            bmp = new Bitmap(tmp);
            if (_mirrorCheck.Checked)
            {
                bmp.RotateFlip(RotateFlipType.RotateNoneFlipX);
            }

            var old = _videoBox.Image;
            _videoBox.Image = bmp;
            bmp = null;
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
        finally
        {
            bmp?.Dispose();
        }
    }

    protected override void Dispose(bool disposing)
    {
        if (disposing)
        {
            var img = _videoBox.Image;
            _videoBox.Image = null;
            img?.Dispose();
            _hudFont.Dispose();
        }
        base.Dispose(disposing);
    }
}
