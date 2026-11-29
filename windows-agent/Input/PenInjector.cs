using System;
using System.Buffers.Binary;
using System.Runtime.InteropServices;

namespace LinklyAgent.Input;

public enum PenInjectionMode
{
    AutoWindowsInk,
    MouseFallback
}

public sealed class PenInjector : IDisposable
{
    private const uint PT_PEN = 3;
    private const uint POINTER_FEEDBACK_DEFAULT = 1;

    private const uint POINTER_FLAG_NEW = 0x00000001;
    private const uint POINTER_FLAG_INRANGE = 0x00000002;
    private const uint POINTER_FLAG_INCONTACT = 0x00000004;
    private const uint POINTER_FLAG_FIRSTBUTTON = 0x00000010;
    private const uint POINTER_FLAG_PRIMARY = 0x00002000;
    private const uint POINTER_FLAG_DOWN = 0x00010000;
    private const uint POINTER_FLAG_UPDATE = 0x00020000;
    private const uint POINTER_FLAG_UP = 0x00040000;
    private const uint POINTER_FLAG_CANCELED = 0x00080000;

    private const uint PEN_FLAG_BARREL = 0x00000001;
    private const uint PEN_FLAG_INVERTED = 0x00000002;
    private const uint PEN_FLAG_ERASER = 0x00000004;

    private const uint PEN_MASK_PRESSURE = 0x00000001;
    private const uint PEN_MASK_ROTATION = 0x00000002;
    private const uint PEN_MASK_TILT_X = 0x00000004;
    private const uint PEN_MASK_TILT_Y = 0x00000008;

    private const int SM_XVIRTUALSCREEN = 76;
    private const int SM_YVIRTUALSCREEN = 77;
    private const int SM_CXVIRTUALSCREEN = 78;
    private const int SM_CYVIRTUALSCREEN = 79;

    private const uint INPUT_MOUSE = 0;
    private const uint MOUSEEVENTF_MOVE = 0x0001;
    private const uint MOUSEEVENTF_LEFTDOWN = 0x0002;
    private const uint MOUSEEVENTF_LEFTUP = 0x0004;
    private const uint MOUSEEVENTF_VIRTUALDESK = 0x4000;
    private const uint MOUSEEVENTF_ABSOLUTE = 0x8000;

    private readonly object _gate = new();
    private nint _penDevice;
    private bool _windowsInkFailed;
    private bool _inContact;
    private bool _inRange;
    private bool _lastWasEraser;
    private bool _fallbackDown;
    private int _lastX;
    private int _lastY;
    private PenInjectionMode _mode = PenInjectionMode.AutoWindowsInk;

    public event Action<string>? BackendChanged;

    public PenInjector()
    {
        // Errata #5: CreateSyntheticPointerDevice(PT_PEN, 1, POINTER_FEEDBACK_DEFAULT)
        try
        {
            _penDevice = CreateSyntheticPointerDevice(PT_PEN, 1, POINTER_FEEDBACK_DEFAULT);
            if (_penDevice == nint.Zero)
            {
                _windowsInkFailed = true;
            }
        }
        catch
        {
            _penDevice = nint.Zero;
            _windowsInkFailed = true;
        }
    }

    public bool IsReady => true;
    public bool IsUsingMouseFallback => _mode == PenInjectionMode.MouseFallback || _penDevice == nint.Zero || _windowsInkFailed;

    public string ActiveBackendLabel => IsUsingMouseFallback
        ? "Mouse Fallback (SendInput)"
        : "Windows Ink (PT_PEN)";

    public PenInjectionMode Mode
    {
        get => _mode;
        set
        {
            lock (_gate)
            {
                if (_mode == value) return;
                ReleaseAllLocked();
                _mode = value;
                if (value == PenInjectionMode.AutoWindowsInk && _penDevice != nint.Zero)
                {
                    _windowsInkFailed = false;
                }
            }
            BackendChanged?.Invoke(ActiveBackendLabel);
        }
    }

