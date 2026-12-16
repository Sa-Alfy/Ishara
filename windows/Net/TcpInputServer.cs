using System.Net;
using System.Net.Sockets;
using System.Text;
using Ishara.Windows.Input;

namespace Ishara.Windows.Net;

/// <summary>
/// Plain TCP input server for M1 (port 47801, TCP_NODELAY enabled).
/// Enforces a 6-second inactivity timeout and ensures a new connection
/// immediately supersedes any dead/stale connection.
/// </summary>
public sealed class TcpInputServer : IAsyncDisposable
{
    public const int DefaultPort = 47801;
    public static readonly TimeSpan DefaultIdleTimeout = TimeSpan.FromSeconds(6);

    private readonly IInputInjector _injector;
    private readonly TimeSpan _idleTimeout;
    private readonly TcpListener _listener;
    private readonly object _sessionLock = new();

    private CancellationTokenSource? _activeClientCts;
    private TcpClient? _activeClient;
    private Task _activeClientTask = Task.CompletedTask;

    public int Port => ((IPEndPoint)_listener.LocalEndpoint).Port;

    public TcpInputServer(IInputInjector injector, int port = DefaultPort, TimeSpan? idleTimeout = null)
    {
        _injector = injector;
        _idleTimeout = idleTimeout ?? DefaultIdleTimeout;
        _listener = new TcpListener(IPAddress.Any, port);
    }

    public void Start()
    {
        _listener.Start();
    }

    public async Task RunAsync(CancellationToken cancellationToken)
    {
        Start();

        try
        {
            while (!cancellationToken.IsCancellationRequested)
            {
                TcpClient client;
                try
                {
                    client = await _listener.AcceptTcpClientAsync(cancellationToken);
                }
                catch (OperationCanceledException)
                {
                    break;
                }

                // Immediately supersede any previous (possibly dead) connection so it
                // never blocks the incoming connection.
                Task previousTask;
                CancellationTokenSource sessionCts;
                lock (_sessionLock)
                {
                    _activeClientCts?.Cancel();
                    _activeClient?.Close();
                    previousTask = _activeClientTask;

                    sessionCts = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
                    _activeClientCts = sessionCts;
                    _activeClient = client;
                    _activeClientTask = HandleClientWithPredecessorAsync(client, previousTask, sessionCts.Token);
                }
            }
        }
        finally
        {
            _listener.Stop();
            await WaitForActiveClientAsync();
            _injector.ReleaseAll();
        }
    }

    private async Task HandleClientWithPredecessorAsync(TcpClient client, Task previousTask, CancellationToken ct)
    {
        try
        {
            await previousTask;
        }
        catch
        {
            // Ignore errors from superseded client cleanup.
        }

        await HandleClientAsync(client, ct);
    }

    private async Task HandleClientAsync(TcpClient client, CancellationToken ct)
    {
        var remote = client.Client.RemoteEndPoint?.ToString() ?? "unknown";
        Console.WriteLine($"[Net] Client connected: {remote}");

        try
        {
            client.NoDelay = true;
            using var stream = client.GetStream();
            using var reader = new StreamReader(stream, Encoding.UTF8, detectEncodingFromByteOrderMarks: false, leaveOpen: true);
            using var writer = new StreamWriter(stream, new UTF8Encoding(encoderShouldEmitUTF8Identifier: false), leaveOpen: true)
            {
                AutoFlush = true,
                NewLine = "\n"
            };

            while (!ct.IsCancellationRequested)
            {
                using var timeoutCts = CancellationTokenSource.CreateLinkedTokenSource(ct);
                timeoutCts.CancelAfter(_idleTimeout);

                string? line;
                try
                {
                    line = await reader.ReadLineAsync(timeoutCts.Token);
                }
                catch (OperationCanceledException) when (!ct.IsCancellationRequested)
                {
                    Console.WriteLine($"[Net] Client timed out after {_idleTimeout.TotalSeconds:0.#}s: {remote}");
                    break;
                }
                catch (IOException)
                {
                    break;
                }

                if (line is null)
                {
                    break;
                }

                var msg = ProtocolParser.ParseLine(line);
                switch (msg)
                {
                    case ProtocolMessage.Hello:
                        await writer.WriteLineAsync("{\"t\":\"hello\",\"protocolVersion\":1,\"capabilities\":[\"input\"]}");
                        break;
                    case ProtocolMessage.Ping:
                        await writer.WriteLineAsync("{\"t\":\"pong\"}");
                        break;
                    case ProtocolMessage.Move m:
                        _injector.MoveMouse(m.Dx, m.Dy);
                        break;
                    case ProtocolMessage.Button b:
                        _injector.SetMouseButton(b.MouseButton, b.Down);
                        break;
                    case ProtocolMessage.Pong:
                    case ProtocolMessage.Unknown:
                    case null:
                        break;
                }
            }
        }
        finally
        {
            _injector.ReleaseAll();
            client.Dispose();
            Console.WriteLine($"[Net] Client disconnected: {remote}");
        }
    }

    private async Task WaitForActiveClientAsync()
    {
        Task task;
        lock (_sessionLock)
        {
            _activeClientCts?.Cancel();
            _activeClient?.Close();
            task = _activeClientTask;
        }

        try
        {
            await task;
        }
        catch
        {
            // Ignore shutdown exceptions.
        }
    }

    public async ValueTask DisposeAsync()
    {
        _listener.Stop();
        await WaitForActiveClientAsync();
        _injector.ReleaseAll();
    }
}
