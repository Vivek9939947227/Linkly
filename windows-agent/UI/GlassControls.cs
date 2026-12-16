using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Text;
using System.Linq;
using System.Runtime.InteropServices;
using System.Windows.Forms;

namespace LinklyAgent.UI;

internal enum LinklyThemeMode
{
    CrystalLight,
    MidnightLiquid
}

internal static class LinklyTheme
{
    public static LinklyThemeMode CurrentMode { get; private set; } = LinklyThemeMode.CrystalLight;
    public static bool IsDark => CurrentMode == LinklyThemeMode.MidnightLiquid;

    public static void SetTheme(LinklyThemeMode mode) => CurrentMode = mode;

    public static Color BgTop => IsDark ? Color.FromArgb(10, 22, 56) : Color.FromArgb(224, 242, 254);
    public static Color BgMid => IsDark ? Color.FromArgb(13, 24, 52) : Color.FromArgb(245, 243, 255);
    public static Color BgBottom => IsDark ? Color.FromArgb(5, 8, 20) : Color.FromArgb(255, 255, 255);

    public static Color ObsidianBg => BgTop;
    public static Color AuroraNavy => BgBottom;
    public static Color SidebarBg => IsDark ? Color.FromArgb(10, 18, 40) : Color.FromArgb(236, 245, 255);
    public static Color SidebarBorder => IsDark ? Color.FromArgb(56, 255, 255, 255) : Color.FromArgb(180, 255, 255, 255);
    public static Color GlassFill => IsDark ? Color.FromArgb(215, 22, 34, 62) : Color.FromArgb(232, 255, 255, 255);
    public static Color GlassFillBottom => IsDark ? Color.FromArgb(220, 13, 21, 42) : Color.FromArgb(208, 248, 252, 255);
    public static Color GlassFillElevated => IsDark ? Color.FromArgb(28, 42, 74) : Color.FromArgb(236, 244, 253);
    public static Color GlassInputBg => IsDark ? Color.FromArgb(12, 20, 42) : Color.FromArgb(255, 255, 255);
    public static Color GlassBorder => IsDark ? Color.FromArgb(64, 148, 192, 255) : Color.FromArgb(215, 255, 255, 255);
    public static Color GlassBorderHover => IsDark ? Color.FromArgb(96, 150, 220) : Color.FromArgb(0, 122, 255);
    public static Color GlassHighlight => IsDark ? Color.FromArgb(96, 255, 255, 255) : Color.FromArgb(245, 255, 255, 255);
    public static Color SpecularRimTop => IsDark ? Color.FromArgb(92, 255, 255, 255) : Color.FromArgb(250, 255, 255, 255);
    public static Color PillFillColor => IsDark ? Color.FromArgb(205, 18, 30, 56) : Color.FromArgb(235, 255, 255, 255);
    public static Color PillBorderColor => IsDark ? Color.FromArgb(72, 255, 255, 255) : Color.FromArgb(190, 214, 238);
    public static Color NavSelectedStart => IsDark ? Color.FromArgb(88, 0, 122, 255) : Color.FromArgb(0, 122, 255);
    public static Color NavSelectedEnd => IsDark ? Color.FromArgb(64, 56, 189, 248) : Color.FromArgb(29, 142, 255);

    public static readonly Color AccentBlue = Color.FromArgb(0, 122, 255);
    public static readonly Color AccentBlueHover = Color.FromArgb(16, 136, 255);
    public static readonly Color AccentCyan = Color.FromArgb(56, 189, 248);
    public static readonly Color AccentViolet = Color.FromArgb(124, 58, 237);
    public static readonly Color Emerald = Color.FromArgb(16, 185, 129);
    public static readonly Color Amber = Color.FromArgb(245, 158, 11);
    public static readonly Color Rose = Color.FromArgb(244, 63, 94);
    public static Color DangerBg => IsDark ? Color.FromArgb(127, 29, 29) : Color.FromArgb(254, 226, 226);
    public static Color DangerHover => IsDark ? Color.FromArgb(153, 36, 36) : Color.FromArgb(254, 202, 202);
    public static Color DangerText => IsDark ? Color.FromArgb(254, 226, 226) : Color.FromArgb(185, 28, 28);
    public static Color DangerBorder => IsDark ? Color.FromArgb(148, 244, 63, 94) : Color.FromArgb(252, 165, 165);

