using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Text;
using System.Linq;
using System.Runtime.InteropServices;
using System.Windows.Forms;

namespace LinklyAgent.UI;

internal static class LinklyTheme
{
    public static readonly Color ObsidianBg = Color.FromArgb(10, 14, 24);
    public static readonly Color SidebarBg = Color.FromArgb(14, 19, 32);
    public static readonly Color GlassFill = Color.FromArgb(22, 30, 48);
    public static readonly Color GlassFillElevated = Color.FromArgb(28, 38, 60);
    public static readonly Color GlassBorder = Color.FromArgb(46, 62, 92);
    public static readonly Color GlassBorderHover = Color.FromArgb(95, 255, 255, 255);
    public static readonly Color GlassHighlight = Color.FromArgb(66, 86, 122);
    public static readonly Color AccentBlue = Color.FromArgb(59, 130, 246);
    public static readonly Color AccentBlueHover = Color.FromArgb(79, 146, 250);
    public static readonly Color AccentCyan = Color.FromArgb(56, 189, 248);
    public static readonly Color Emerald = Color.FromArgb(52, 211, 153);
    public static readonly Color Amber = Color.FromArgb(250, 204, 21);
    public static readonly Color Rose = Color.FromArgb(248, 113, 113);
    public static readonly Color DangerBg = Color.FromArgb(127, 29, 29);
    public static readonly Color DangerHover = Color.FromArgb(153, 36, 36);
    public static readonly Color TextPrimary = Color.FromArgb(244, 247, 252);
    public static readonly Color TextSecondary = Color.FromArgb(156, 172, 198);
    public static readonly Color TextMuted = Color.FromArgb(108, 124, 150);

    private static readonly string PreferredUiFont = ResolveUiFontFamily();

    private static string ResolveUiFontFamily()
    {
        try
        {
            using var installed = new InstalledFontCollection();
            foreach (string candidate in new[] { "Segoe UI Variable Text", "Segoe UI Variable Display", "Inter", "Segoe UI" })
            {
                if (installed.Families.Any(f => string.Equals(f.Name, candidate, StringComparison.OrdinalIgnoreCase)))
                {
                    return candidate;
                }
            }
        }
        catch
        {
        }
        return "Segoe UI";
    }

    public static Font UiFont(float size, FontStyle style = FontStyle.Regular) =>
        new(PreferredUiFont, size, style);

    public static Font MonoFont(float size, FontStyle style = FontStyle.Regular) =>
        new("Consolas", size, style);

    public static GraphicsPath CreateRoundedRect(Rectangle bounds, int radius)
    {
        int d = Math.Max(2, radius * 2);
        var path = new GraphicsPath();
        path.AddArc(bounds.X, bounds.Y, d, d, 180, 90);
        path.AddArc(bounds.Right - d, bounds.Y, d, d, 270, 90);
        path.AddArc(bounds.Right - d, bounds.Bottom - d, d, d, 0, 90);
        path.AddArc(bounds.X, bounds.Bottom - d, d, d, 90, 90);
        path.CloseFigure();
        return path;
    }
}

internal static class WindowGlassHelper
{
    private const int DWMWA_USE_IMMERSIVE_DARK_MODE = 20;
    private const int DWMWA_WINDOW_CORNER_PREFERENCE = 33;
    private const int DWMWA_SYSTEMBACKDROP_TYPE = 38;
    private const int DWMWCP_ROUND = 2;
    private const int DWMSBT_MAINWINDOW = 2;      // Mica
    private const int DWMSBT_TRANSIENTWINDOW = 3; // Acrylic

    [DllImport("dwmapi.dll")]
    private static extern int DwmSetWindowAttribute(IntPtr hwnd, int attr, ref int attrValue, int attrSize);

    public static bool IsWindows11OrNewer => Environment.OSVersion.Version.Build >= 22000;

    public static void ApplyBackdrop(Form form, bool useAcrylic = false)
    {
        if (form.IsDisposed || !form.IsHandleCreated) return;
        try
        {
            int dark = 1;
            _ = DwmSetWindowAttribute(form.Handle, DWMWA_USE_IMMERSIVE_DARK_MODE, ref dark, sizeof(int));

            if (IsWindows11OrNewer)
            {
                int corner = DWMWCP_ROUND;
                _ = DwmSetWindowAttribute(form.Handle, DWMWA_WINDOW_CORNER_PREFERENCE, ref corner, sizeof(int));

                int backdrop = useAcrylic ? DWMSBT_TRANSIENTWINDOW : DWMSBT_MAINWINDOW;
                _ = DwmSetWindowAttribute(form.Handle, DWMWA_SYSTEMBACKDROP_TYPE, ref backdrop, sizeof(int));
            }
        }
        catch
        {
            // Safe fallback to dark obsidian Win10 paint surface
        }
    }
}