    public void HandleInputBatch(ReadOnlySpan<byte> payload)
    {
        if (payload.Length < 33) return;
        int count = payload[0];
        if (count is < 1 or > 32) return;
        if (payload.Length < 1 + count * 32) return;

        int vx = GetSystemMetrics(SM_XVIRTUALSCREEN);
        int vy = GetSystemMetrics(SM_YVIRTUALSCREEN);
        int vw = Math.Max(1, GetSystemMetrics(SM_CXVIRTUALSCREEN));
        int vh = Math.Max(1, GetSystemMetrics(SM_CYVIRTUALSCREEN));

        bool notifyFallback = false;
        lock (_gate)
        {
            for (int i = 0; i < count; i++)
            {
                var r = payload.Slice(1 + i * 32, 32);
                float nx = Math.Clamp(BinaryPrimitives.ReadSingleLittleEndian(r[8..12]), 0f, 1f);
                float ny = Math.Clamp(BinaryPrimitives.ReadSingleLittleEndian(r[12..16]), 0f, 1f);
                ushort pressureU16 = BinaryPrimitives.ReadUInt16LittleEndian(r[16..18]);
                short tiltXCenti = BinaryPrimitives.ReadInt16LittleEndian(r[18..20]);
                short tiltYCenti = BinaryPrimitives.ReadInt16LittleEndian(r[20..22]);
                ushort orientCenti = BinaryPrimitives.ReadUInt16LittleEndian(r[22..24]);
                ushort buttons = BinaryPrimitives.ReadUInt16LittleEndian(r[24..26]);
                byte action = r[28]; // 0=hover, 1=down, 2=move, 3=up, 4=cancel
                byte tool = r[29];   // 0=stylus, 1=eraser, 2=finger

                if (IsUsingMouseFallback)
                {
                    InjectMouseFallbackLocked(nx, ny, action, buttons);
                    continue;
                }

                int px = vx + (int)MathF.Round(nx * (vw - 1));
                int py = vy + (int)MathF.Round(ny * (vh - 1));

                uint pressure1024 = (uint)Math.Clamp((pressureU16 * 1024) / 65535, 0, 1024);
                int tiltX = Math.Clamp(tiltXCenti / 100, -90, 90);
                int tiltY = Math.Clamp(tiltYCenti / 100, -90, 90);
                uint rotation = (uint)Math.Clamp(orientCenti / 100, 0, 359);

                bool isEraser = tool == 1 || (buttons & 0x02) != 0;
                uint penFlags = 0;
                if ((buttons & 0x01) != 0) penFlags |= PEN_FLAG_BARREL;
                if (isEraser) penFlags |= PEN_FLAG_ERASER | PEN_FLAG_INVERTED;

                // Cleanly flip between Pen tip and Inverted Eraser so OneNote/Whiteboard/Krita switch tools immediately
                if (_inRange && _lastWasEraser != isEraser)
                {
                    if (_inContact)
                    {
                        uint prevPenFlags = _lastWasEraser ? (PEN_FLAG_ERASER | PEN_FLAG_INVERTED) : 0u;
                        _ = InjectSingle(_lastX, _lastY, POINTER_FLAG_PRIMARY | POINTER_FLAG_INRANGE | POINTER_FLAG_UP, prevPenFlags, 0, 0, 0, 0);
                        _inContact = false;
                    }
                    _ = InjectSingle(_lastX, _lastY, POINTER_FLAG_PRIMARY | POINTER_FLAG_UPDATE, 0, 0, 0, 0, 0);
                    _inRange = false;
                }
                _lastWasEraser = isEraser;

                bool ok = true;
                switch (action)
                {
                    case 0: // hover
                    {
                        if (_inContact)
                        {
                            ok &= InjectSingle(_lastX, _lastY, POINTER_FLAG_PRIMARY | POINTER_FLAG_INRANGE | POINTER_FLAG_UP, penFlags, 0, rotation, tiltX, tiltY);
                            _inContact = false;
                        }
                        uint flags = POINTER_FLAG_PRIMARY | POINTER_FLAG_INRANGE | (_inRange ? POINTER_FLAG_UPDATE : (POINTER_FLAG_NEW | POINTER_FLAG_UPDATE));
                        ok &= InjectSingle(px, py, flags, penFlags, 0, rotation, tiltX, tiltY);
                        _inRange = true;
                        break;
                    }
                    case 1: // down
                    {
                        if (_inContact)
                        {
                            ok &= InjectSingle(_lastX, _lastY, POINTER_FLAG_PRIMARY | POINTER_FLAG_INRANGE | POINTER_FLAG_UP, penFlags, 0, rotation, tiltX, tiltY);
                            _inContact = false;
                        }
                        uint flags = POINTER_FLAG_PRIMARY | POINTER_FLAG_INRANGE | POINTER_FLAG_INCONTACT | POINTER_FLAG_FIRSTBUTTON | POINTER_FLAG_DOWN;
                        if (!_inRange) flags |= POINTER_FLAG_NEW;
                        ok &= InjectSingle(px, py, flags, penFlags, Math.Max(1u, pressure1024), rotation, tiltX, tiltY);
                        _inRange = true;
                        _inContact = true;
                        break;
                    }
                    case 2: // move (exact arrival order, never skip stroke start)
                    {
                        bool wantsContact = _inContact || (buttons & 0x04) != 0;
                        if (wantsContact && !_inContact)
                        {
                            uint downFlags = POINTER_FLAG_PRIMARY | POINTER_FLAG_INRANGE | POINTER_FLAG_INCONTACT | POINTER_FLAG_FIRSTBUTTON | POINTER_FLAG_DOWN;
                            if (!_inRange) downFlags |= POINTER_FLAG_NEW;
                            ok &= InjectSingle(px, py, downFlags, penFlags, Math.Max(1u, pressure1024), rotation, tiltX, tiltY);
                            _inRange = true;
                            _inContact = true;
                        }
                        else
                        {
                            uint flags = POINTER_FLAG_PRIMARY | POINTER_FLAG_INRANGE | POINTER_FLAG_UPDATE;
                            if (!_inRange) flags |= POINTER_FLAG_NEW;
                            if (_inContact) flags |= POINTER_FLAG_INCONTACT | POINTER_FLAG_FIRSTBUTTON;
                            ok &= InjectSingle(px, py, flags, penFlags, _inContact ? Math.Max(1u, pressure1024) : 0u, rotation, tiltX, tiltY);
                            _inRange = true;
                        }
                        break;
                    }
                    case 3: // up (preserve final point before lifting so letter tails never clip)
                    {
                        if (_inContact && (px != _lastX || py != _lastY))
                        {
                            uint moveFlags = POINTER_FLAG_PRIMARY | POINTER_FLAG_INRANGE | POINTER_FLAG_INCONTACT | POINTER_FLAG_FIRSTBUTTON | POINTER_FLAG_UPDATE;
                            ok &= InjectSingle(px, py, moveFlags, penFlags, Math.Max(1u, pressure1024), rotation, tiltX, tiltY);
                        }
                        if (_inContact)
                        {
                            uint upFlags = POINTER_FLAG_PRIMARY | POINTER_FLAG_INRANGE | POINTER_FLAG_UP;
                            ok &= InjectSingle(px, py, upFlags, penFlags, 0, rotation, tiltX, tiltY);
                            _inContact = false;
                            _inRange = true;
                        }
                        break;
                    }
                    case 4: // cancel
                    default:
                    {
                        if (_inContact)
                        {
                            ok &= InjectSingle(px, py, POINTER_FLAG_PRIMARY | POINTER_FLAG_UP | POINTER_FLAG_CANCELED, penFlags, 0, rotation, tiltX, tiltY);
                            _inContact = false;
                        }
                        if (_inRange)
                        {
                            _ = InjectSingle(px, py, POINTER_FLAG_PRIMARY | POINTER_FLAG_UPDATE, 0, 0, 0, 0, 0);
                            _inRange = false;
                        }
                        break;
                    }
                }

                _lastX = px;
                _lastY = py;

                if (!ok)
                {
                    _windowsInkFailed = true;
                    notifyFallback = true;
                    InjectMouseFallbackLocked(nx, ny, action, buttons);
                }
            }
        }

        if (notifyFallback)
        {
            BackendChanged?.Invoke(ActiveBackendLabel);
        }
    }

