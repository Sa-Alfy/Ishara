using System.Text.Json;
using Ishara.Windows.Input;

namespace Ishara.Windows.Net;

public abstract record ProtocolMessage
{
    public sealed record Hello(int ProtocolVersion, string[] Capabilities) : ProtocolMessage;
    public sealed record Move(int Dx, int Dy) : ProtocolMessage;
    public sealed record Button(MouseButton MouseButton, bool Down) : ProtocolMessage;
    public sealed record Ping : ProtocolMessage;
    public sealed record Pong : ProtocolMessage;
    public sealed record Unknown(string Type) : ProtocolMessage;
}

/// <summary>
/// Parses newline-delimited JSON protocol messages.
/// Unknown message types and unknown fields are ignored instead of throwing.
/// </summary>
public static class ProtocolParser
{
    public static ProtocolMessage? ParseLine(string line)
    {
        if (string.IsNullOrWhiteSpace(line))
        {
            return null;
        }

        try
        {
            using var doc = JsonDocument.Parse(line);
            var root = doc.RootElement;
            if (root.ValueKind != JsonValueKind.Object)
            {
                return null;
            }

            if (!root.TryGetProperty("t", out var typeProp) || typeProp.ValueKind != JsonValueKind.String)
            {
                return null;
            }

            var type = typeProp.GetString() ?? string.Empty;
            return type switch
            {
                "hello" => ParseHello(root),
                "move" => ParseMove(root),
                "button" => ParseButton(root),
                "ping" => new ProtocolMessage.Ping(),
                "pong" => new ProtocolMessage.Pong(),
                _ => new ProtocolMessage.Unknown(type)
            };
        }
        catch (JsonException)
        {
            return null;
        }
    }

    private static ProtocolMessage ParseHello(JsonElement root)
    {
        var version = root.TryGetProperty("protocolVersion", out var v) && v.TryGetInt32(out var iv)
            ? iv
            : 1;

        var caps = Array.Empty<string>();
        if (root.TryGetProperty("capabilities", out var c) && c.ValueKind == JsonValueKind.Array)
        {
            caps = c.EnumerateArray()
                .Where(e => e.ValueKind == JsonValueKind.String)
                .Select(e => e.GetString()!)
                .ToArray();
        }

        return new ProtocolMessage.Hello(version, caps);
    }

    private static ProtocolMessage? ParseMove(JsonElement root)
    {
        if (!root.TryGetProperty("dx", out var dxProp) || !dxProp.TryGetInt32(out var dx))
        {
            return null;
        }
        if (!root.TryGetProperty("dy", out var dyProp) || !dyProp.TryGetInt32(out var dy))
        {
            return null;
        }

        return new ProtocolMessage.Move(dx, dy);
    }

    private static ProtocolMessage? ParseButton(JsonElement root)
    {
        if (!root.TryGetProperty("b", out var bProp) || bProp.ValueKind != JsonValueKind.String)
        {
            return null;
        }
        if (!root.TryGetProperty("down", out var dProp) ||
            (dProp.ValueKind != JsonValueKind.True && dProp.ValueKind != JsonValueKind.False))
        {
            return null;
        }

        var button = bProp.GetString() switch
        {
            "left" => MouseButton.Left,
            "right" => MouseButton.Right,
            "middle" => MouseButton.Middle,
            _ => (MouseButton?)null
        };

        return button is null ? null : new ProtocolMessage.Button(button.Value, dProp.GetBoolean());
    }
}
