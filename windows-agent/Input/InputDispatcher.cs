using System;
using System.Buffers.Binary;
using System.Collections.Generic;
using System.Drawing;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;
using System.Threading;
using System.Windows.Forms;
using LinklyAgent.Protocol;

namespace LinklyAgent.Input;

public sealed class InputDispatcher : IDisposable
{
    private const uint INPUT_MOUSE = 0;
    private const uint INPUT_KEYBOARD = 1;

    private const uint MOUSEEVENTF_MOVE = 0x0001;
    private const uint MOUSEEVENTF_LEFTDOWN = 0x0002;
    private const uint MOUSEEVENTF_LEFTUP = 0x0004;
    private const uint MOUSEEVENTF_RIGHTDOWN = 0x0008;
    private const uint MOUSEEVENTF_RIGHTUP = 0x0010;
    private const uint MOUSEEVENTF_MIDDLEDOWN = 0x0020;
    private const uint MOUSEEVENTF_MIDDLEUP = 0x0040;
    private const uint MOUSEEVENTF_XDOWN = 0x0080;
    private const uint MOUSEEVENTF_XUP = 0x0100;
    private const uint MOUSEEVENTF_WHEEL = 0x0800;
    private const uint MOUSEEVENTF_HWHEEL = 0x1000;
    private const uint XBUTTON1 = 0x0001;
    private const uint XBUTTON2 = 0x0002;

    private const uint KEYEVENTF_EXTENDEDKEY = 0x0001;
    private const uint KEYEVENTF_KEYUP = 0x0002;
    private const uint KEYEVENTF_UNICODE = 0x0004;

    private sealed class ClipboardImageAccumulator
    {
        public readonly byte[][] Chunks;
        public readonly bool AutoPaste;
        public int ReceivedCount;
        public long TotalBytes;
        public long CreatedTickMs;

        public ClipboardImageAccumulator(int totalChunks, bool autoPaste)
        {
            Chunks = new byte[totalChunks][];
            AutoPaste = autoPaste;
            CreatedTickMs = Environment.TickCount64;
        }
    }

    private readonly object _gate = new();
    private readonly object _clipboardGate = new();
    private readonly PenInjector _penInjector;
    private readonly HashSet<ushort> _heldKeys = new();
    private readonly Dictionary<uint, ClipboardImageAccumulator> _clipboardPending = new();
    private byte _heldMouseButtons;

    public PenInjector Pen => _penInjector;

    public InputDispatcher()
    {
        _penInjector = new PenInjector();
    }

    public void DispatchPacket(MessageType type, ReadOnlySpan<byte> payload)
    {
        switch (type)
        {
            case MessageType.Input:
                _penInjector.HandleInputBatch(payload);
                break;
            case MessageType.ReleaseAll:
                ReleaseAll();
                break;
            case MessageType.Mouse:
                HandleMousePayload(payload);
                break;
            case MessageType.Text:
                HandleTextPayload(payload);
                break;
            case MessageType.Key:
                HandleKeyPayload(payload);
                break;
            case MessageType.ClipboardImage:
                HandleClipboardImagePayload(payload.ToArray());
                break;
            case MessageType.SystemAction:
                if (WireCodec.TryDecodeSystemAction(payload, out var sysOp))
                {
                    HandleSystemAction(sysOp);
                }
                break;
        }
    }

    public void HandleSystemAction(SystemActionOp op)
    {
        switch (op)
        {
            case SystemActionOp.PlayPause:
                SendVirtualKey(0xB3); // VK_MEDIA_PLAY_PAUSE
                break;
            case SystemActionOp.NextTrack:
                SendVirtualKey(0xB0); // VK_MEDIA_NEXT_TRACK
                break;
            case SystemActionOp.PrevTrack:
                SendVirtualKey(0xB1); // VK_MEDIA_PREV_TRACK
                break;
            case SystemActionOp.VolumeUp:
                SendVirtualKey(0xAF); // VK_VOLUME_UP
                break;
            case SystemActionOp.VolumeDown:
                SendVirtualKey(0xAE); // VK_VOLUME_DOWN
                break;
            case SystemActionOp.VolumeMute:
                SendVirtualKey(0xAD); // VK_VOLUME_MUTE
                break;
            case SystemActionOp.LockPc:
                ReleaseAll();
                _ = LockWorkStation();
                break;
        }
    }