internal sealed class GlassCard : Panel
{
    public int CornerRadius { get; set; } = 14;
    public Color CardFillTop { get; set; } = Color.FromArgb(24, 34, 54);
    public Color CardFillBottom { get; set; } = Color.FromArgb(16, 23, 38);
    public Color BorderColor { get; set; } = LinklyTheme.GlassBorder;

    public GlassCard()
    {
        SetStyle(
            ControlStyles.AllPaintingInWmPaint |
            ControlStyles.UserPaint |
            ControlStyles.OptimizedDoubleBuffer |
            ControlStyles.ResizeRedraw |
            ControlStyles.SupportsTransparentBackColor,
            true);
        BackColor = Color.Transparent;
    }

    protected override void OnPaint(PaintEventArgs e)
    {
        e.Graphics.SmoothingMode = SmoothingMode.AntiAlias;
        var rect = new Rectangle(0, 0, Math.Max(1, Width - 1), Math.Max(1, Height - 1));
        using var path = LinklyTheme.CreateRoundedRect(rect, CornerRadius);
        using var fill = new LinearGradientBrush(rect, CardFillTop, CardFillBottom, LinearGradientMode.Vertical);
        e.Graphics.FillPath(fill, path);

        using var borderPen = new Pen(BorderColor, 1f);
        e.Graphics.DrawPath(borderPen, path);

        // Soft top highlight edge
        using var hiPen = new Pen(Color.FromArgb(60, 255, 255, 255), 1f);
        e.Graphics.DrawLine(hiPen, CornerRadius, 1, Math.Max(CornerRadius, Width - CornerRadius), 1);
    }
}

internal sealed class GlassNavItem : Control
{
    private bool _hovered;
    private bool _selected;
    private float _hoverProgress;
    private readonly System.Windows.Forms.Timer _animTimer;

    public string BadgeText { get; set; } = "";
    public Color AccentDotColor { get; set; } = Color.Empty;

    public bool Selected
    {
        get => _selected;
        set
        {
            if (_selected == value) return;
            _selected = value;
            Invalidate();
        }
    }

    public GlassNavItem(string text)
    {
        Text = text;
        Size = new Size(204, 38);
        Cursor = Cursors.Hand;
        Font = LinklyTheme.UiFont(9.5f, FontStyle.Regular);
        SetStyle(
            ControlStyles.AllPaintingInWmPaint |
            ControlStyles.UserPaint |
            ControlStyles.OptimizedDoubleBuffer |
            ControlStyles.ResizeRedraw |
            ControlStyles.SupportsTransparentBackColor,
            true);
        BackColor = Color.Transparent;

        _animTimer = new System.Windows.Forms.Timer { Interval = 16 };
        _animTimer.Tick += (_, _) =>
        {
            float target = _hovered ? 1f : 0f;
            float delta = target - _hoverProgress;
            if (Math.Abs(delta) < 0.08f)
            {
                _hoverProgress = target;
                _animTimer.Stop();
            }
            else
            {
                _hoverProgress += delta * 0.35f;
            }
            Invalidate();
        };
    }

    protected override void OnMouseEnter(EventArgs e)
    {
        _hovered = true;
        _animTimer.Start();
        base.OnMouseEnter(e);
    }

    protected override void OnMouseLeave(EventArgs e)
    {
        _hovered = false;
        _animTimer.Start();
        base.OnMouseLeave(e);
    }

