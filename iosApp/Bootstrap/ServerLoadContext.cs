using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Reflection;
using System.Runtime.Loader;

namespace PocketHost.Bootstrap;

/// <summary>
/// One server run's own copy of the patched TerrariaServer.exe, FNA.dll from the server folder, and the
/// libraries TerrariaServer embeds as resources (ReLogic, Newtonsoft.Json, ...). Everything else (the
/// base class library, PocketHost.Bootstrap with <see cref="TerrariaCompat"/>) comes from the default
/// context and is shared. Mono does not support collectible contexts, so a retired run's code stays
/// loaded; <see cref="Retire"/> clears its static fields so its world, players and buffers can be freed.
/// </summary>
internal sealed class ServerLoadContext : AssemblyLoadContext
{
    private static readonly HashSet<string> CompatAssemblies = new(StringComparer.OrdinalIgnoreCase) { "System.Windows.Forms" };
    private readonly string _dir;
    private readonly Dictionary<string, Assembly> _embedded = new(StringComparer.OrdinalIgnoreCase);
    private readonly List<Assembly> _loaded = new();

    public Assembly Server { get; }

    public ServerLoadContext(int run, string serverDir, string patchedPath) : base($"TerrariaServer run {run}", isCollectible: false)
    {
        _dir = serverDir;
        Server = LoadFromAssemblyPath(patchedPath);
        _loaded.Add(Server);
    }

    protected override Assembly? Load(AssemblyName name)
    {
        var simple = name.Name;
        if (string.IsNullOrEmpty(simple)) return null;
        if (string.Equals(simple, Server.GetName().Name, StringComparison.OrdinalIgnoreCase)) return Server;
        if (simple.EndsWith(".resources", StringComparison.OrdinalIgnoreCase)) return null;
        lock (_embedded)
        {
            if (_embedded.TryGetValue(simple, out var cached)) return cached;
            // The server's own folder (FNA.dll); never the unpatched TerrariaServer.exe, handled above.
            foreach (var ext in new[] { ".dll", ".exe" })
            {
                var candidate = Path.Combine(_dir, simple + ext);
                if (File.Exists(candidate) && !candidate.EndsWith(".pockethost.exe", StringComparison.OrdinalIgnoreCase))
                {
                    var fromFile = LoadFromAssemblyPath(candidate);
                    _embedded[simple] = fromFile;
                    _loaded.Add(fromFile);
                    return fromFile;
                }
            }
            // Stand-ins shipped with the app for .NET Framework assemblies the server references but
            // never uses on a dedicated server (System.Windows.Forms). Shared by every run.
            if (CompatAssemblies.Contains(simple))
            {
                var own = Path.GetDirectoryName(typeof(ServerLoadContext).Assembly.Location);
                var stub = string.IsNullOrEmpty(own) ? null : Path.Combine(own, simple + ".dll");
                if (stub != null && File.Exists(stub))
                {
                    var shared = Default.Assemblies.FirstOrDefault(a => string.Equals(a.GetName().Name, simple, StringComparison.OrdinalIgnoreCase))
                        ?? Default.LoadFromAssemblyPath(stub);
                    _embedded[simple] = shared;
                    return shared;
                }
            }
            var resource = Server.GetManifestResourceNames()
                .FirstOrDefault(r => r.EndsWith("." + simple + ".dll", StringComparison.OrdinalIgnoreCase));
            if (resource == null) return null;
            using var stream = Server.GetManifestResourceStream(resource);
            if (stream == null) return null;
            using var copy = new MemoryStream();
            stream.CopyTo(copy);
            copy.Position = 0;
            var loaded = LoadFromStream(copy);
            _embedded[simple] = loaded;
            _loaded.Add(loaded);
            Program.Log($"[bootstrap] Loaded {loaded.GetName().Name} {loaded.GetName().Version} from embedded resource {resource}");
            return loaded;
        }
    }

