using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Reflection;
using System.Runtime.CompilerServices;
using System.Runtime.InteropServices;
using System.Runtime.Loader;
using System.Text;
using System.Threading;
using Microsoft.Win32.SafeHandles;

namespace PocketHost.Bootstrap;

/// <summary>
/// argv: &lt;stdout fd&gt; &lt;stdin fd&gt; selftest
///   or: &lt;stdout fd&gt; &lt;stdin fd&gt; run &lt;path to .exe&gt; [server args...]
/// The file descriptors are pipe ends the iOS app opened; the app reads what this writes and
/// writes console commands this reads. iOS has no console of its own for an app, so Console.Out,
/// Console.Error and Console.In are replaced before any other code runs.
/// </summary>
public static class Program
{
    /// <summary>The app's console pipe, kept even if the server later swaps Console.Out.</summary>
    private static TextWriter _log = TextWriter.Null;

    /// <summary>Writes one of the bootstrap's own lines to the app's console.</summary>
    internal static void Log(string line) => _log.WriteLine(line);

    public static int Main(string[] args)
    {
        if (args.Length < 3 || !int.TryParse(args[0], out var outFd) || !int.TryParse(args[1], out var inFd))
        {
            return 64;
        }

        var utf8 = new UTF8Encoding(encoderShouldEmitUTF8Identifier: false);
        var outStream = new FileStream(new SafeFileHandle((IntPtr)outFd, ownsHandle: false), FileAccess.Write, bufferSize: 0);
        var inStream = new FileStream(new SafeFileHandle((IntPtr)inFd, ownsHandle: false), FileAccess.Read, bufferSize: 0);
        var writer = TextWriter.Synchronized(new StreamWriter(outStream, utf8) { AutoFlush = true });
        var reader = TextReader.Synchronized(new StreamReader(inStream, utf8));
        _log = writer;
        Console.SetOut(writer);
        Console.SetError(writer);
        Console.SetIn(reader);
        TerrariaCompat.BeginSession(reader, writer);

        if (Interlocked.Exchange(ref _unhandledHooked, 1) == 0)
        {
            AppDomain.CurrentDomain.UnhandledException += (_, e) =>
            {
                _log.WriteLine($"[bootstrap] Unhandled exception (terminating={e.IsTerminating}):");
                if (e.ExceptionObject is Exception ex) WriteExceptionChain(ex);
                else _log.WriteLine($"[bootstrap]   {e.ExceptionObject}");
            };
        }

        InstallFirstChanceLogger();

        try
        {
            return args[2] switch
            {
                "selftest" => SelfTest(),
                "run" when args.Length >= 4 => Run(args[3], args[4..]),
                // tModLoader: <tModLoader.dll> <cache dir> [server args...] (TmlLauncher / TmlPatcher).
                "runtml" when args.Length >= 5 => TmlLauncher.Run(args[3], args[5..], args[4], _log),
                // Local check: patch the server and report what changed, without running it.
                "patch" when args.Length >= 4 => TerrariaPatcher.EnsurePatched(args[3], _log) != null ? 0 : 1,
                _ => 64,
            };
        }
        catch (Exception e)
        {
            _log.WriteLine($"[bootstrap] {e.GetType().FullName}: {e.Message}");
            WriteExceptionChain(e);
            return 70;
        }
        finally
        {
            // Threads the server started end now (the Thread.Abort it relied on is gone).
            TerrariaCompat.EndSession();
            _log.Flush();
        }
    }

    private static int _unhandledHooked;
    private static int _firstChanceHooked;
    private static readonly HashSet<string> _firstChanceSeen = new();
    [ThreadStatic] private static bool _inFirstChance;

    /// <summary>
    /// Terraria swallows most exceptions on its network and update paths (a client that stalls while
    /// joining leaves no trace otherwise). Each distinct exception (type + message + throwing method)
    /// is written to the console once per app session, at most 200, with the thread it happened on.
    /// Exceptions the bootstrap itself uses to stop server threads are left out.
    /// </summary>
    private static void InstallFirstChanceLogger()
    {
        if (Environment.GetEnvironmentVariable("TPH_FIRST_CHANCE") == "0") return;
        if (Interlocked.Exchange(ref _firstChanceHooked, 1) != 0) return;
        AppDomain.CurrentDomain.FirstChanceException += (_, e) =>
        {
            if (_inFirstChance) return;
            _inFirstChance = true;
            try
            {
                var ex = e.Exception;
                if (ex is TerrariaCompat.ServerThreadStop || ex is TerrariaCompat.ServerExit || ex is OperationCanceledException) return;
                var site = ex.TargetSite;
                var where = site == null ? "?" : $"{site.DeclaringType?.FullName}.{site.Name}";
                var key = $"{ex.GetType().FullName}|{ex.Message}|{where}";
                lock (_firstChanceSeen)
                {
                    if (_firstChanceSeen.Count >= 200 || !_firstChanceSeen.Add(key)) return;
                }
                var thread = Thread.CurrentThread;
                _log.WriteLine($"[bootstrap] exception (first seen, may be handled) on thread '{thread.Name ?? thread.ManagedThreadId.ToString()}' in {where}: {ex.GetType().FullName}: {ex.Message}");
            }
            catch
            {
            }
            finally
            {
                _inFirstChance = false;
            }
        };
    }