    public void HandleKeyPayload(ReadOnlySpan<byte> payload)
    {
        if (payload.Length < 4) return;
        ushort hidUsage = BinaryPrimitives.ReadUInt16LittleEndian(payload[0..2]);
        bool down = payload[2] == 1;
        byte modifiers = payload[3];

        lock (_gate)
        {
            SyncModifiersLocked(modifiers);
            if (!HidKeyMap.TryResolve(hidUsage, out ushort vk, out bool extended)) return;
            EmitKeyLocked(vk, extended, down);
        }
    }

    public void HandleMousePayload(ReadOnlySpan<byte> payload)
    {
        if (payload.Length < 10) return;
        short dx = BinaryPrimitives.ReadInt16LittleEndian(payload[0..2]);
        short dy = BinaryPrimitives.ReadInt16LittleEndian(payload[2..4]);
        short wheelV = BinaryPrimitives.ReadInt16LittleEndian(payload[4..6]);
        short wheelH = BinaryPrimitives.ReadInt16LittleEndian(payload[6..8]);
        byte buttons = (byte)(payload[8] & 0x1F);

        lock (_gate)
        {
            var events = new List<INPUT>(6);

            if (dx != 0 || dy != 0)
            {
                events.Add(MakeMouseInput(dx, dy, 0, MOUSEEVENTF_MOVE));
            }

            byte changed = (byte)(buttons ^ _heldMouseButtons);
            if ((changed & 0x01) != 0)
                events.Add(MakeMouseInput(0, 0, 0, (buttons & 0x01) != 0 ? MOUSEEVENTF_LEFTDOWN : MOUSEEVENTF_LEFTUP));
            if ((changed & 0x02) != 0)
                events.Add(MakeMouseInput(0, 0, 0, (buttons & 0x02) != 0 ? MOUSEEVENTF_RIGHTDOWN : MOUSEEVENTF_RIGHTUP));
            if ((changed & 0x04) != 0)
                events.Add(MakeMouseInput(0, 0, 0, (buttons & 0x04) != 0 ? MOUSEEVENTF_MIDDLEDOWN : MOUSEEVENTF_MIDDLEUP));
            if ((changed & 0x08) != 0)
                events.Add(MakeMouseInput(0, 0, XBUTTON1, (buttons & 0x08) != 0 ? MOUSEEVENTF_XDOWN : MOUSEEVENTF_XUP));
            if ((changed & 0x10) != 0)
                events.Add(MakeMouseInput(0, 0, XBUTTON2, (buttons & 0x10) != 0 ? MOUSEEVENTF_XDOWN : MOUSEEVENTF_XUP));

            _heldMouseButtons = buttons;

            if (wheelV != 0)
                events.Add(MakeMouseInput(0, 0, unchecked((uint)(wheelV * 120)), MOUSEEVENTF_WHEEL));
            if (wheelH != 0)
                events.Add(MakeMouseInput(0, 0, unchecked((uint)(wheelH * 120)), MOUSEEVENTF_HWHEEL));

            if (events.Count > 0)
            {
                var arr = events.ToArray();
                _ = SendInput((uint)arr.Length, arr, Marshal.SizeOf<INPUT>());
            }
        }
    }

    public void HandleTextPayload(ReadOnlySpan<byte> payload)
    {
        if (payload.Length < 4) return;
        ushort backspaces = BinaryPrimitives.ReadUInt16LittleEndian(payload[0..2]);
        ushort byteLen = BinaryPrimitives.ReadUInt16LittleEndian(payload[2..4]);
        if (payload.Length < 4 + byteLen) return;

        for (int i = 0; i < backspaces; i++) SendVirtualKey(0x08);
        string text = Encoding.UTF8.GetString(payload.Slice(4, byteLen));
        foreach (char utf16Unit in text)
        {
            if (utf16Unit == '\r') continue;
            if (utf16Unit == '\n')
            {
                SendVirtualKey(0x0D);
                continue;
            }
            SendUnicodeUnit(utf16Unit);
        }
    }

