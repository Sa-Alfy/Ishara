using System.Net.Sockets;
using System.Text;
using Ishara.Windows.Input;
using Ishara.Windows.Net;
using Xunit;

namespace Ishara.Windows.Tests;

public sealed class FakeInputInjector : IInputInjector
{
    public List<(int Dx, int Dy)> Moves { get; } = [];
    public List<(MouseButton Button, bool Down)> Buttons { get; } = [];
    public int ReleaseAllCalls { get; private set; }
    public TaskCompletionSource<bool> ReleasedSignal { get; private set; } = new(TaskCreationOptions.RunContinuationsAsynchronously);

    public void MoveMouse(int dx, int dy) => Moves.Add((dx, dy));

    public void SetMouseButton(MouseButton button, bool down) => Buttons.Add((button, down));

    public void ReleaseAll()
    {
        ReleaseAllCalls++;
        ReleasedSignal.TrySetResult(true);
    }

    public void ResetReleasedSignal()
    {
        ReleasedSignal = new(TaskCreationOptions.RunContinuationsAsynchronously);
    }
}

public sealed class ProtocolAndServerTests
{
    [Fact]
    public void ParseLine_ValidMessagesAndUnknowns_HandledCorrectly()
    {
        var hello = Assert.IsType<ProtocolMessage.Hello>(
            ProtocolParser.ParseLine("""{"t":"hello","protocolVersion":1,"capabilities":["input","voice"],"extra":123}"""));
        Assert.Equal(1, hello.ProtocolVersion);
        Assert.Equal(["input", "voice"], hello.Capabilities);

        var move = Assert.IsType<ProtocolMessage.Move>(
            ProtocolParser.ParseLine("""{"t":"move","dx":12,"dy":-4,"unused":"ignored"}"""));
        Assert.Equal(12, move.Dx);
        Assert.Equal(-4, move.Dy);

        var btn = Assert.IsType<ProtocolMessage.Button>(
            ProtocolParser.ParseLine("""{"t":"button","b":"left","down":true}"""));
        Assert.Equal(MouseButton.Left, btn.MouseButton);
        Assert.True(btn.Down);

        Assert.IsType<ProtocolMessage.Ping>(ProtocolParser.ParseLine("""{"t":"ping"}"""));
        Assert.IsType<ProtocolMessage.Unknown>(ProtocolParser.ParseLine("""{"t":"future_feature","x":1}"""));
        Assert.Null(ProtocolParser.ParseLine("not json"));
    }

    [Fact]
    public async Task DisconnectWhileLeftButtonHeld_ReleasesAllButtons()
    {
        var injector = new FakeInputInjector();
        using var cts = new CancellationTokenSource();
        await using var server = new TcpInputServer(injector, port: 0, idleTimeout: TimeSpan.FromSeconds(6));
        var serverTask = server.RunAsync(cts.Token);

        // Give listener a moment to bind
        await Task.Delay(50);

        using (var client = new TcpClient())
        {
            await client.ConnectAsync("127.0.0.1", server.Port);
            using var writer = new StreamWriter(client.GetStream(), Encoding.UTF8, leaveOpen: true)
            {
                AutoFlush = true,
                NewLine = "\n"
            };
            await writer.WriteLineAsync("""{"t":"button","b":"left","down":true}""");
            await Task.Delay(50);
            Assert.Contains((MouseButton.Left, true), injector.Buttons);
        }

        // Wait for server to notice disconnect and call ReleaseAll()
        var completed = await Task.WhenAny(injector.ReleasedSignal.Task, Task.Delay(2000));
        Assert.Same(injector.ReleasedSignal.Task, completed);
        Assert.True(injector.ReleaseAllCalls >= 1);

        cts.Cancel();
        await serverTask;
    }

    [Fact]
    public async Task DeadConnection_TimesOutAndReleasesHeldButton()
    {
        var injector = new FakeInputInjector();
        using var cts = new CancellationTokenSource();
        await using var server = new TcpInputServer(injector, port: 0, idleTimeout: TimeSpan.FromMilliseconds(250));
        var serverTask = server.RunAsync(cts.Token);
        await Task.Delay(50);

        // Client connects, holds left button, then goes silent (no second client replaces it)
        using var deadClient = new TcpClient();
        await deadClient.ConnectAsync("127.0.0.1", server.Port);
        using var deadWriter = new StreamWriter(deadClient.GetStream(), Encoding.UTF8, leaveOpen: true)
        {
            AutoFlush = true,
            NewLine = "\n"
        };
        await deadWriter.WriteLineAsync("""{"t":"button","b":"left","down":true}""");

        // Wait for the idle timeout alone to trigger disconnect and ReleaseAll()
        var completed = await Task.WhenAny(injector.ReleasedSignal.Task, Task.Delay(2000));
        Assert.Same(injector.ReleasedSignal.Task, completed);
        Assert.True(injector.ReleaseAllCalls >= 1);

        cts.Cancel();
        await serverTask;
    }

    [Fact]
    public async Task DeadConnection_DoesNotBlockNewConnection()
    {
        var injector = new FakeInputInjector();
        using var cts = new CancellationTokenSource();
        await using var server = new TcpInputServer(injector, port: 0, idleTimeout: TimeSpan.FromMilliseconds(250));
        var serverTask = server.RunAsync(cts.Token);
        await Task.Delay(50);

        // First client connects, holds left button, then goes silent (dead)
        using var deadClient = new TcpClient();
        await deadClient.ConnectAsync("127.0.0.1", server.Port);
        using var deadWriter = new StreamWriter(deadClient.GetStream(), Encoding.UTF8, leaveOpen: true)
        {
            AutoFlush = true,
            NewLine = "\n"
        };
        await deadWriter.WriteLineAsync("""{"t":"button","b":"left","down":true}""");

        // Immediately connect a second client without closing the first; it must not be blocked
        using var liveClient = new TcpClient();
        await liveClient.ConnectAsync("127.0.0.1", server.Port);
        using var stream = liveClient.GetStream();
        using var liveWriter = new StreamWriter(stream, Encoding.UTF8, leaveOpen: true)
        {
            AutoFlush = true,
            NewLine = "\n"
        };
        using var liveReader = new StreamReader(stream, Encoding.UTF8, leaveOpen: true);

        await liveWriter.WriteLineAsync("""{"t":"ping"}""");
        var pong = await liveReader.ReadLineAsync().WaitAsync(TimeSpan.FromSeconds(2));
        Assert.Equal("""{"t":"pong"}""", pong);

        cts.Cancel();
        await serverTask;
    }
}