    public static Color TextPrimary => IsDark ? Color.FromArgb(248, 250, 252) : Color.FromArgb(15, 23, 42);
    public static Color TextSecondary => IsDark ? Color.FromArgb(180, 198, 226) : Color.FromArgb(71, 85, 105);
    public static Color TextMuted => IsDark ? Color.FromArgb(126, 146, 178) : Color.FromArgb(100, 116, 139);

    private static readonly string PreferredUiFont = ResolveUiFontFamily();

    private static string ResolveUiFontFamily()
    {
        try
        {
            using var installed = new InstalledFontCollection();
            foreach (string candidate in new[] { "Segoe UI Variable Display", "Segoe UI Variable Text", "Segoe UI" })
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
        g.SmoothingMode = SmoothingMode.AntiAlias;
        using var baseGrad = new LinearGradientBrush(bounds, BgTop, BgBottom, LinearGradientMode.ForwardDiagonal);
        g.FillRectangle(baseGrad, bounds);

        if (IsDark)
        {
            // Midnight Liquid: deep midnight canvas with radiant cobalt, ice-cyan & indigo aurora orbs
            PaintGlowOrb(g, new Rectangle(-120, -100, 480, 460), Color.FromArgb(88, 29, 78, 216));
            PaintGlowOrb(g, new Rectangle(bounds.Width - 280, bounds.Height - 260, 440, 440), Color.FromArgb(68, 2, 132, 199));
            PaintGlowOrb(g, new Rectangle(bounds.Width / 2 - 200, -70, 400, 320), Color.FromArgb(52, 79, 70, 229));
        }
        else
        {
            // Crystal Light: luminous multi-pastel mesh (#E0F2FE / #F5F3FF / #DBEAFE / #FFFFFF)
            PaintGlowOrb(g, new Rectangle(-100, -90, 480, 460), Color.FromArgb(145, 186, 230, 253));
            PaintGlowOrb(g, new Rectangle(bounds.Width - 320, -60, 460, 420), Color.FromArgb(135, 221, 214, 254));
            PaintGlowOrb(g, new Rectangle(bounds.Width / 3, bounds.Height - 260, 460, 380), Color.FromArgb(125, 219, 234, 254));
        }
    }

    private static void PaintGlowOrb(Graphics g, Rectangle rect, Color centerColor)
    {
        using var path = new GraphicsPath();
        path.AddEllipse(rect);
        using var brush = new PathGradientBrush(path)
        {
            CenterColor = centerColor,
            SurroundColors = new[] { Color.Transparent }
        };
        g.FillEllipse(brush, rect);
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
            // Clean GDI+ Crystal Light / Midnight Liquid fallback on Windows 10
        }
    }

    public static void ApplyBackdrop(Form form, bool useAcrylic) =>
        ApplyBackdrop(form, useAcrylic ? 1 : 0);
}

internal sealed class GlassCard : Panel
{
    public int CornerRadius { get; set; } = 22;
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
        var rect = new Rectangle(0, 0, Math.Max(4, Width - 1), Math.Max(4, Height - 1));
        using var path = LinklyTheme.CreateRoundedRect(rect, CornerRadius);

        Color fillTop = CustomFillTop ?? LinklyTheme.GlassFill;
        Color fillBot = CustomFillBottom ?? LinklyTheme.GlassFillBottom;
        Color borderCol = CustomBorderColor ?? LinklyTheme.GlassBorder;

        // Layer 1: Translucent vertical liquid glass fill
        using var fill = new LinearGradientBrush(rect, fillTop, fillBot, LinearGradientMode.Vertical);
        e.Graphics.FillPath(fill, path);