    public bool HandleClipboardImagePayload(byte[] payload)
    {
        if (!WireCodec.TryDecodeClipboardImage(payload, out var chunk)) return false;
        if (chunk.TotalChunks == 0 || chunk.TotalChunks > 256 || chunk.ChunkIndex >= chunk.TotalChunks) return false;

        byte[]? assembled = null;
        bool autoPaste = chunk.AutoPaste;
        long now = Environment.TickCount64;

        lock (_clipboardGate)
        {
            if (_clipboardPending.Count > 4)
            {
                var stale = new List<uint>();
                foreach (var kv in _clipboardPending)
                {
                    if (now - kv.Value.CreatedTickMs > 15_000) stale.Add(kv.Key);
                }
                foreach (uint k in stale) _clipboardPending.Remove(k);
                if (_clipboardPending.Count > 4) _clipboardPending.Clear();
            }

            if (!_clipboardPending.TryGetValue(chunk.ImageId, out var acc) || acc.Chunks.Length != chunk.TotalChunks)
            {
                acc = new ClipboardImageAccumulator(chunk.TotalChunks, chunk.AutoPaste);
                _clipboardPending[chunk.ImageId] = acc;
            }

            if (acc.Chunks[chunk.ChunkIndex] is null)
            {
                acc.Chunks[chunk.ChunkIndex] = chunk.Data;
                acc.ReceivedCount++;
                acc.TotalBytes += chunk.Data.Length;
            }

            if (acc.TotalBytes > 12 * 1024 * 1024)
            {
                _clipboardPending.Remove(chunk.ImageId);
                return false;
            }

            if (acc.ReceivedCount == acc.Chunks.Length)
            {
                _clipboardPending.Remove(chunk.ImageId);
                assembled = new byte[acc.TotalBytes];
                int offset = 0;
                foreach (byte[] part in acc.Chunks)
                {
                    Buffer.BlockCopy(part, 0, assembled, offset, part.Length);
                    offset += part.Length;
                }
                autoPaste = acc.AutoPaste;
            }
        }

        if (assembled is null) return false;
        if (!TrySetClipboardImageSta(assembled)) return false;
        if (autoPaste)
        {
            SendCtrlV();
        }
        return true;
    }

    private static bool TrySetClipboardImageSta(byte[] encodedBytes)
    {
        bool ok = false;
        using var done = new ManualResetEventSlim(false);
        var thread = new Thread(() =>
        {
            try
            {
                using var ms = new MemoryStream(encodedBytes, writable: false);
                using var decoded = Image.FromStream(ms, useEmbeddedColorManagement: false, validateImageData: true);
                using var bmp = new Bitmap(decoded);
                Clipboard.SetImage(bmp);
                ok = true;
            }
            catch
            {
                ok = false;
            }
            finally
            {
                done.Set();
            }
        })
        {
            IsBackground = true,
            Name = "LinklyClipboardSTA"
        };
        thread.SetApartmentState(ApartmentState.STA);
        thread.Start();
        done.Wait(2000);
        return ok;
    }

    private void SendCtrlV()
    {
        lock (_gate)
        {
            var inputs = new[]
            {
                new INPUT { type = INPUT_KEYBOARD, u = new InputUnion { ki = new KEYBDINPUT { wVk = 0xA2 } } },
                new INPUT { type = INPUT_KEYBOARD, u = new InputUnion { ki = new KEYBDINPUT { wVk = 0x56 } } },
                new INPUT { type = INPUT_KEYBOARD, u = new InputUnion { ki = new KEYBDINPUT { wVk = 0x56, dwFlags = KEYEVENTF_KEYUP } } },
                new INPUT { type = INPUT_KEYBOARD, u = new InputUnion { ki = new KEYBDINPUT { wVk = 0xA2, dwFlags = KEYEVENTF_KEYUP } } }
            };
            _ = SendInput((uint)inputs.Length, inputs, Marshal.SizeOf<INPUT>());
        }
    }

