using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Reflection;
using System.Runtime.CompilerServices;
using System.Runtime.InteropServices;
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
        _log = writer;
        Console.SetOut(writer);
        Console.SetError(writer);
        Console.SetIn(TextReader.Synchronized(new StreamReader(inStream, utf8)));

        AppDomain.CurrentDomain.UnhandledException += (_, e) =>
        {
            _log.WriteLine($"[bootstrap] Unhandled exception (terminating={e.IsTerminating}):");
            if (e.ExceptionObject is Exception ex) WriteExceptionChain(ex);
            else _log.WriteLine($"[bootstrap]   {e.ExceptionObject}");
        };

        try
        {
            return args[2] switch
            {
                "selftest" => SelfTest(),
                "run" when args.Length >= 4 => Run(args[3], args[4..]),
                _ => 64,
            };
        }
        catch (Exception e)
        {
            _log.WriteLine($"[bootstrap] {e.GetType().FullName}: {e.Message}");
            WriteExceptionChain(e);
            return 70;
        }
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

    private static int Run(string exePath, string[] serverArgs)
    {
        var fullPath = Path.GetFullPath(exePath);
        var dir = Path.GetDirectoryName(fullPath) ?? ".";
        Assembly? serverAssembly = null;
        var fromResources = new Dictionary<string, Assembly>(StringComparer.OrdinalIgnoreCase);

        // Runs before Terraria's own handler (LinuxLaunch.Main adds one for the libraries embedded
        // as resources: ReLogic, Newtonsoft.Json, Ionic.Zip.CF, CsvHelper, Steamworks.NET, RailSDK.Net).
        // It answers from the server's folder, then from those same embedded resources (so the
        // server gets the same bytes it would load itself), and names whatever nothing can provide.
        AppDomain.CurrentDomain.AssemblyResolve += (_, e) =>
        {
            var name = new AssemblyName(e.Name).Name;
            if (string.IsNullOrEmpty(name)) return null;
            try
            {
                foreach (var ext in new[] { ".dll", ".exe" })
                {
                    var candidate = Path.Combine(dir, name + ext);
                    if (File.Exists(candidate)) return Assembly.LoadFrom(candidate);
                }
                if (name.EndsWith(".resources", StringComparison.OrdinalIgnoreCase)) return null;
                lock (fromResources)
                {
                    if (fromResources.TryGetValue(name, out var cached)) return cached;
                    var host = serverAssembly;
                    var resource = host?.GetManifestResourceNames()
                        .FirstOrDefault(r => r.EndsWith("." + name + ".dll", StringComparison.OrdinalIgnoreCase));
                    if (host != null && resource != null)
                    {
                        using var stream = host.GetManifestResourceStream(resource);
                        if (stream != null)
                        {
                            using var copy = new MemoryStream();
                            stream.CopyTo(copy);
                            var loaded = Assembly.Load(copy.ToArray());
                            fromResources[name] = loaded;
                            _log.WriteLine($"[bootstrap] Loaded {loaded.GetName().Name} {loaded.GetName().Version} from embedded resource {resource}");
                            return loaded;
                        }
                    }
                }
            }
            catch (Exception ex)
            {
                _log.WriteLine($"[bootstrap] Loading assembly {e.Name} failed:");
                WriteExceptionChain(ex);
                return null;
            }
            _log.WriteLine($"[bootstrap] Unresolved assembly: {e.Name} (requested by {e.RequestingAssembly?.GetName().Name ?? "unknown"})");
            return null;
        };
        Directory.SetCurrentDirectory(dir);

        var assembly = Assembly.LoadFrom(fullPath);
        serverAssembly = assembly;
        var serverRunning = true;
        var watcher = new Thread(() =>
        {
            while (Volatile.Read(ref serverRunning))
            {
                DetachBroadcastThread(assembly);
                Thread.Sleep(500);
            }
        }) { IsBackground = true, Name = "PocketHost broadcast watcher" };
        watcher.Start();
        // Terraria's real entry point (Terraria.LinuxLaunch.Main for the Linux server build) is the
        // one invoked, so its own resolver for the embedded libraries is registered exactly as under Mono.
        var entry = assembly.EntryPoint ?? throw new InvalidOperationException($"{Path.GetFileName(fullPath)} has no entry point");
        Console.WriteLine($"[bootstrap] Running {assembly.GetName().Name} {assembly.GetName().Version} on {RuntimeInformation.FrameworkDescription}");
        Console.WriteLine($"[bootstrap] Entry point: {entry.DeclaringType?.FullName}.{entry.Name}; working directory: {Environment.CurrentDirectory}; HOME={Environment.GetEnvironmentVariable("HOME") ?? "unset"}");
        Console.WriteLine(GlobalizationReport());
        try
        {
            var result = entry.Invoke(null, entry.GetParameters().Length == 0 ? null : new object[] { serverArgs });
            return result is int code ? code : 0;
        }
        catch (TargetInvocationException e) when (e.InnerException != null)
        {
            _log.WriteLine($"[bootstrap] The server stopped with {e.InnerException.GetType().FullName}: {e.InnerException.Message}");
            WriteExceptionChain(e.InnerException);
            return 1;
        }
        finally
        {
            Volatile.Write(ref serverRunning, false);
        }
    }

    /// <summary>
    /// Terraria stops its LAN broadcast thread with Thread.Abort (Netplay.StopBroadCasting, called
    /// when the server loop ends), which modern .NET (Mono included) does not support: it throws
    /// PlatformNotSupportedException on the server loop thread, and that unhandled exception ends
    /// the whole process, the app included. A watcher checks twice a second while the server runs and,
    /// once the thread exists, makes it a background thread and clears Netplay's reference to it, so
    /// StopBroadCasting skips the abort and only closes the UDP client (the thread's send is in a
    /// try/catch, so after that it just idles). Watching instead of intercepting the "exit" command
    /// also covers stops that don't come from the console.
    /// </summary>
    private static void DetachBroadcastThread(Assembly server)
    {
        try
        {
            var field = server.GetType("Terraria.Netplay")?.GetField("broadcastThread", BindingFlags.NonPublic | BindingFlags.Static);
            if (field == null) return;
            if (field.GetValue(null) is Thread thread)
            {
                thread.IsBackground = true;
                field.SetValue(null, null);
                _log.WriteLine("[bootstrap] Detached the LAN broadcast thread (Thread.Abort is not supported on this runtime)");
            }
        }
        catch (Exception e)
        {
            _log.WriteLine($"[bootstrap] Could not detach the LAN broadcast thread: {e.GetType().FullName}: {e.Message}");
        }
    }

    /// <summary>
    /// Writes an exception and everything under it: each InnerException, every exception of an
    /// AggregateException, and the LoaderExceptions of a ReflectionTypeLoadException, each with its
    /// type, message, extra fields (file and type names) and stack trace.
    /// </summary>
    private static void WriteExceptionChain(Exception root)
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
