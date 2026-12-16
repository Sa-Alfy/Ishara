namespace Ishara.Windows.Input;

public enum MouseButton
{
    Left,
    Right,
    Middle
}

/// <summary>
/// OS-agnostic input injection interface so network and protocol code
/// never depend on Windows APIs.
/// </summary>
public interface IInputInjector
{
    void MoveMouse(int dx, int dy);
    void SetMouseButton(MouseButton button, bool down);
    void ReleaseAll();
}