        // Optional subtle specular corner sheen
        if (AccentGlow)
        {
            var sheenRect = new Rectangle(0, 0, Math.Max(12, Width), Math.Max(12, Height / 2));
            using var sheen = new LinearGradientBrush(
                sheenRect,
                LinklyTheme.IsDark ? Color.FromArgb(30, 56, 189, 248) : Color.FromArgb(65, 255, 255, 255),
                Color.Transparent,
                LinearGradientMode.ForwardDiagonal);
            e.Graphics.SetClip(path);
            e.Graphics.FillRectangle(sheen, sheenRect);
            e.Graphics.ResetClip();
        }

        // Layer 2: Specular perimeter rim (1.5px crisp edge)
        using var borderPen = new Pen(borderCol, 1.5f);
        e.Graphics.DrawPath(borderPen, path);

        // Layer 3: Top & left light-refraction highlight
        int inset = Math.Min(CornerRadius, Math.Max(4, Width / 3));
        using var topHi = new Pen(LinklyTheme.SpecularRimTop, 1.2f);
        e.Graphics.DrawLine(topHi, inset, 1, Math.Max(inset, Width - inset), 1);

        int vInset = Math.Min(CornerRadius, Math.Max(4, Height / 3));
        using var leftHi = new Pen(LinklyTheme.IsDark ? Color.FromArgb(36, 255, 255, 255) : Color.FromArgb(160, 255, 255, 255), 1f);
        e.Graphics.DrawLine(leftHi, 1, vInset, 1, Math.Max(vInset, Height - vInset));
    }
}

internal sealed class LiquidPillBadge : Control
{
    public Color DotColor { get; set; } = LinklyTheme.Amber;

