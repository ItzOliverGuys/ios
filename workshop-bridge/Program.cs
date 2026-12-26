using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json.Nodes;
using PocketHoster.Workshop;

string downloadsRoot;
string secret;
string endpoint;

if (args.Length == 2)
{
    downloadsRoot = Path.GetFullPath(args[0]);
    endpoint = args[1];
    secret = Environment.GetEnvironmentVariable("POCKETHOSTER_WORKSHOP_SECRET") ?? "";
    Environment.SetEnvironmentVariable("POCKETHOSTER_WORKSHOP_SECRET", null);
    if (string.IsNullOrEmpty(secret))
    {
        Console.Error.WriteLine("Missing POCKETHOSTER_WORKSHOP_SECRET environment variable.");
        return 2;
    }
}
else if (args.Length == 3)
{
    // Legacy invocation fallback
    downloadsRoot = Path.GetFullPath(args[0]);
    secret = args[1];
    endpoint = args[2];
}
else
{
    Console.Error.WriteLine("Usage: PocketHoster.Workshop <downloadsDir> <unixSocketPath>");
    return 2;
}
Directory.CreateDirectory(downloadsRoot);

var idleTimeout = TimeSpan.FromMinutes(3);
long lastActivityTicks = DateTime.UtcNow.Ticks;
int activeClients = 0;
using var shutdownCts = new CancellationTokenSource();

void TouchActivity() => Interlocked.Exchange(ref lastActivityTicks, DateTime.UtcNow.Ticks);

using var steam = new AnonymousSteamSession();
bool useTcp = endpoint.StartsWith("tcp://", StringComparison.OrdinalIgnoreCase);
Socket listener;
if (useTcp)
{
    var hostPort = endpoint.Substring("tcp://".Length);
    var colonIdx = hostPort.LastIndexOf(':');
    var port = colonIdx >= 0 && int.TryParse(hostPort.Substring(colonIdx + 1), out var p) ? p : 0;
    listener = new Socket(AddressFamily.InterNetwork, SocketType.Stream, ProtocolType.Tcp);
    listener.Bind(new System.Net.IPEndPoint(System.Net.IPAddress.Loopback, port));
    listener.Listen(12);
    var boundPort = ((System.Net.IPEndPoint)listener.LocalEndPoint!).Port;
    Console.WriteLine($"[WorkshopBridge] READY_TCP:{boundPort}");
    Console.WriteLine($"[WorkshopBridge] Listening on 127.0.0.1:{boundPort} (idle shutdown after {(int)idleTimeout.TotalSeconds}s)");
}
else
{
    listener = new Socket(AddressFamily.Unix, SocketType.Stream, ProtocolType.Unspecified);
    if (File.Exists(endpoint)) File.Delete(endpoint);
    listener.Bind(new UnixDomainSocketEndPoint(endpoint));
    listener.Listen(12);
    File.WriteAllText(endpoint + ".ready", "ok");
    Console.WriteLine($"[WorkshopBridge] Listening on {endpoint} (idle shutdown after {(int)idleTimeout.TotalSeconds}s)");
}
using var listenerGuard = listener;

// Background idle watchdog: releases PRoot + .NET 8 + SteamKit2 RAM when Workshop is not in use.
_ = Task.Run(async () =>
{
    while (!shutdownCts.IsCancellationRequested)
    {
        try
        {
            await Task.Delay(TimeSpan.FromSeconds(15), shutdownCts.Token);
        }
        catch (OperationCanceledException)
        {
            break;
        }
        if (Volatile.Read(ref activeClients) > 0) continue;
        var idleFor = TimeSpan.FromTicks(DateTime.UtcNow.Ticks - Volatile.Read(ref lastActivityTicks));
        if (idleFor >= idleTimeout)
        {
            Console.WriteLine("[WorkshopBridge] Idle timeout reached; shutting down to free RAM.");
            shutdownCts.Cancel();
            break;
        }
    }
});

try
{
    while (!shutdownCts.IsCancellationRequested)
    {
        var socket = await listener.AcceptAsync(shutdownCts.Token);
        TouchActivity();
        _ = HandleClientAsync(socket);
    }
}
catch (OperationCanceledException)
{
    // Clean idle or explicit shutdown
}
finally
{
    if (!useTcp)
    {
        try { if (File.Exists(endpoint)) File.Delete(endpoint); } catch { /* ignore */ }
        try { if (File.Exists(endpoint + ".ready")) File.Delete(endpoint + ".ready"); } catch { /* ignore */ }
    }
}

return 0;