    public void ReleaseAll()
    {
        lock (_gate)
        {
            ReleaseAllLocked();
        }
    }

    private void ReleaseAllLocked()
    {
        if (_fallbackDown)
        {
            SendMouseAbsolute(0, 0, MOUSEEVENTF_LEFTUP);
            _fallbackDown = false;
        }
        if (_penDevice != nint.Zero && !_windowsInkFailed)
        {
            if (_inContact)
            {
                _ = InjectSingle(_lastX, _lastY, POINTER_FLAG_PRIMARY | POINTER_FLAG_UP | POINTER_FLAG_CANCELED, 0, 0, 0, 0, 0);
                _inContact = false;
            }
            if (_inRange)
            {
                _ = InjectSingle(_lastX, _lastY, POINTER_FLAG_PRIMARY | POINTER_FLAG_UPDATE, 0, 0, 0, 0, 0);
                _inRange = false;
            }
        }
    }

    private void InjectMouseFallbackLocked(float nx, float ny, byte action, ushort buttons)
    {
        int absX = (int)MathF.Round(Math.Clamp(nx, 0f, 1f) * 65535f);
        int absY = (int)MathF.Round(Math.Clamp(ny, 0f, 1f) * 65535f);
        uint moveFlags = MOUSEEVENTF_MOVE | MOUSEEVENTF_ABSOLUTE | MOUSEEVENTF_VIRTUALDESK;

        switch (action)
        {
            case 0: // hover
                if (_fallbackDown)
                {
                    SendMouseAbsolute(absX, absY, moveFlags | MOUSEEVENTF_LEFTUP);
                    _fallbackDown = false;
                }
                else
                {
                    SendMouseAbsolute(absX, absY, moveFlags);
                }
                break;
            case 1: // down
                if (_fallbackDown)
                {
                    SendMouseAbsolute(absX, absY, moveFlags | MOUSEEVENTF_LEFTUP);
                }
                SendMouseAbsolute(absX, absY, moveFlags | MOUSEEVENTF_LEFTDOWN);
                _fallbackDown = true;
                break;
            case 2: // move
                if (!_fallbackDown && (buttons & 0x04) != 0)
                {
                    SendMouseAbsolute(absX, absY, moveFlags | MOUSEEVENTF_LEFTDOWN);
                    _fallbackDown = true;
                }
                else
                {
                    SendMouseAbsolute(absX, absY, moveFlags);
                }
                break;
            case 3: // up
            case 4: // cancel
            default:
                if (_fallbackDown)
                {
                    SendMouseAbsolute(absX, absY, moveFlags | MOUSEEVENTF_LEFTUP);
                    _fallbackDown = false;
                }
                else
                {
                    SendMouseAbsolute(absX, absY, moveFlags);
                }
                break;
        }
    }

