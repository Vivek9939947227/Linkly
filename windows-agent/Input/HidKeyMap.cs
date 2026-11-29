using System.Collections.Generic;

namespace LinklyAgent.Input;

public static class HidKeyMap
{
    private static readonly Dictionary<ushort, (ushort Vk, bool Extended)> Table = new()
    {
        // Enter, Escape, Backspace, Tab, Space
        [0x28] = (0x0D, false), // VK_RETURN
        [0x29] = (0x1B, false), // VK_ESCAPE
        [0x2A] = (0x08, false), // VK_BACK
        [0x2B] = (0x09, false), // VK_TAB
        [0x2C] = (0x20, false), // VK_SPACE

        // Punctuation & symbols
        [0x2D] = (0xBD, false), // - _
        [0x2E] = (0xBB, false), // = +
        [0x2F] = (0xDB, false), // [ {
        [0x30] = (0xDD, false), // ] }
        [0x31] = (0xDC, false), // \ |
        [0x33] = (0xBA, false), // ; :
        [0x34] = (0xDE, false), // ' "
        [0x35] = (0xC0, false), // ` ~
        [0x36] = (0xBC, false), // , <
        [0x37] = (0xBE, false), // . >
        [0x38] = (0xBF, false), // / ?
        [0x39] = (0x14, false), // VK_CAPITAL

        // Navigation & editing (extended keys)
        [0x46] = (0x2C, true),  // PrintScreen
        [0x47] = (0x91, false), // ScrollLock
        [0x48] = (0x13, false), // Pause
        [0x49] = (0x2D, true),  // Insert
        [0x4A] = (0x24, true),  // Home
        [0x4B] = (0x21, true),  // PageUp
        [0x4C] = (0x2E, true),  // Delete
        [0x4D] = (0x23, true),  // End
        [0x4E] = (0x22, true),  // PageDown
        [0x4F] = (0x27, true),  // ArrowRight
        [0x50] = (0x25, true),  // ArrowLeft
        [0x51] = (0x28, true),  // ArrowDown
        [0x52] = (0x26, true),  // ArrowUp

        // Modifiers
        [0xE0] = (0xA2, false), // VK_LCONTROL
        [0xE1] = (0xA0, false), // VK_LSHIFT
        [0xE2] = (0xA4, false), // VK_LMENU
        [0xE3] = (0x5B, true),  // VK_LWIN
        [0xE4] = (0xA3, true),  // VK_RCONTROL
        [0xE5] = (0xA1, false), // VK_RSHIFT
        [0xE6] = (0xA5, true),  // VK_RMENU
        [0xE7] = (0x5C, true),  // VK_RWIN
    };

    public static bool TryResolve(ushort hidUsage, out ushort vk, out bool extended)
    {
        // A-Z (0x04..0x1D -> 0x41..0x5A)
        if (hidUsage is >= 0x04 and <= 0x1D)
        {
            vk = (ushort)(0x41 + (hidUsage - 0x04));
            extended = false;
            return true;
        }
        // 1-9 (0x1E..0x26 -> 0x31..0x39), 0 (0x27 -> 0x30)
        if (hidUsage is >= 0x1E and <= 0x26)
        {
            vk = (ushort)(0x31 + (hidUsage - 0x1E));
            extended = false;
            return true;
        }
        if (hidUsage == 0x27)
        {
            vk = 0x30;
            extended = false;
            return true;
        }
        // F1-F12 (0x3A..0x45 -> 0x70..0x7B)
        if (hidUsage is >= 0x3A and <= 0x45)
        {
            vk = (ushort)(0x70 + (hidUsage - 0x3A));
            extended = false;
            return true;
        }
        if (Table.TryGetValue(hidUsage, out var entry))
        {
            vk = entry.Vk;
            extended = entry.Extended;
            return true;
        }

        vk = 0;
        extended = false;
        return false;
    }
}