async Task HandleClientAsync(Socket socket)
{
    Interlocked.Increment(ref activeClients);
    try
    {
        using (socket)
        {
            socket.ReceiveTimeout = 60_000;
            await using var stream = new NetworkStream(socket);
            using var reader = new StreamReader(stream, new UTF8Encoding(false), false, 8192, true);
            await using var writer = new StreamWriter(stream, new UTF8Encoding(false), 8192, true) { AutoFlush = true };
            var writeLock = new SemaphoreSlim(1, 1);

            async Task SendJsonAsync(JsonObject obj)
            {
                await writeLock.WaitAsync();
                try
                {
                    await writer.WriteLineAsync(obj.ToJsonString());
                }
                finally
                {
                    writeLock.Release();
                }
            }

            try
            {
                var line = await reader.ReadLineAsync().WaitAsync(TimeSpan.FromSeconds(15));
                if (string.IsNullOrEmpty(line) || line.Length > 100_000) return;

                var req = JsonNode.Parse(line)!.AsObject();
                var supplied = req["secret"]?.GetValue<string>() ?? "";
                if (!CryptographicOperations.FixedTimeEquals(
                        Encoding.UTF8.GetBytes(secret),
                        Encoding.UTF8.GetBytes(supplied)))
                {
                    await SendJsonAsync(new JsonObject { ["ok"] = false, ["error"] = "Unauthorized" });
                    return;
                }

                TouchActivity();
                var method = req["method"]?.GetValue<string>() ?? "";
                var data = req["params"]?.AsObject() ?? new JsonObject();

                if (method == "shutdown")
                {
                    await SendJsonAsync(new JsonObject { ["ok"] = true, ["data"] = new JsonObject { ["stopping"] = true } });
                    Console.WriteLine("[WorkshopBridge] Shutdown requested; exiting to free RAM.");
                    shutdownCts.Cancel();
                    return;
                }

                using var timeout = new CancellationTokenSource(
                    TimeSpan.FromSeconds(method == "workshop.download" ? 300 : 45));
                using var linked = CancellationTokenSource.CreateLinkedTokenSource(timeout.Token, shutdownCts.Token);
                var ct = linked.Token;

                JsonNode? result = method switch
                {
                    "ping" => new JsonObject { ["ready"] = true },
                    "workshop.query" => await steam.RunAsync((client, token) => WorkshopService.QueryAsync(
                        client,
                        new WorkshopQuery(
                            AppId: data["appId"]?.GetValue<uint>() ?? 1281930u,
                            Sort: data["sort"]?.GetValue<string>() ?? "popular",
                            Page: data["page"]?.GetValue<uint>() ?? 1u,
                            PageSize: data["pageSize"]?.GetValue<uint>() ?? 20u,
                            Search: data["search"]?.GetValue<string>(),
                            Category: data["category"]?.GetValue<string>(),
                            Version: data["version"]?.GetValue<string>(),
                            Days: data["days"]?.GetValue<uint>() ?? 90u),
                        token), ct),
                    "workshop.details" => await steam.RunAsync((client, token) => WorkshopService.DetailsAsync(
                        client,
                        data["appId"]?.GetValue<uint>() ?? 1281930u,
                        ulong.Parse(data["id"]?.GetValue<string>() ?? "0"),
                        token), ct),
                    "workshop.batchDetails" => await steam.RunAsync((client, token) =>
                    {
                        var appId = data["appId"]?.GetValue<uint>() ?? 1281930u;
                        var ids = (data["ids"]?.AsArray() ?? [])
                            .Select(node => ulong.TryParse(node?.GetValue<string>(), out var v) ? v : 0UL)
                            .Where(v => v != 0UL)
                            .ToList();
                        return WorkshopService.BatchDetailsAsync(client, appId, ids, token);
                    }, ct),
                    "workshop.findMod" => await steam.RunAsync((client, token) => WorkshopService.FindModAsync(
                        client,
                        data["name"]?.GetValue<string>() ?? "",
                        token), ct) ?? new JsonObject(),
                    "workshop.download" => await steam.RunAsync((client, token) =>
                    {
                        var appId = data["appId"]?.GetValue<uint>() ?? 1281930u;
                        var id = ulong.Parse(data["id"]?.GetValue<string>() ?? "0");
                        var destDir = Path.Combine(downloadsRoot, $"{appId}_{id}_{Guid.NewGuid():N}");
                        Directory.CreateDirectory(destDir);
                        return WorkshopService.DownloadAsync(
                            client,
                            appId,
                            id,
                            destDir,
                            (msg, pct) =>
                            {
                                TouchActivity();
                                _ = SendJsonAsync(new JsonObject
                                {
                                    ["event"] = "progress",
                                    ["message"] = msg,
                                    ["progress"] = pct,
                                });
                            },
                            token);
                    }, ct),
                    _ => throw new ArgumentException($"Unknown method: {method}"),
                };

                TouchActivity();
                await SendJsonAsync(new JsonObject
                {
                    ["ok"] = true,
                    ["data"] = result,
                });
            }
            catch (Exception ex)
            {
                try
                {
                    await SendJsonAsync(new JsonObject
                    {
                        ["ok"] = false,
                        ["error"] = ex.Message,
                    });
                }
                catch
                {
                    // Client disconnected
                }
            }
        }
    }
    finally
    {
        TouchActivity();
        Interlocked.Decrement(ref activeClients);
    }
}