    public LiquidPillBadge()
    {
        Size = new Size(190, 30);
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
        using var path = LinklyTheme.CreateRoundedRect(rect, Height / 2);
        using var bg = new SolidBrush(LinklyTheme.PillFillColor);
        e.Graphics.FillPath(bg, path);

        using var border = new Pen(LinklyTheme.PillBorderColor, 1f);
        e.Graphics.DrawPath(border, path);

        using var dot = new SolidBrush(DotColor);
        e.Graphics.FillEllipse(dot, 12, (Height - 8) / 2, 8, 8);

        TextRenderer.DrawText(
            e.Graphics,
            Text,
            Font,
            new Rectangle(26, 0, Math.Max(10, Width - 34), Height),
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
        Size = new Size(400, 10);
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
        Color trackFill = LinklyTheme.IsDark ? Color.FromArgb(180, 15, 23, 42) : Color.FromArgb(226, 232, 240);
        Color trackStroke = LinklyTheme.IsDark ? Color.FromArgb(50, 148, 163, 184) : Color.FromArgb(203, 213, 225);
        using var trackBrush = new SolidBrush(trackFill);
        e.Graphics.FillPath(trackBrush, trackPath);
        using var trackBorder = new Pen(trackStroke, 1f);
        e.Graphics.DrawPath(trackBorder, trackPath);

        if (_value > 0)
        {
            int fillW = Math.Max(Height, (int)((Width - 1) * (_value / 100.0)));
            var fillRect = new Rectangle(0, 0, Math.Min(Width - 1, fillW), Math.Max(4, Height - 1));
            using var fillPath = LinklyTheme.CreateRoundedRect(fillRect, Height / 2);
            using var fillBrush = new LinearGradientBrush(
                fillRect,
                LinklyTheme.AccentBlue,
                LinklyTheme.AccentCyan,
                LinearGradientMode.Horizontal);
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

    public string BadgeText { get; set; } = "";
    public string GlyphText { get; set; } = "●";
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

    public GlassNavItem(string text, string glyphText = "●")
    {
        Text = text;
        GlyphText = glyphText;
        Size = new Size(216, 42);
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
        using var path = LinklyTheme.CreateRoundedRect(rect, 14);

        if (_selected)
        {
            using var selBg = new LinearGradientBrush(
                rect,
                LinklyTheme.NavSelectedStart,
                LinklyTheme.NavSelectedEnd,
                LinearGradientMode.Horizontal);
            e.Graphics.FillPath(selBg, path);

            using var selBorder = new Pen(LinklyTheme.IsDark ? Color.FromArgb(148, 96, 165, 250) : Color.FromArgb(0, 122, 255), 1f);
            e.Graphics.DrawPath(selBorder, path);
        }
        else if (_hoverProgress > 0.01f)
        {
            int alpha = (int)((LinklyTheme.IsDark ? 30 : 170) * _hoverProgress);
            using var hovBg = new SolidBrush(Color.FromArgb(alpha, 255, 255, 255));
            e.Graphics.FillPath(hovBg, path);
        }

        // Translucent 24x24 icon orb
        var orbRect = new Rectangle(12, (Height - 24) / 2, 24, 24);
        Color orbFill = _selected
            ? Color.FromArgb(64, 255, 255, 255)
            : LinklyTheme.IsDark ? Color.FromArgb(24, 255, 255, 255) : Color.FromArgb(215, 232, 252);
        using var orbBg = new SolidBrush(orbFill);
        e.Graphics.FillEllipse(orbBg, orbRect);
        TextRenderer.DrawText(
            e.Graphics,
            GlyphText,
            LinklyTheme.UiFont(9f, FontStyle.Bold),
            orbRect,
            _selected ? Color.White : (LinklyTheme.IsDark ? LinklyTheme.AccentCyan : LinklyTheme.AccentBlue),
            TextFormatFlags.HorizontalCenter | TextFormatFlags.VerticalCenter);

        int textLeft = 44;
        if (AccentDotColor != Color.Empty)
        {
            using var dotBrush = new SolidBrush(AccentDotColor);
            e.Graphics.FillEllipse(dotBrush, Width - 16, (Height - 7) / 2, 7, 7);
        }

        Color fg = _selected
            ? Color.White
            : (_hovered ? LinklyTheme.TextPrimary : LinklyTheme.TextSecondary);
        var textBounds = new Rectangle(textLeft, 0, Math.Max(20, Width - textLeft - 14), Height);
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
        if (disposing) _animTimer.Dispose();
        base.Dispose(disposing);
    }
}

internal sealed class GlassActionButton : Button
{
    private bool _hovered;
    private bool _pressed;

    public int CornerRadius { get; set; } = 16;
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
            ? LinklyTheme.AccentBlue
            : IsDanger
                ? LinklyTheme.DangerBg
                : LinklyTheme.GlassFillElevated);
        Color baseHov = HoverColor ?? (IsPrimaryAccent
            ? LinklyTheme.AccentBlueHover
            : IsDanger
                ? LinklyTheme.DangerHover
                : (LinklyTheme.IsDark ? Color.FromArgb(46, 66, 104) : Color.FromArgb(255, 255, 255)));
        Color baseBorder = BorderTint ?? (IsPrimaryAccent
            ? LinklyTheme.AccentCyan
            : IsDanger
                ? LinklyTheme.DangerBorder
                : LinklyTheme.GlassBorder);

        Color fill = !Enabled
            ? (LinklyTheme.IsDark ? Color.FromArgb(24, 32, 50) : Color.FromArgb(226, 232, 240))
            : _pressed
                ? ControlPaint.Dark(baseNorm, 0.12f)
                : _hovered
                    ? baseHov
                    : baseNorm;

        using var bgBrush = new LinearGradientBrush(
            rect,
            ControlPaint.Light(fill, 0.06f),
            fill,
            LinearGradientMode.Vertical);
        pevent.Graphics.FillPath(bgBrush, path);

        using var borderPen = new Pen(Enabled ? baseBorder : (LinklyTheme.IsDark ? Color.FromArgb(44, 56, 80) : Color.FromArgb(203, 213, 225)), 1f);
        pevent.Graphics.DrawPath(borderPen, path);

        int inset = Math.Min(CornerRadius, Math.Max(4, Width / 3));
        using var hiPen = new Pen(Color.FromArgb(Enabled ? 96 : 22, 255, 255, 255), 1f);
        pevent.Graphics.DrawLine(hiPen, inset, 1, Math.Max(inset, Width - inset), 1);

        Color fg = !Enabled
            ? LinklyTheme.TextMuted
            : IsPrimaryAccent
                ? Color.White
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
