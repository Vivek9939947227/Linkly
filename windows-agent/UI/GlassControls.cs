using System;
using System.Collections.Concurrent;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Text;
using System.Linq;
using System.Runtime.InteropServices;
using System.Windows.Forms;
using Microsoft.Win32;

namespace LinklyAgent.UI;

internal enum LinklyThemeMode
{
    System,
    Light,
    Dark
}

internal enum FluentNavIcon
{
    Connection,
    Keyboard,
    FileShare,
    Remote,
    Screen,
    Camera,
    Settings
}

internal static class LinklyTheme
{
    public static LinklyThemeMode CurrentMode { get; private set; } = LinklyThemeMode.System;
    public static bool IsDark => CurrentMode switch
    {
        LinklyThemeMode.Dark => true,
        LinklyThemeMode.Light => false,
        _ => IsOsDarkMode()
    };

    public static void SetTheme(LinklyThemeMode mode) => CurrentMode = mode;

    private static bool IsOsDarkMode()
    {
        try
        {
            using var key = Registry.CurrentUser.OpenSubKey(@"SOFTWARE\Microsoft\Windows\CurrentVersion\Themes\Personalize");
            object? val = key?.GetValue("AppsUseLightTheme");
            if (val is int i) return i == 0;
        }
        catch
        {
        }
        return false;
    }

    public static Color BgTop => IsDark ? Color.FromArgb(32, 32, 32) : Color.FromArgb(243, 243, 243);
    public static Color BgMid => BgTop;
    public static Color BgBottom => BgTop;

    public static Color ObsidianBg => BgTop;
    public static Color AuroraNavy => BgTop;
    public static Color SidebarBg => IsDark ? Color.FromArgb(32, 32, 32) : Color.FromArgb(243, 243, 243);
    public static Color SidebarBorder => IsDark ? Color.FromArgb(52, 52, 52) : Color.FromArgb(229, 229, 229);
    public static Color GlassFill => IsDark ? Color.FromArgb(43, 43, 43) : Color.FromArgb(255, 255, 255);
    public static Color GlassFillBottom => GlassFill;
    public static Color GlassFillElevated => IsDark ? Color.FromArgb(54, 54, 54) : Color.FromArgb(249, 249, 249);
    public static Color GlassInputBg => IsDark ? Color.FromArgb(35, 35, 35) : Color.FromArgb(255, 255, 255);
    public static Color GlassBorder => IsDark ? Color.FromArgb(56, 56, 56) : Color.FromArgb(229, 229, 229);
    public static Color GlassBorderHover => IsDark ? Color.FromArgb(96, 205, 255) : Color.FromArgb(0, 103, 192);
    public static Color GlassHighlight => IsDark ? Color.FromArgb(24, 255, 255, 255) : Color.FromArgb(255, 255, 255);
    public static Color SpecularRimTop => IsDark ? Color.FromArgb(56, 56, 56) : Color.FromArgb(229, 229, 229);
    public static Color PillFillColor => IsDark ? Color.FromArgb(43, 43, 43) : Color.FromArgb(255, 255, 255);
    public static Color PillBorderColor => IsDark ? Color.FromArgb(62, 62, 62) : Color.FromArgb(229, 229, 229);
    public static Color NavSelectedBg => IsDark ? Color.FromArgb(48, 48, 48) : Color.FromArgb(234, 234, 234);
    public static Color NavHoverBg => IsDark ? Color.FromArgb(42, 42, 42) : Color.FromArgb(238, 238, 238);

    public static readonly Color AccentBlue = Color.FromArgb(0, 103, 192);
    public static Color AccentPrimary => IsDark ? Color.FromArgb(96, 205, 255) : Color.FromArgb(0, 103, 192);
    public static Color AccentPrimaryHover => IsDark ? Color.FromArgb(76, 194, 255) : Color.FromArgb(0, 95, 184);
    public static readonly Color AccentCyan = Color.FromArgb(0, 120, 212);
    public static Color Emerald => IsDark ? Color.FromArgb(108, 203, 95) : Color.FromArgb(15, 123, 15);
    public static Color Amber => IsDark ? Color.FromArgb(252, 225, 0) : Color.FromArgb(157, 93, 0);
    public static Color Rose => IsDark ? Color.FromArgb(255, 153, 164) : Color.FromArgb(196, 43, 28);
    public static Color DangerBg => IsDark ? Color.FromArgb(68, 39, 41) : Color.FromArgb(253, 231, 233);
    public static Color DangerHover => IsDark ? Color.FromArgb(88, 48, 51) : Color.FromArgb(250, 214, 217);
    public static Color DangerText => IsDark ? Color.FromArgb(255, 153, 164) : Color.FromArgb(196, 43, 28);
    public static Color DangerBorder => IsDark ? Color.FromArgb(110, 62, 66) : Color.FromArgb(241, 186, 190);

