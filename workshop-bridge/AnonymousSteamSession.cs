using SteamKit2;
using SteamKit2.Discovery;

namespace PocketHoster.Workshop;

internal readonly record struct SteamRoute(ProtocolTypes Protocol, bool Bootstrap = false)
{
    public string Label => $"{Protocol}{(Bootstrap ? "+Bootstrap" : "+Directory")}";
}

internal sealed class AnonymousSteamConnection : IDisposable
{
    private readonly SteamUser user;
    private readonly CallbackManager callbacks;
    private readonly CancellationTokenSource lifetime = new();
    private readonly TaskCompletionSource<bool> connected = new(TaskCreationOptions.RunContinuationsAsynchronously);
    private readonly TaskCompletionSource<SteamUser.LoggedOnCallback> loggedOn = new(TaskCreationOptions.RunContinuationsAsynchronously);
    private readonly List<IDisposable> subscriptions = [];
    private int disposed;

    public SteamClient Client { get; }
    public bool IsConnected => Client.IsConnected && Volatile.Read(ref disposed) == 0;

    public AnonymousSteamConnection(SteamRoute route)
    {
        var provider = new MemoryServerListProvider();
        if (route.Bootstrap)
        {
            provider.UpdateServerListAsync([
                ServerRecord.CreateWebSocketServer(SmartCMServerList.DefaultServerWebsocket),
                ServerRecord.CreateDnsSocketServer(SmartCMServerList.DefaultServerNetfilter),
            ]).GetAwaiter().GetResult();
        }

        Client = new SteamClient(SteamConfiguration.Create(c => c
            .WithProtocolTypes(route.Protocol)
            .WithConnectionTimeout(TimeSpan.FromSeconds(10))
            .WithDirectoryFetch(!route.Bootstrap)
            .WithServerListProvider(provider)
            .WithHttpClientFactory(_ => new HttpClient { Timeout = TimeSpan.FromSeconds(10) })));

        user = Client.GetHandler<SteamUser>()!;
        callbacks = new CallbackManager(Client);
        subscriptions.Add(callbacks.Subscribe<SteamClient.ConnectedCallback>(_ => connected.TrySetResult(true)));
        subscriptions.Add(callbacks.Subscribe<SteamUser.LoggedOnCallback>(c => loggedOn.TrySetResult(c)));
        subscriptions.Add(callbacks.Subscribe<SteamClient.DisconnectedCallback>(_ =>
        {
            connected.TrySetException(new IOException($"Disconnected from Steam ({route.Label})"));
            loggedOn.TrySetException(new IOException($"Disconnected during anonymous logon ({route.Label})"));
        }));

        _ = Task.Run(() =>
        {
            while (!lifetime.IsCancellationRequested)
            {
                callbacks.RunWaitCallbacks(TimeSpan.FromMilliseconds(150));
            }
        });
    }

    public async Task ConnectAndLogOnAsync(CancellationToken ct)
    {
        Client.Connect();
        await connected.Task.WaitAsync(TimeSpan.FromSeconds(12), ct);
        user.LogOnAnonymous();
        var result = await loggedOn.Task.WaitAsync(TimeSpan.FromSeconds(15), ct);
        if (result.Result != EResult.OK)
            throw new IOException($"Anonymous Steam logon failed: {result.Result}");
    }

    public void Dispose()
    {
        if (Interlocked.Exchange(ref disposed, 1) != 0) return;
        lifetime.Cancel();
        foreach (var sub in subscriptions) sub.Dispose();
        _ = Task.Run(() =>
        {
            try { Client.Disconnect(); }
            catch { /* Ignore teardown error */ }
        });
    }
}

internal sealed class AnonymousSteamSession : IDisposable
{
    private static readonly SteamRoute[] Routes =
    [
        new(ProtocolTypes.WebSocket, false),
        new(ProtocolTypes.Tcp, false),
        new(ProtocolTypes.WebSocket, true),
        new(ProtocolTypes.Tcp, true),
    ];

    private readonly SemaphoreSlim gate = new(1, 1);
    private AnonymousSteamConnection? active;
    private int routeIndex;

    public async Task<T> RunAsync<T>(Func<SteamClient, CancellationToken, Task<T>> action, CancellationToken ct)
    {
        Exception? lastError = null;
        for (int attempt = 0; attempt < Routes.Length; attempt++)
        {
            ct.ThrowIfCancellationRequested();
            var conn = await EnsureConnectedAsync(ct);
            try
            {
                return await action(conn.Client, ct);
            }
            catch (Exception ex) when (!ct.IsCancellationRequested)
            {
                Console.Error.WriteLine($"[SteamSession] Operation failed: {ex.Message}");
                lastError = ex;
                await RetireAsync(conn);
            }
        }
        throw new IOException($"Steam Workshop connection failed: {lastError?.Message}", lastError);
    }

    private async Task<AnonymousSteamConnection> EnsureConnectedAsync(CancellationToken ct)
    {
        await gate.WaitAsync(ct);
        try
        {
            if (active is { IsConnected: true }) return active;
            active?.Dispose();
            active = null;

            Exception? last = null;
            for (int i = 0; i < Routes.Length; i++)
            {
                var route = Routes[(routeIndex + i) % Routes.Length];
                Console.WriteLine($"[SteamSession] Trying {route.Label}...");
                var candidate = new AnonymousSteamConnection(route);
                try
                {
                    await candidate.ConnectAndLogOnAsync(ct);
                    Console.WriteLine($"[SteamSession] Connected via {route.Label}");
                    routeIndex = (routeIndex + i) % Routes.Length;
                    active = candidate;
                    return candidate;
                }
                catch (Exception ex)
                {
                    Console.Error.WriteLine($"[SteamSession] Route {route.Label} failed: {ex.Message}");
                    last = ex;
                    candidate.Dispose();
                }
            }
            throw new IOException($"Unable to reach Steam Workshop servers: {last?.Message}", last);
        }
        finally
        {
            gate.Release();
        }
    }

    private async Task RetireAsync(AnonymousSteamConnection target)
    {
        await gate.WaitAsync();
        try
        {
            if (ReferenceEquals(active, target))
            {
                active.Dispose();
                active = null;
                routeIndex = (routeIndex + 1) % Routes.Length;
            }
        }
        finally
        {
            gate.Release();
        }
    }

    public void Dispose()
    {
        active?.Dispose();
        active = null;
        gate.Dispose();
    }
}