    private static void SendMouseAbsolute(int absX, int absY, uint flags)
    {
        var input = new INPUT
        {
            type = INPUT_MOUSE,
            u = new InputUnion
            {
                mi = new MOUSEINPUT { dx = absX, dy = absY, dwFlags = flags }
            }
        };
        _ = SendInput(1, new[] { input }, Marshal.SizeOf<INPUT>());
    }

    private bool InjectSingle(
        int px,
        int py,
        uint pointerFlags,
        uint penFlags,
        uint pressure1024,
        uint rotation,
        int tiltX,
        int tiltY)
    {
        var info = new POINTER_TYPE_INFO
        {
            type = PT_PEN,
            u = new POINTER_TYPE_UNION
            {
                penInfo = new POINTER_PEN_INFO
                {
                    pointerInfo = new POINTER_INFO
                    {
                        pointerType = PT_PEN,
                        pointerId = 1,
                        frameId = 0,
                        pointerFlags = pointerFlags,
                        sourceDevice = nint.Zero,
                        hwndTarget = nint.Zero,
                        ptPixelLocation = new POINT { x = px, y = py },
                        ptHimetricLocation = new POINT { x = 0, y = 0 },
                        ptPixelLocationRaw = new POINT { x = px, y = py },
                        ptHimetricLocationRaw = new POINT { x = 0, y = 0 },
                        dwTime = 0,
                        historyCount = 1,
                        InputData = 0,
                        dwKeyStates = 0,
                        PerformanceCount = 0,
                        ButtonChangeType = 0
                    },
                    penFlags = penFlags,
                    penMask = PEN_MASK_PRESSURE | PEN_MASK_ROTATION | PEN_MASK_TILT_X | PEN_MASK_TILT_Y,
                    pressure = pressure1024,
                    rotation = rotation,
                    tiltX = tiltX,
                    tiltY = tiltY
                }
            }
        };

        var arr = new[] { info };
        return InjectSyntheticPointerInput(_penDevice, arr, 1);
    }