    private static int SelfTest()
    {
        Console.WriteLine("PocketHost self-test: managed code is running");
        Console.WriteLine($"Runtime: {RuntimeInformation.FrameworkDescription} on {RuntimeInformation.OSDescription} ({RuntimeInformation.ProcessArchitecture})");
        Console.WriteLine($"RuntimeFeature.IsDynamicCodeSupported={RuntimeFeature.IsDynamicCodeSupported} IsDynamicCodeCompiled={RuntimeFeature.IsDynamicCodeCompiled}");
        Console.WriteLine($"fib(24)={Fib(24)}");
        Console.WriteLine(GlobalizationReport());
        var line = Console.ReadLine();
        Console.WriteLine($"stdin echo: {line}");
        Console.WriteLine("PocketHost self-test OK");
        return 0;
    }

    private static int Fib(int n) => n < 2 ? n : Fib(n - 1) + Fib(n - 2);

    /// <summary>
    /// One line on how globalization is set up. Terraria's GameCulture creates CultureInfo("en-US"),
    /// ("zh-Hans") etc. in a static constructor; in invariant mode that throws unless
    /// System.Globalization.PredefinedCulturesOnly is false (the default became true in .NET 8).
    /// </summary>
    private static string GlobalizationReport()
    {
        string Setting(string name) => AppContext.GetData(name)?.ToString() ?? "unset";
        string probe;
        try
        {
            var culture = new CultureInfo("en-US");
            probe = $"CultureInfo(\"en-US\") ok (name={culture.Name}, decimal='{culture.NumberFormat.NumberDecimalSeparator}')";
        }
        catch (Exception e)
        {
            probe = $"CultureInfo(\"en-US\") failed: {e.GetType().FullName}: {e.Message}";
        }
        return "[bootstrap] Globalization: Invariant=" + Setting("System.Globalization.Invariant")
            + " (env " + (Environment.GetEnvironmentVariable("DOTNET_SYSTEM_GLOBALIZATION_INVARIANT") ?? "unset") + ")"
            + ", PredefinedCulturesOnly=" + Setting("System.Globalization.PredefinedCulturesOnly")
            + " (env " + (Environment.GetEnvironmentVariable("DOTNET_SYSTEM_GLOBALIZATION_PREDEFINED_CULTURES_ONLY") ?? "unset") + ")"
            + "; " + probe;
    }

    private static int _runCount;
    private static int _resolverInstalled;

    /// <summary>Set while a stopped run is being cleaned up (its type scan asks for assemblies it never used).</summary>
    internal static volatile bool QuietResolve;