    public void ReleaseAll()
    {
        _penInjector.ReleaseAll();
        lock (_gate)
        {
            var events = new List<INPUT>();
            foreach (ushort vk in _heldKeys)
            {
                events.Add(new INPUT
                {
                    type = INPUT_KEYBOARD,
                    u = new InputUnion { ki = new KEYBDINPUT { wVk = vk, dwFlags = KEYEVENTF_KEYUP } }
                });
            }
            _heldKeys.Clear();

            uint mouseUp = MOUSEEVENTF_LEFTUP | MOUSEEVENTF_RIGHTUP | MOUSEEVENTF_MIDDLEUP;
            events.Add(MakeMouseInput(0, 0, 0, mouseUp));
            if ((_heldMouseButtons & 0x08) != 0) events.Add(MakeMouseInput(0, 0, XBUTTON1, MOUSEEVENTF_XUP));
            if ((_heldMouseButtons & 0x10) != 0) events.Add(MakeMouseInput(0, 0, XBUTTON2, MOUSEEVENTF_XUP));
            _heldMouseButtons = 0;

            var arr = events.ToArray();
            _ = SendInput((uint)arr.Length, arr, Marshal.SizeOf<INPUT>());
        }
    }

    private void SyncModifiersLocked(byte mask)
    {
        SyncSingleModifierLocked(0xA2, false, (mask & 0x01) != 0); // LCtrl
        SyncSingleModifierLocked(0xA0, false, (mask & 0x02) != 0); // LShift
        SyncSingleModifierLocked(0xA4, false, (mask & 0x04) != 0); // LAlt
        SyncSingleModifierLocked(0x5B, true, (mask & 0x08) != 0);  // LWin
    }

    private void SyncSingleModifierLocked(ushort vk, bool extended, bool wantDown)
    {
        bool isDown = _heldKeys.Contains(vk);
        if (wantDown != isDown)
        {
            EmitKeyLocked(vk, extended, wantDown);
        }
    }

    private void EmitKeyLocked(ushort vk, bool extended, bool down)
    {
        uint flags = (extended ? KEYEVENTF_EXTENDEDKEY : 0u) | (down ? 0u : KEYEVENTF_KEYUP);
        var input = new INPUT
        {
            type = INPUT_KEYBOARD,
            u = new InputUnion { ki = new KEYBDINPUT { wVk = vk, dwFlags = flags } }
        };
        _ = SendInput(1, new[] { input }, Marshal.SizeOf<INPUT>());
        if (down) _heldKeys.Add(vk);
        else _heldKeys.Remove(vk);
    }

    private static INPUT MakeMouseInput(int dx, int dy, uint mouseData, uint flags) =>
        new()
        {
            type = INPUT_MOUSE,
            u = new InputUnion
            {
                mi = new MOUSEINPUT { dx = dx, dy = dy, mouseData = mouseData, dwFlags = flags }
            }
        };

    private static void SendVirtualKey(ushort vk)
    {
        var inputs = new[]
        {
            new INPUT { type = INPUT_KEYBOARD, u = new InputUnion { ki = new KEYBDINPUT { wVk = vk } } },
            new INPUT { type = INPUT_KEYBOARD, u = new InputUnion { ki = new KEYBDINPUT { wVk = vk, dwFlags = KEYEVENTF_KEYUP } } }
        };
        _ = SendInput((uint)inputs.Length, inputs, Marshal.SizeOf<INPUT>());
    }

    private static void SendUnicodeUnit(char unit)
    {
        var inputs = new[]
        {
            new INPUT { type = INPUT_KEYBOARD, u = new InputUnion { ki = new KEYBDINPUT { wScan = unit, dwFlags = KEYEVENTF_UNICODE } } },
            new INPUT { type = INPUT_KEYBOARD, u = new InputUnion { ki = new KEYBDINPUT { wScan = unit, dwFlags = KEYEVENTF_UNICODE | KEYEVENTF_KEYUP } } }
        };
        _ = SendInput((uint)inputs.Length, inputs, Marshal.SizeOf<INPUT>());
    }

    public void Dispose()
    {
        lock (_clipboardGate)
        {
            _clipboardPending.Clear();
        }
        ReleaseAll();
        _penInjector.Dispose();
    }

    [DllImport("user32.dll", SetLastError = true)]
    private static extern uint SendInput(uint nInputs, INPUT[] pInputs, int cbSize);

    [DllImport("user32.dll", SetLastError = true)]
    private static extern bool LockWorkStation();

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
