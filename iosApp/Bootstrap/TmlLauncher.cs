using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Reflection;
using System.Runtime.Loader;
using PocketHost.TmlHooks;

namespace PocketHost.Bootstrap;

/// <summary>
/// Runs a tModLoader dedicated server inside the app's process. The user's tModLoader install (unzipped
/// official release) is never modified: <see cref="TmlPatcher"/> writes a JIT-less copy of the three
/// assemblies it rewrites to the app's cache, and the libraries tModLoader normally finds through its
/// deps.json (Libraries/...) are resolved here. tModLoader keeps its state in statics of the default
/// load context, so one app session runs it once; starting it again needs an app restart.
/// </summary>
public static class TmlLauncher
{
    private static int _started;

    /// <summary>Stack for tModLoader's main thread (virtual memory; only what is used is committed).</summary>
    public const int StackBytes = 256 * 1024 * 1024;

    public static int Run(string tmlDllPath, string[] serverArgs, string cacheRoot, TextWriter log)
    {
        var installDir = Path.GetDirectoryName(Path.GetFullPath(tmlDllPath)) ?? ".";
        if (System.Threading.Interlocked.Exchange(ref _started, 1) != 0)
        {
            log.WriteLine("[tml-ios] tModLoader already ran in this app session and cannot start twice in one process. Close the app fully (swipe it away in the app switcher) and start the server again.");
            return 75;
        }
        // -tphbasedir <dir> (the app's own argument, not tModLoader's): tModLoader makes AppContext.BaseDirectory
        // its working directory and writes tModLoader-Logs there. On iOS that is inside the read-only app bundle,
        // so the app points it at the server's own folder (Files app: <server>/tModLoader-Logs).
        string? tmlLogsDir = null;
        var args = new List<string>(serverArgs);
        var baseIndex = args.IndexOf("-tphbasedir");
        if (baseIndex >= 0 && baseIndex + 1 < args.Count)
        {
            var baseDir = Path.GetFullPath(args[baseIndex + 1]);
            args.RemoveRange(baseIndex, 2);
            Directory.CreateDirectory(baseDir);
            if (!baseDir.EndsWith(Path.DirectorySeparatorChar)) baseDir += Path.DirectorySeparatorChar;
            AppContext.SetData("APP_CONTEXT_BASE_DIRECTORY", baseDir);
            log.WriteLine($"[tml-ios] tModLoader logs: {Path.Combine(baseDir, "tModLoader-Logs")}");
            tmlLogsDir = Path.Combine(baseDir, "tModLoader-Logs");
        }
        // MonoLaunch's native-library resolver lists Libraries/Native/<OS> and throws when it is missing.
        try { Directory.CreateDirectory(Path.Combine(installDir, "Libraries", "Native", "OSX")); } catch (Exception) { }
        serverArgs = args.ToArray();
        HookSlots.Log = log;
        var hooksPath = typeof(HookSlots).Assembly.Location;
        var patched = TmlPatcher.EnsurePatched(installDir, cacheRoot, hooksPath, log);

        var map = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        var libs = Path.Combine(installDir, "Libraries");
        if (Directory.Exists(libs))
        {
            var sep = Path.DirectorySeparatorChar;
            foreach (var file in Directory.EnumerateFiles(libs, "*.dll", SearchOption.AllDirectories)
                         .Where(p => !p.Contains(sep + "Native" + sep) && !p.Contains(sep + "runtimes" + sep))
                         .OrderBy(p => p.Contains("net8.0") ? 2 : p.Contains("netstandard2.1") ? 1 : 0)
                         .ThenBy(p => p, StringComparer.Ordinal))
            {
                map[Path.GetFileNameWithoutExtension(file)] = file; // later (better) entries win
            }
            // Packages whose lib/ copy is only a reference assembly (Steamworks.NET) carry the real one per OS
            // under runtimes/<os>/lib; Mono refuses reference assemblies ("Invalid Image"). iOS takes the macOS build.
            var os = OperatingSystem.IsLinux() ? "linux" : "osx";
            var marker = sep + "runtimes" + sep + os + sep + "lib" + sep;
            foreach (var file in Directory.EnumerateFiles(libs, "*.dll", SearchOption.AllDirectories).Where(p => p.Contains(marker)))
            {
                map[Path.GetFileNameWithoutExtension(file)] = file;
            }
        }
        foreach (var kv in patched.Files) map[kv.Key] = kv.Value;

        var loaded = new Dictionary<string, Assembly>(StringComparer.OrdinalIgnoreCase);
        AssemblyLoadContext.Default.Resolving += (ctx, name) =>
        {
            var simple = name.Name;
            if (simple == null || simple.EndsWith(".resources", StringComparison.OrdinalIgnoreCase)) return null;
            lock (loaded)
            {
                if (loaded.TryGetValue(simple, out var a)) return a;
                if (!map.TryGetValue(simple, out var path)) return null;
                a = ctx.LoadFromAssemblyPath(path);
                loaded[simple] = a;
                return a;
            }
        };

        var tml = AssemblyLoadContext.Default.LoadFromAssemblyPath(patched.Files["tModLoader"]);
        lock (loaded) loaded["tModLoader"] = tml;
        Directory.SetCurrentDirectory(installDir);
        var entry = tml.EntryPoint ?? throw new InvalidOperationException("tModLoader.dll has no entry point");
        log.WriteLine($"[tml-ios] Starting {tml.GetName().Name} {tml.GetName().Version} ({entry.DeclaringType?.FullName}.{entry.Name}) with: {string.Join(" ", serverArgs)}");

        // Mono's interpreter uses far more native stack per managed call than JIT code, so tModLoader's
        // main thread gets a big one (deep recursion beyond the interpreter's own stack is handled by StackSpill).
        var code = 0;
        var thread = new System.Threading.Thread(() =>
        {
            try
            {
                var result = entry.Invoke(null, new object[] { serverArgs });
                code = result is int c ? c : 0;
            }
            catch (TargetInvocationException e) when (e.InnerException is TmlServerExit exit)
            {
                code = exit.Code;
            }
            catch (TargetInvocationException e) when (e.InnerException != null)
            {
                log.WriteLine($"[tml-ios] tModLoader stopped with {e.InnerException.GetType().FullName}: {e.InnerException.Message}");
                log.WriteLine(e.InnerException.ToString());
                code = 1;
            }
        }, StackBytes) { Name = "tModLoader main" };
        thread.Start();
        thread.Join();
        log.WriteLine($"[tml-ios] tModLoader ended with code {code} ({StackSpill.Count} deep-recursion thread hand-offs)");
        if (code != 0 && tmlLogsDir != null) EchoLogTail(tmlLogsDir, log);
        return code;
    }