    /// <summary>
    /// Runs the server's entry point on this thread. The Mono runtime lives as long as the app (it
    /// cannot be started twice), so this is called again for every start. Each run loads its own
    /// copy of the patched server (with FNA and the libraries it embeds) into a fresh
    /// AssemblyLoadContext: Terraria keeps most of its state in static fields and its initialization
    /// is not meant to run twice (a second Main.Initialize in the same copy throws "An item with the
    /// same key has already been added" in PlayerInput.Initialize). After the run its threads are
    /// stopped, its sockets closed and its static fields cleared so the old world can be collected.
    /// </summary>
    private static int Run(string exePath, string[] serverArgs)
    {
        var fullPath = Path.GetFullPath(exePath);
        var dir = Path.GetDirectoryName(fullPath) ?? ".";
        var run = Interlocked.Increment(ref _runCount);
        InstallUnresolvedLogger();
        Directory.SetCurrentDirectory(dir);


        string patchedPath;
        try
        {
            patchedPath = TerrariaPatcher.EnsurePatched(fullPath, _log);
        }
        catch (Exception e)
        {
            _log.WriteLine($"[bootstrap] Could not patch {Path.GetFileName(fullPath)}; the server cannot run inside the app without it:");
            WriteExceptionChain(e);
            return 71;
        }

        var context = new ServerLoadContext(run, dir, patchedPath);
        var assembly = context.Server;
        // Terraria's real entry point (Terraria.LinuxLaunch.Main for the Linux server build) is the
        // one invoked, so its own resolver for the embedded libraries is registered exactly as under Mono.
        var entry = assembly.EntryPoint ?? throw new InvalidOperationException($"{Path.GetFileName(fullPath)} has no entry point");
        Console.WriteLine($"[bootstrap] Running {assembly.GetName().Name} {assembly.GetName().Version} on {RuntimeInformation.FrameworkDescription} (run {run} in this app session)");
        Console.WriteLine($"[bootstrap] Entry point: {entry.DeclaringType?.FullName}.{entry.Name}; working directory: {Environment.CurrentDirectory}; HOME={Environment.GetEnvironmentVariable("HOME") ?? "unset"}");
        Console.WriteLine($"[bootstrap] Arguments: {string.Join(" ", serverArgs.Select(a => a.Contains(' ') ? "\"" + a + "\"" : a))}");
        Console.WriteLine(GlobalizationReport());
        try
        {
            var result = entry.Invoke(null, entry.GetParameters().Length == 0 ? null : new object[] { serverArgs });
            return result is int code ? code : 0;
        }
        catch (TargetInvocationException e) when (e.InnerException is TerrariaCompat.ServerExit exit)
        {
            return exit.Code;
        }
        catch (TargetInvocationException e) when (e.InnerException != null)
        {
            _log.WriteLine($"[bootstrap] The server stopped with {e.InnerException.GetType().FullName}: {e.InnerException.Message}");
            WriteExceptionChain(e.InnerException);
            return 1;
        }
        finally
        {
            var allEnded = TerrariaCompat.EndSession();
            context.Retire(allEnded, _log);
        }
    }

    /// <summary>Names any assembly nothing could provide (the run's load context answers everything it can).</summary>
    private static void InstallUnresolvedLogger()
    {
        if (Interlocked.Exchange(ref _resolverInstalled, 1) != 0) return;
        AppDomain.CurrentDomain.AssemblyResolve += (_, e) =>
        {
            var name = new AssemblyName(e.Name).Name ?? "";
            if (!QuietResolve && !name.EndsWith(".resources", StringComparison.OrdinalIgnoreCase))
            {
                _log.WriteLine($"[bootstrap] Unresolved assembly: {e.Name} (requested by {e.RequestingAssembly?.GetName().Name ?? "unknown"})");
            }
            return null;
        };
    }

    /// <summary>
    /// Writes an exception and everything under it: each InnerException, every exception of an
    /// AggregateException, and the LoaderExceptions of a ReflectionTypeLoadException, each with its
    /// type, message, extra fields (file and type names) and stack trace.
    /// </summary>
    internal static void WriteExceptionChain(Exception root)
    {
        var seen = new HashSet<Exception>(ReferenceEqualityComparer.Instance);
        void Write(Exception e, int depth, string label)
        {
            var pad = new string(' ', 2 + depth * 2);
            if (!seen.Add(e))
            {
                _log.WriteLine($"[bootstrap]{pad}{label}(already shown) {e.GetType().FullName}");
                return;
            }
            if (depth > 32)
            {
                _log.WriteLine($"[bootstrap]{pad}(chain truncated)");
                return;
            }
            var messageLines = e.Message.Split('\n');
            _log.WriteLine($"[bootstrap]{pad}{label}{e.GetType().FullName}: {messageLines[0].TrimEnd('\r')}");
            for (var i = 1; i < messageLines.Length; i++) _log.WriteLine($"[bootstrap]{pad}  {messageLines[i].TrimEnd('\r')}");
            switch (e)
            {
                case TypeInitializationException tie:
                    _log.WriteLine($"[bootstrap]{pad}  type: {tie.TypeName}");
                    break;
                case TypeLoadException tle:
                    _log.WriteLine($"[bootstrap]{pad}  type: {tle.TypeName}");
                    break;
                case FileNotFoundException fnf:
                    _log.WriteLine($"[bootstrap]{pad}  file: {fnf.FileName}");
                    if (!string.IsNullOrEmpty(fnf.FusionLog)) _log.WriteLine($"[bootstrap]{pad}  fusion log: {fnf.FusionLog}");
                    break;
                case FileLoadException fle:
                    _log.WriteLine($"[bootstrap]{pad}  file: {fle.FileName}");
                    break;
                case BadImageFormatException bif:
                    _log.WriteLine($"[bootstrap]{pad}  file: {bif.FileName}");
                    break;
                case MissingMemberException mme:
                    _log.WriteLine($"[bootstrap]{pad}  member: {mme.Message}");
                    break;
                case CultureNotFoundException cnf:
                    _log.WriteLine($"[bootstrap]{pad}  culture name: {cnf.InvalidCultureName} id: {cnf.InvalidCultureId}");
                    break;
            }
            foreach (var line in (e.StackTrace ?? "(no stack trace)").Split('\n'))
            {
                _log.WriteLine($"[bootstrap]{pad}  {line.TrimEnd('\r')}");
            }
            if (e is ReflectionTypeLoadException rtle)
            {
                var loaderExceptions = rtle.LoaderExceptions;
                _log.WriteLine($"[bootstrap]{pad}  LoaderExceptions: {loaderExceptions.Length}");
                for (var i = 0; i < loaderExceptions.Length; i++)
                {
                    if (loaderExceptions[i] is { } le) Write(le, depth + 1, $"LoaderException[{i}] ");
                }
            }
            if (e is AggregateException agg)
            {
                for (var i = 0; i < agg.InnerExceptions.Count; i++)
                {
                    Write(agg.InnerExceptions[i], depth + 1, $"InnerExceptions[{i}] ");
                }
            }
            else if (e.InnerException != null)
            {
                Write(e.InnerException, depth + 1, "InnerException: ");
            }
        }
        try
        {
            Write(root, 0, "");
        }
        catch (Exception printing)
        {
            _log.WriteLine($"[bootstrap] (could not print the whole exception: {printing.GetType().FullName}: {printing.Message})");
            _log.WriteLine(root.ToString());
        }
    }
}