    public static Color TextPrimary => IsDark ? Color.FromArgb(255, 255, 255) : Color.FromArgb(26, 26, 26);
    public static Color TextSecondary => IsDark ? Color.FromArgb(179, 179, 179) : Color.FromArgb(93, 93, 93);
    public static Color TextMuted => IsDark ? Color.FromArgb(138, 138, 138) : Color.FromArgb(110, 110, 110);

    private static readonly string PreferredUiFont = ResolveUiFontFamily();

    private static string ResolveUiFontFamily()
    {
        try
        {
            using var installed = new InstalledFontCollection();
            foreach (string candidate in new[] { "Segoe UI Variable Text", "Segoe UI Variable Display", "Segoe UI" })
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

    private static readonly ConcurrentDictionary<(string Family, float Size, FontStyle Style), Font> FontCache = new();

    public static Font UiFont(float size, FontStyle style = FontStyle.Regular) =>
        FontCache.GetOrAdd((PreferredUiFont, size, style), static k => new Font(k.Family, k.Size, k.Style));

    public static Font MonoFont(float size, FontStyle style = FontStyle.Regular) =>
        FontCache.GetOrAdd(("Consolas", size, style), static k => new Font(k.Family, k.Size, k.Style));

    public static GraphicsPath CreateRoundedRect(Rectangle bounds, int radius)
    {
        int r = Math.Max(1, Math.Min(radius, Math.Min(bounds.Width, bounds.Height) / 2));
        int d = Math.Max(2, r * 2);
        var path = new GraphicsPath();
        path.AddArc(bounds.X, bounds.Y, d, d, 180, 90);
        path.AddArc(bounds.Right - d, bounds.Y, d, d, 270, 90);
        path.AddArc(bounds.Right - d, bounds.Bottom - d, d, d, 0, 90);
        path.AddArc(bounds.X, bounds.Bottom - d, d, d, 90, 90);
        path.CloseFigure();
        return path;
    }

    public static void PaintAuroraBackdrop(Graphics g, Rectangle bounds)
    {
        if (bounds.Width <= 0 || bounds.Height <= 0) return;
        using var bg = new SolidBrush(BgTop);
        g.FillRectangle(bg, bounds);
    }

    public static void DrawFluentIcon(Graphics g, FluentNavIcon icon, RectangleF rect, Color color)
    {
        g.SmoothingMode = SmoothingMode.AntiAlias;
        using var pen = new Pen(color, 1.5f)
        {
            StartCap = LineCap.Round,
            EndCap = LineCap.Round,
            LineJoin = LineJoin.Round
        };
        float x = rect.X;
        float y = rect.Y;
        float w = rect.Width;
        float h = rect.Height;

        switch (icon)
        {
            case FluentNavIcon.Connection:
                g.DrawRectangle(pen, x + w * 0.12f, y + h * 0.22f, w * 0.44f, h * 0.56f);
                g.DrawRectangle(pen, x + w * 0.44f, y + h * 0.22f, w * 0.44f, h * 0.56f);
                break;
            case FluentNavIcon.Keyboard:
                g.DrawRectangle(pen, x + 1f, y + h * 0.22f, w - 2f, h * 0.56f);
                g.DrawLine(pen, x + w * 0.22f, y + h * 0.42f, x + w * 0.78f, y + h * 0.42f);
                g.DrawLine(pen, x + w * 0.28f, y + h * 0.62f, x + w * 0.72f, y + h * 0.62f);
                break;
            case FluentNavIcon.FileShare:
                g.DrawRectangle(pen, x + w * 0.18f, y + h * 0.14f, w * 0.64f, h * 0.72f);
                g.DrawLine(pen, x + w * 0.50f, y + h * 0.66f, x + w * 0.50f, y + h * 0.34f);
                g.DrawLine(pen, x + w * 0.35f, y + h * 0.48f, x + w * 0.50f, y + h * 0.34f);
                g.DrawLine(pen, x + w * 0.65f, y + h * 0.48f, x + w * 0.50f, y + h * 0.34f);
                break;
            case FluentNavIcon.Remote:
                g.DrawRectangle(pen, x + 1f, y + h * 0.16f, w - 2f, h * 0.56f);
                g.DrawLine(pen, x + w * 0.34f, y + h * 0.84f, x + w * 0.66f, y + h * 0.84f);
                g.DrawLine(pen, x + w * 0.50f, y + h * 0.72f, x + w * 0.50f, y + h * 0.84f);
                break;
            case FluentNavIcon.Screen:
                g.DrawRectangle(pen, x + 1f, y + h * 0.20f, w * 0.58f, h * 0.60f);
                g.DrawRectangle(pen, x + w * 0.48f, y + h * 0.34f, w * 0.46f, h * 0.46f);
                break;
            case FluentNavIcon.Camera:
                g.DrawRectangle(pen, x + 1f, y + h * 0.26f, w * 0.66f, h * 0.52f);
                g.DrawPolygon(pen, new[]
                {
                    new PointF(x + w * 0.67f, y + h * 0.44f),
                    new PointF(x + w - 1f, y + h * 0.30f),
                    new PointF(x + w - 1f, y + h * 0.72f),
                    new PointF(x + w * 0.67f, y + h * 0.58f)
                });
                break;
            case FluentNavIcon.Settings:
                g.DrawEllipse(pen, x + w * 0.28f, y + h * 0.28f, w * 0.44f, h * 0.44f);
                g.DrawEllipse(pen, x + w * 0.10f, y + h * 0.10f, w * 0.80f, h * 0.80f);
                break;
        }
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
    private const int DWMSBT_TABBEDWINDOW = 4;    // Mica Alt

    [DllImport("dwmapi.dll")]
    private static extern int DwmSetWindowAttribute(IntPtr hwnd, int attr, ref int attrValue, int attrSize);

    public static bool IsWindows11OrNewer => Environment.OSVersion.Version.Build >= 22000;

    public static void ApplyBackdrop(Form form, int backdropMode = 0, bool? darkOverride = null)
    {
        if (form.IsDisposed || !form.IsHandleCreated) return;
        try
        {
            int dark = (darkOverride ?? LinklyTheme.IsDark) ? 1 : 0;
            _ = DwmSetWindowAttribute(form.Handle, DWMWA_USE_IMMERSIVE_DARK_MODE, ref dark, sizeof(int));

            if (IsWindows11OrNewer)
            {
                int corner = DWMWCP_ROUND;
                _ = DwmSetWindowAttribute(form.Handle, DWMWA_WINDOW_CORNER_PREFERENCE, ref corner, sizeof(int));

                int backdrop = backdropMode switch
                {
                    1 => DWMSBT_TRANSIENTWINDOW,
                    2 => DWMSBT_TABBEDWINDOW,
                    _ => DWMSBT_MAINWINDOW
                };
                _ = DwmSetWindowAttribute(form.Handle, DWMWA_SYSTEMBACKDROP_TYPE, ref backdrop, sizeof(int));
            }
        }
        catch
        {
        }
    }

    public static void ApplyBackdrop(Form form, bool useAcrylic) =>
        ApplyBackdrop(form, useAcrylic ? 1 : 0);
}

internal sealed class GlassCard : Panel
{
    public int CornerRadius { get; set; } = 10;
    public Color? CustomFillTop { get; set; }
    public Color? CustomFillBottom { get; set; }
    public Color? CustomBorderColor { get; set; }
    public bool AccentGlow { get; set; }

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
        var shadowRect = new Rectangle(0, 1, Math.Max(4, Width - 1), Math.Max(4, Height - 2));
        using var shadowPath = LinklyTheme.CreateRoundedRect(shadowRect, CornerRadius);
        using var shadowBrush = new SolidBrush(LinklyTheme.IsDark ? Color.FromArgb(40, 0, 0, 0) : Color.FromArgb(14, 0, 0, 0));
        e.Graphics.FillPath(shadowBrush, shadowPath);

        var rect = new Rectangle(0, 0, Math.Max(4, Width - 1), Math.Max(4, Height - 2));
        using var path = LinklyTheme.CreateRoundedRect(rect, CornerRadius);

        Color fill = CustomFillTop ?? LinklyTheme.GlassFill;
        Color borderCol = CustomBorderColor ?? LinklyTheme.GlassBorder;

        using var fillBrush = new SolidBrush(fill);
        e.Graphics.FillPath(fillBrush, path);

        using var borderPen = new Pen(borderCol, 1f);
        e.Graphics.DrawPath(borderPen, path);
    }
}

internal sealed class LiquidPillBadge : Control
{
    public Color DotColor { get; set; } = LinklyTheme.Amber;

    public LiquidPillBadge()
    {
        Size = new Size(190, 28);
        SetStyle(
            ControlStyles.AllPaintingInWmPaint |
            ControlStyles.UserPaint |
            ControlStyles.OptimizedDoubleBuffer |
            ControlStyles.ResizeRedraw |
            ControlStyles.SupportsTransparentBackColor,
            true);
        BackColor = Color.Transparent;
        Font = LinklyTheme.UiFont(8.5f, FontStyle.Bold);
    }

    protected override void OnPaint(PaintEventArgs e)
    {
        e.Graphics.SmoothingMode = SmoothingMode.AntiAlias;
        e.Graphics.TextRenderingHint = TextRenderingHint.ClearTypeGridFit;

        var rect = new Rectangle(0, 0, Math.Max(4, Width - 1), Math.Max(4, Height - 1));
        using var path = LinklyTheme.CreateRoundedRect(rect, 6);
        using var bg = new SolidBrush(LinklyTheme.PillFillColor);
        e.Graphics.FillPath(bg, path);

        using var border = new Pen(LinklyTheme.PillBorderColor, 1f);
        e.Graphics.DrawPath(border, path);

        using var dot = new SolidBrush(DotColor);
        e.Graphics.FillEllipse(dot, 10, (Height - 8) / 2, 8, 8);

        TextRenderer.DrawText(
            e.Graphics,
            Text,
            Font,
            new Rectangle(24, 0, Math.Max(10, Width - 30), Height),
            LinklyTheme.TextPrimary,
            TextFormatFlags.VerticalCenter | TextFormatFlags.Left | TextFormatFlags.EndEllipsis);
    }
}

internal sealed class LiquidProgressBar : Control
{
    private int _value;
    public int Value
    {
        get => _value;
        set
        {
            int clamped = Math.Clamp(value, 0, 100);
            if (_value == clamped) return;
            _value = clamped;
            Invalidate();
        }
    }

    public LiquidProgressBar()
    {
        Size = new Size(400, 6);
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
        var trackRect = new Rectangle(0, 0, Math.Max(4, Width - 1), Math.Max(4, Height - 1));
        using var trackPath = LinklyTheme.CreateRoundedRect(trackRect, Height / 2);
        Color trackFill = LinklyTheme.IsDark ? Color.FromArgb(62, 62, 62) : Color.FromArgb(229, 229, 229);
        using var trackBrush = new SolidBrush(trackFill);
        e.Graphics.FillPath(trackBrush, trackPath);

        if (_value > 0)
        {
            int fillW = Math.Max(Height, (int)((Width - 1) * (_value / 100.0)));
            var fillRect = new Rectangle(0, 0, Math.Min(Width - 1, fillW), Math.Max(4, Height - 1));
            using var fillPath = LinklyTheme.CreateRoundedRect(fillRect, Height / 2);
            using var fillBrush = new SolidBrush(LinklyTheme.AccentPrimary);
            e.Graphics.FillPath(fillBrush, fillPath);
        }
    }
}

internal sealed class GlassNavItem : Control
{
    private bool _hovered;
    private bool _selected;
    private float _hoverProgress;
    private readonly System.Windows.Forms.Timer _animTimer;

    public FluentNavIcon NavIcon { get; set; }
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

    public GlassNavItem(string text, FluentNavIcon navIcon = FluentNavIcon.Connection)
    {
        Text = text;
        NavIcon = navIcon;
        Size = new Size(186, 38);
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

        var rect = new Rectangle(1, 1, Math.Max(4, Width - 3), Math.Max(4, Height - 3));
        using var path = LinklyTheme.CreateRoundedRect(rect, 6);

        if (_selected)
        {
            using var selBg = new SolidBrush(LinklyTheme.NavSelectedBg);
            e.Graphics.FillPath(selBg, path);

            // Authentic Windows 11 NavigationView 3px left vertical accent pill
            var pillRect = new Rectangle(2, Math.Max(6, (Height - 18) / 2), 3, 18);
            using var pillPath = LinklyTheme.CreateRoundedRect(pillRect, 2);
            using var pillBrush = new SolidBrush(LinklyTheme.AccentPrimary);
            e.Graphics.FillPath(pillBrush, pillPath);
        }
        else if (_hoverProgress > 0.01f)
        {
            int alpha = (int)(255 * _hoverProgress);
            using var hovBg = new SolidBrush(Color.FromArgb(alpha, LinklyTheme.NavHoverBg));
            e.Graphics.FillPath(hovBg, path);
        }

        Color iconColor = _selected ? LinklyTheme.AccentPrimary : LinklyTheme.TextSecondary;
        LinklyTheme.DrawFluentIcon(e.Graphics, NavIcon, new RectangleF(14f, (Height - 15f) / 2f, 15f, 15f), iconColor);

        int textLeft = 38;
        if (AccentDotColor != Color.Empty)
        {
            using var dotBrush = new SolidBrush(AccentDotColor);
            e.Graphics.FillEllipse(dotBrush, Width - 14, (Height - 6) / 2, 6, 6);
        }

        Color fg = _selected
            ? LinklyTheme.TextPrimary
            : (_hovered ? LinklyTheme.TextPrimary : LinklyTheme.TextSecondary);
        var textBounds = new Rectangle(textLeft, 0, Math.Max(20, Width - textLeft - 12), Height);
        TextRenderer.DrawText(
            e.Graphics,
            Text,
            _selected ? LinklyTheme.UiFont(9.5f, FontStyle.Bold) : Font,
            textBounds,
            fg,
            TextFormatFlags.VerticalCenter | TextFormatFlags.Left | TextFormatFlags.EndEllipsis);
    }

    protected override void Dispose(bool disposing)
    {
        if (disposing)
        {
            _animTimer.Stop();
            _animTimer.Dispose();
        }
        base.Dispose(disposing);
    }
}

internal sealed class GlassActionButton : Button
{
    private bool _hovered;
    private bool _pressed;

    public int CornerRadius { get; set; } = 6;
    public bool IsPrimaryAccent { get; set; }
    public bool IsDanger { get; set; }
    public Color? NormalColor { get; set; }
    public Color? HoverColor { get; set; }
    public Color? BorderTint { get; set; }

    public GlassActionButton()
    {
        FlatStyle = FlatStyle.Flat;
        FlatAppearance.BorderSize = 0;
        Cursor = Cursors.Hand;
        Font = LinklyTheme.UiFont(9f, FontStyle.Bold);
        SetStyle(
            ControlStyles.AllPaintingInWmPaint |
            ControlStyles.UserPaint |
            ControlStyles.OptimizedDoubleBuffer |
            ControlStyles.ResizeRedraw |
            ControlStyles.SupportsTransparentBackColor,
            true);
        BackColor = Color.Transparent;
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

        var rect = new Rectangle(0, 0, Math.Max(4, Width - 1), Math.Max(4, Height - 1));
        using var path = LinklyTheme.CreateRoundedRect(rect, CornerRadius);

        Color baseNorm = NormalColor ?? (IsPrimaryAccent
            ? LinklyTheme.AccentPrimary
            : IsDanger
                ? LinklyTheme.DangerBg
                : LinklyTheme.GlassFillElevated);
        Color baseHov = HoverColor ?? (IsPrimaryAccent
            ? LinklyTheme.AccentPrimaryHover
            : IsDanger
                ? LinklyTheme.DangerHover
                : (LinklyTheme.IsDark ? Color.FromArgb(62, 62, 62) : Color.FromArgb(242, 242, 242)));
        Color baseBorder = BorderTint ?? (IsPrimaryAccent
            ? LinklyTheme.AccentPrimary
            : IsDanger
                ? LinklyTheme.DangerBorder
                : LinklyTheme.GlassBorder);

        Color fill = !Enabled
            ? (LinklyTheme.IsDark ? Color.FromArgb(40, 40, 40) : Color.FromArgb(240, 240, 240))
            : _pressed
                ? ControlPaint.Dark(baseNorm, 0.08f)
                : _hovered
                    ? baseHov
                    : baseNorm;

        using var bgBrush = new SolidBrush(fill);
        pevent.Graphics.FillPath(bgBrush, path);

        using var borderPen = new Pen(Enabled ? baseBorder : LinklyTheme.GlassBorder, 1f);
        pevent.Graphics.DrawPath(borderPen, path);

        Color fg = !Enabled
            ? LinklyTheme.TextMuted
            : IsPrimaryAccent
                ? (LinklyTheme.IsDark ? Color.FromArgb(16, 20, 24) : Color.White)
                : IsDanger
                    ? LinklyTheme.DangerText
                    : LinklyTheme.TextPrimary;

        TextRenderer.DrawText(
            pevent.Graphics,
            Text,
            Font,
            rect,
            fg,
            TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter | TextFormatFlags.EndEllipsis);
    }
}