    /// <summary>
    /// After a run: unhooks the handlers the run added to process-wide events (AssemblyResolve,
    /// FirstChanceException, UnhandledException, ProcessExit), which would otherwise keep firing into
    /// the old copy, then clears its static fields so the GC can free the old world. Skipped if some of
    /// the run's threads are still running, as they may still use that state.
    /// </summary>
    public void Retire(bool threadsEnded, TextWriter log)
    {
        try
        {
            Program.QuietResolve = true;
            RetireCore(threadsEnded, log);
        }
        catch (Exception e)
        {
            log.WriteLine($"[bootstrap] Could not fully release the stopped server's memory: {e.GetType().FullName}: {e.Message}");
        }
        finally
        {
            Program.QuietResolve = false;
        }
    }

    private void RetireCore(bool threadsEnded, TextWriter log)
    {
        HashSet<Assembly> mine;
        lock (_embedded) mine = new HashSet<Assembly>(_loaded);
        var unhooked = 0;
        try
        {
            unhooked += Unhook(typeof(AppContext), null, mine);
            unhooked += Unhook(typeof(AssemblyLoadContext), null, mine);
            unhooked += Unhook(typeof(AssemblyLoadContext), Default, mine);
        }
        catch (Exception e)
        {
            log.WriteLine($"[bootstrap] Could not unhook the old run's event handlers: {e.GetType().Name}: {e.Message}");
        }
        if (!threadsEnded)
        {
            log.WriteLine($"[bootstrap] Unhooked {unhooked} event handler(s); the old run's state is kept because some of its threads still run");
            return;
        }
        var cleared = 0;
        Assembly[] retired;
        lock (_embedded) retired = _loaded.ToArray();
        foreach (var assembly in retired)
        {
            var types = TerrariaCompat.LoadableTypes(assembly);
            foreach (var type in types)
            {
                if (type.IsGenericTypeDefinition) continue;
                FieldInfo[] fields;
                try
                {
                    fields = type.GetFields(BindingFlags.Static | BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.DeclaredOnly);
                }
                catch (Exception)
                {
                    continue;
                }
                foreach (var field in fields)
                {
                    if (field.IsLiteral || field.FieldType.IsValueType || field.FieldType.IsPointer) continue;
                    try
                    {
                        var value = field.GetValue(null);
                        if (value == null) continue;
                        // Third-party libraries keep timers/finalizers alive through statics (OpenNAT's
                        // NatDiscoverer); disposing now stops them, and suppressing their finalizers
                        // prevents them from reading the statics we clear below (1.4.6.2 crashed on stop
                        // with NullReferenceException in Open.Nat.Finalizer.Finalize).
                        if (value is IDisposable disposable)
                        {
                            try { disposable.Dispose(); }
                            catch (Exception) { }
                        }
                        GC.SuppressFinalize(value);
                        field.SetValue(null, null);
                        cleared++;
                    }
                    catch (Exception)
                    {
                        // initonly fields of initialized types may refuse; fine.
                    }
                }
            }
        }
        GC.Collect();
        GC.WaitForPendingFinalizers();
        GC.Collect();
        log.WriteLine($"[bootstrap] Released the stopped server's memory (unhooked {unhooked} event handler(s), cleared {cleared} static fields); managed heap now {GC.GetTotalMemory(false) / (1024 * 1024)} MB");
    }

    /// <summary>Removes, from every delegate-typed field of [owner] (static if [instance] is null), the handlers whose method lives in [mine].</summary>
    private static int Unhook(Type owner, object? instance, HashSet<Assembly> mine)
    {
        var removed = 0;
        var flags = BindingFlags.NonPublic | BindingFlags.Public | (instance == null ? BindingFlags.Static : BindingFlags.Instance);
        foreach (var field in owner.GetFields(flags))
        {
            if (!typeof(Delegate).IsAssignableFrom(field.FieldType)) continue;
            if (field.GetValue(instance) is not Delegate current) continue;
            Delegate? kept = current;
            foreach (var handler in current.GetInvocationList())
            {
                if (mine.Contains(handler.Method.Module.Assembly))
                {
                    kept = Delegate.Remove(kept, handler);
                    removed++;
                }
            }
            if (!ReferenceEquals(kept, current)) field.SetValue(instance, kept);
        }
        return removed;
    }
}
