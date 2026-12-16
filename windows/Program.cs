using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using Ishara.Windows.Input;
using Ishara.Windows.Net;

Console.WriteLine("Ishara Remote - Windows Receiver (M1 test build)");
Console.WriteLine($"Listening on TCP port {TcpInputServer.DefaultPort} (no pairing/TLS in M1)");
Console.WriteLine("Local IPv4 addresses:");

foreach (var ip in GetLocalIPv4Addresses())
{
    Console.WriteLine($"  - {ip}");
}

using var cts = new CancellationTokenSource();
Console.CancelKeyPress += (_, e) =>
{
    e.Cancel = true;
    cts.Cancel();
};

var injector = new Win32InputInjector();
await using var server = new TcpInputServer(injector, TcpInputServer.DefaultPort);

Console.WriteLine("Press Ctrl+C to stop.");
await server.RunAsync(cts.Token);

static IEnumerable<IPAddress> GetLocalIPv4Addresses()
{
    foreach (var ni in NetworkInterface.GetAllNetworkInterfaces())
    {
        if (ni.OperationalStatus != OperationalStatus.Up)
        {
            continue;
        }
        if (ni.NetworkInterfaceType == NetworkInterfaceType.Loopback)
        {
            continue;
        }

        foreach (var ua in ni.GetIPProperties().UnicastAddresses)
        {
            if (ua.Address.AddressFamily == AddressFamily.InterNetwork)
            {
                yield return ua.Address;
            }
        }
    }
}
