using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json.Nodes;
using PocketHoster.Workshop;

if (args.Length != 3)
{
    Console.Error.WriteLine("Usage: PocketHoster.Workshop <downloadsDir> <secret> <unixSocketPath>");
    return 2;
}

var downloadsRoot = Path.GetFullPath(args[0]);
var secret = args[1];
var endpoint = args[2];
Directory.CreateDirectory(downloadsRoot);

using var steam = new AnonymousSteamSession();
using var listener = new Socket(AddressFamily.Unix, SocketType.Stream, ProtocolType.Unspecified);

if (File.Exists(endpoint)) File.Delete(endpoint);
listener.Bind(new UnixDomainSocketEndPoint(endpoint));
listener.Listen(12);
File.WriteAllText(endpoint + ".ready", "ok");
Console.WriteLine($"[WorkshopBridge] Listening on {endpoint}");

while (true)
{
    var socket = await listener.AcceptAsync();
    _ = HandleClientAsync(socket);
}

async Task HandleClientAsync(Socket socket)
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

            var method = req["method"]?.GetValue<string>() ?? "";
            var data = req["params"]?.AsObject() ?? new JsonObject();
            using var timeout = new CancellationTokenSource(
                TimeSpan.FromSeconds(method == "workshop.download" ? 300 : 45));
            var ct = timeout.Token;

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
                    ulong.Parse(data["id"]!.GetValue<string>()),
                    token), ct),
                "workshop.findMod" => await steam.RunAsync((client, token) => WorkshopService.FindModAsync(
                    client,
                    data["name"]!.GetValue<string>(),
                    token), ct),
                "workshop.download" => await steam.RunAsync((client, token) =>
                {
                    var appId = data["appId"]?.GetValue<uint>() ?? 1281930u;
                    var id = ulong.Parse(data["id"]!.GetValue<string>());
                    var destDir = Path.Combine(downloadsRoot, $"{appId}-{id}-{Guid.NewGuid():N}");
                    return WorkshopService.DownloadAsync(
                        client,
                        appId,
                        id,
                        destDir,
                        (msg, pct) =>
                        {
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