    /// <summary>On a failed run, copies the end of tModLoader's own newest log to the console (its fatal error is there).</summary>
    private static void EchoLogTail(string logsDir, TextWriter log)
    {
        try
        {
            var newest = Directory.EnumerateFiles(logsDir, "*.log").OrderByDescending(File.GetLastWriteTimeUtc).FirstOrDefault();
            if (newest == null) return;
            string[] lines;
            using (var fs = new FileStream(newest, FileMode.Open, FileAccess.Read, FileShare.ReadWrite))
            using (var sr = new StreamReader(fs)) lines = sr.ReadToEnd().Split('\n');
            // The fatal error is the first FATAL/ERROR entry; later lines are mostly the exit unwinding.
            var first = Array.FindIndex(lines, l => l.Contains("/FATAL]") || l.Contains("/ERROR]"));
            if (first >= 0)
            {
                log.WriteLine($"[tml-ios] First error in {Path.GetFileName(newest)}:");
                foreach (var line in lines.Skip(first).Take(40)) if (line.Length > 0) log.WriteLine("  " + line.TrimEnd('\r'));
            }
            log.WriteLine($"[tml-ios] Last lines of {Path.GetFileName(newest)}:");
            foreach (var line in lines.Skip(Math.Max(0, lines.Length - 20))) if (line.Length > 0) log.WriteLine("  " + line.TrimEnd('\r'));
        }
        catch (Exception e)
        {
            log.WriteLine($"[tml-ios] Could not read tModLoader's log: {e.Message}");
        }
    }
}
