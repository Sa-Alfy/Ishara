using System.Runtime.InteropServices;

namespace Ishara.Windows.Input;

/// <summary>
/// Win32 SendInput-based mouse injector.
/// Tracks held mouse buttons so ReleaseAll() can cleanly release them on disconnect.
/// </summary>
public sealed class Win32InputInjector : IInputInjector
{
    private const uint InputMouse = 0;
    private const uint MouseEventFMove = 0x0001;
    private const uint MouseEventFLeftDown = 0x0002;
    private const uint MouseEventFLeftUp = 0x0004;
    private const uint MouseEventFRightDown = 0x0008;
    private const uint MouseEventFRightUp = 0x0010;
    private const uint MouseEventFMiddleDown = 0x0020;
    private const uint MouseEventFMiddleUp = 0x0040;

    private readonly object _lock = new();
    private readonly HashSet<MouseButton> _heldButtons = new();

    public void MoveMouse(int dx, int dy)
    {
        if (dx == 0 && dy == 0)
        {
            return;
        }

        var input = new INPUT
        {
            type = InputMouse,
            U = new InputUnion
            {
                mi = new MOUSEINPUT
                {
                    dx = dx,
                    dy = dy,
                    dwFlags = MouseEventFMove
                }
            }
        };

        SendInput(1, [input], Marshal.SizeOf<INPUT>());
    }

    public void SetMouseButton(MouseButton button, bool down)
    {
        lock (_lock)
        {
            if (down)
            {
                _heldButtons.Add(button);
            }
            else
            {
                _heldButtons.Remove(button);
            }
        }

        SendButtonEvent(button, down);
    }

    public void ReleaseAll()
    {
        MouseButton[] toRelease;
        lock (_lock)
        {
            if (_heldButtons.Count == 0)
            {
                return;
            }
            toRelease = [.. _heldButtons];
            _heldButtons.Clear();
        }

        foreach (var button in toRelease)
        {
            SendButtonEvent(button, down: false);
        }
    }

    private static void SendButtonEvent(MouseButton button, bool down)
    {
        uint flag = (button, down) switch
        {
            (MouseButton.Left, true) => MouseEventFLeftDown,
            (MouseButton.Left, false) => MouseEventFLeftUp,
            (MouseButton.Right, true) => MouseEventFRightDown,
            (MouseButton.Right, false) => MouseEventFRightUp,
            (MouseButton.Middle, true) => MouseEventFMiddleDown,
            (MouseButton.Middle, false) => MouseEventFMiddleUp,
            _ => 0
        };

        if (flag == 0)
        {
            return;
        }

        var input = new INPUT
        {
            type = InputMouse,
            U = new InputUnion
            {
                mi = new MOUSEINPUT
                {
                    dwFlags = flag
                }
            }
        };

        SendInput(1, [input], Marshal.SizeOf<INPUT>());
    }

    [DllImport("user32.dll", SetLastError = true)]
    private static extern uint SendInput(uint nInputs, INPUT[] pInputs, int cbSize);

    [StructLayout(LayoutKind.Sequential)]
    private struct INPUT
    {
        public uint type;
        public InputUnion U;
    }

    [StructLayout(LayoutKind.Explicit)]
    private struct InputUnion
    {
        [FieldOffset(0)]
        public MOUSEINPUT mi;
        [FieldOffset(0)]
        public KEYBDINPUT ki;
        [FieldOffset(0)]
        public HARDWAREINPUT hi;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct MOUSEINPUT
    {
        public int dx;
        public int dy;
        public uint mouseData;
        public uint dwFlags;
        public uint time;
        public nint dwExtraInfo;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct KEYBDINPUT
    {
        public ushort wVk;
        public ushort wScan;
        public uint dwFlags;
        public uint time;
        public nint dwExtraInfo;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct HARDWAREINPUT
    {
        public uint uMsg;
        public ushort wParamL;
        public ushort wParamH;
    }
}