    public void Dispose()
    {
        ReleaseAll();
        lock (_gate)
        {
            if (_penDevice != nint.Zero)
            {
                DestroySyntheticPointerDevice(_penDevice);
                _penDevice = nint.Zero;
            }
        }
    }

    [DllImport("user32.dll", SetLastError = true)]
    private static extern nint CreateSyntheticPointerDevice(uint pointerType, uint maxCount, uint mode);

    [DllImport("user32.dll", SetLastError = true)]
    private static extern bool InjectSyntheticPointerInput(nint device, [In] POINTER_TYPE_INFO[] pointerInfo, uint count);

    [DllImport("user32.dll", SetLastError = true)]
    private static extern void DestroySyntheticPointerDevice(nint device);

    [DllImport("user32.dll")]
    private static extern int GetSystemMetrics(int nIndex);

    [DllImport("user32.dll", SetLastError = true)]
    private static extern uint SendInput(uint nInputs, INPUT[] pInputs, int cbSize);

    [StructLayout(LayoutKind.Sequential)]
    private struct POINT { public int x; public int y; }

    [StructLayout(LayoutKind.Sequential)]
    private struct RECT { public int left; public int top; public int right; public int bottom; }

    [StructLayout(LayoutKind.Sequential)]
    private struct POINTER_INFO
    {
        public uint pointerType;
        public uint pointerId;
        public uint frameId;
        public uint pointerFlags;
        public nint sourceDevice;
        public nint hwndTarget;
        public POINT ptPixelLocation;
        public POINT ptHimetricLocation;
        public POINT ptPixelLocationRaw;
        public POINT ptHimetricLocationRaw;
        public uint dwTime;
        public uint historyCount;
        public int InputData;
        public uint dwKeyStates;
        public ulong PerformanceCount;
        public int ButtonChangeType;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct POINTER_TOUCH_INFO
    {
        public POINTER_INFO pointerInfo;
        public uint touchFlags;
        public uint touchMask;
        public RECT rcContact;
        public RECT rcContactRaw;
        public uint orientation;
        public uint pressure;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct POINTER_PEN_INFO
    {
        public POINTER_INFO pointerInfo;
        public uint penFlags;
        public uint penMask;
        public uint pressure;
        public uint rotation;
        public int tiltX;
        public int tiltY;
    }

    // Exact Win64 POINTER_TYPE_INFO union (152 bytes total: 4B type + 4B pad + 144B union)
    [StructLayout(LayoutKind.Explicit)]
    private struct POINTER_TYPE_UNION
    {
        [FieldOffset(0)] public POINTER_TOUCH_INFO touchInfo;
        [FieldOffset(0)] public POINTER_PEN_INFO penInfo;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct POINTER_TYPE_INFO
    {
        public uint type;
        public POINTER_TYPE_UNION u;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct INPUT { public uint type; public InputUnion u; }

    [StructLayout(LayoutKind.Explicit)]
    private struct InputUnion
    {
        [FieldOffset(0)] public MOUSEINPUT mi;
        [FieldOffset(0)] public KEYBDINPUT ki;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct MOUSEINPUT
    {
        public int dx; public int dy; public uint mouseData; public uint dwFlags; public uint time; public nuint dwExtraInfo;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct KEYBDINPUT
    {
        public ushort wVk; public ushort wScan; public uint dwFlags; public uint time; public nuint dwExtraInfo;
    }
}