    protected override void OnPaint(PaintEventArgs e)
    {
        e.Graphics.SmoothingMode = SmoothingMode.AntiAlias;
        e.Graphics.TextRenderingHint = TextRenderingHint.ClearTypeGridFit;

        var rect = new Rectangle(1, 1, Math.Max(2, Width - 3), Math.Max(2, Height - 3));
        using var path = LinklyTheme.CreateRoundedRect(rect, 10);

        if (_selected)
        {
            using var selBg = new LinearGradientBrush(
                rect,
                Color.FromArgb(62, 59, 130, 246),
                Color.FromArgb(36, 56, 189, 248),
                LinearGradientMode.Horizontal);
            e.Graphics.FillPath(selBg, path);

            using var selBorder = new Pen(Color.FromArgb(135, 96, 165, 250), 1f);
            e.Graphics.DrawPath(selBorder, path);

            using var pill = new SolidBrush(LinklyTheme.AccentCyan);
            e.Graphics.FillRectangle(pill, 4, 9, 3, Height - 18);
        }
        else if (_hoverProgress > 0.01f)
        {
            int alpha = (int)(32 * _hoverProgress);
            using var hovBg = new SolidBrush(Color.FromArgb(alpha, 255, 255, 255));
            e.Graphics.FillPath(hovBg, path);
        }

        int textLeft = 16;
        if (AccentDotColor != Color.Empty)
        {
            using var dotBrush = new SolidBrush(AccentDotColor);
            e.Graphics.FillEllipse(dotBrush, 14, (Height - 7) / 2, 7, 7);
            textLeft = 28;
        }

        Color fg = _selected ? LinklyTheme.TextPrimary : (_hovered ? LinklyTheme.TextPrimary : LinklyTheme.TextSecondary);
        var textBounds = new Rectangle(textLeft, 0, Width - textLeft - 12, Height);
        TextRenderer.DrawText(
            e.Graphics,
            Text,
            _selected ? LinklyTheme.UiFont(9.5f, FontStyle.Bold) : Font,
            textBounds,
            fg,
            TextFormatFlags.VerticalCenter | TextFormatFlags.Left | TextFormatFlags.EndEllipsis);

        if (!string.IsNullOrEmpty(BadgeText))
        {
            TextRenderer.DrawText(
                e.Graphics,
                BadgeText,
                LinklyTheme.MonoFont(7.5f, FontStyle.Bold),
                new Rectangle(Width - 62, 0, 52, Height),
                LinklyTheme.TextMuted,
                TextFormatFlags.VerticalCenter | TextFormatFlags.Right);
        }
    }

    protected override void Dispose(bool disposing)
    {
        if (disposing) _animTimer.Dispose();
        base.Dispose(disposing);
    }
}

internal sealed class GlassActionButton : Button
{
    private bool _hovered;
    private bool _pressed;

    public int CornerRadius { get; set; } = 10;
    public Color NormalColor { get; set; } = Color.FromArgb(34, 47, 72);
    public Color HoverColor { get; set; } = Color.FromArgb(46, 62, 94);
    public Color BorderTint { get; set; } = Color.FromArgb(72, 92, 130);

    public GlassActionButton()
    {
        FlatStyle = FlatStyle.Flat;
        FlatAppearance.BorderSize = 0;
        Cursor = Cursors.Hand;
        ForeColor = LinklyTheme.TextPrimary;
        Font = LinklyTheme.UiFont(9f, FontStyle.Bold);
        SetStyle(
            ControlStyles.AllPaintingInWmPaint |
            ControlStyles.UserPaint |
            ControlStyles.OptimizedDoubleBuffer |
            ControlStyles.ResizeRedraw,
            true);
    }

    protected override void OnMouseEnter(EventArgs e)
    {
        _hovered = true;
        Invalidate();
        base.OnMouseEnter(e);
    }

    protected override void OnMouseLeave(EventArgs e)
    {
        _hovered = false;
        _pressed = false;
        Invalidate();
        base.OnMouseLeave(e);
    }

    protected override void OnMouseDown(MouseEventArgs mevent)
    {
        _pressed = true;
        Invalidate();
        base.OnMouseDown(mevent);
    }

    protected override void OnMouseUp(MouseEventArgs mevent)
    {
        _pressed = false;
        Invalidate();
        base.OnMouseUp(mevent);
    }

    protected override void OnPaint(PaintEventArgs pevent)
    {
        pevent.Graphics.SmoothingMode = SmoothingMode.AntiAlias;
        pevent.Graphics.TextRenderingHint = TextRenderingHint.ClearTypeGridFit;

        using var clearBrush = new SolidBrush(Parent?.BackColor == Color.Transparent ? LinklyTheme.GlassFill : (Parent?.BackColor ?? LinklyTheme.ObsidianBg));
        pevent.Graphics.FillRectangle(clearBrush, ClientRectangle);

        var rect = new Rectangle(0, 0, Math.Max(1, Width - 1), Math.Max(1, Height - 1));
        using var path = LinklyTheme.CreateRoundedRect(rect, CornerRadius);

        Color fill = !Enabled
            ? Color.FromArgb(26, 33, 49)
            : _pressed
                ? ControlPaint.Dark(NormalColor, 0.12f)
                : _hovered
                    ? HoverColor
                    : NormalColor;

        using var bgBrush = new SolidBrush(fill);
        pevent.Graphics.FillPath(bgBrush, path);

        using var borderPen = new Pen(Enabled ? BorderTint : Color.FromArgb(40, 52, 74), 1f);
        pevent.Graphics.DrawPath(borderPen, path);

        Color fg = Enabled ? ForeColor : LinklyTheme.TextMuted;
        TextRenderer.DrawText(
            pevent.Graphics,
            Text,
            Font,
            rect,
            fg,
            TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter | TextFormatFlags.EndEllipsis);
    }
}
