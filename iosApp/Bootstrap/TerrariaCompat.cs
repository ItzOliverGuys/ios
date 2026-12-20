using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Runtime.CompilerServices;
using System.Threading;

namespace PocketHost.Bootstrap;

/// <summary>
/// What TerrariaServer calls instead of the .NET Framework / desktop APIs that do not work inside an
/// iOS app. <see cref="TerrariaPatcher"/> rewrites the server's call sites to these methods (only in the
/// app's own patched copy of the downloaded TerrariaServer.exe). Every method keeps the stack shape of
/// the call it replaces: an instance call becomes a static method whose first parameter is the instance.
///
/// Why each one exists (all seen on the embedded Mono runtime, iOS simulator, Terraria 1.4.4.9):
/// - Console.Title / Clear / ReadKey / InputEncoding / OutputEncoding throw PlatformNotSupportedException
///   on iOS (ConsolePal.iOS). Main.DedServ sets Console.Title outside any try/catch, so the server died
///   at start; the exception then reached Program.DisplayException, which needs System.Windows.Forms
///   (MessageBox), and that failed too ("Could not load file or assembly System.Windows.Forms").
/// - MessageBox.Show: there is no Windows Forms; the text goes to the console instead.
/// - Thread.Abort throws PlatformNotSupportedException on modern .NET; Netplay.StopBroadCasting calls it
///   when the server stops. Threads the server creates are wrapped so an "abort" ends them at their next
///   Thread.Sleep, and they never take the app down with an unhandled exception.
/// - Console.ReadLine: Main.ReadLineInput loops while ReadLine returns null, so at end of input it would
///   spin forever on a CPU core. A server thread whose session has ended, or whose input has ended, is
///   stopped instead.
/// - Environment.Exit would end the whole app (iOS has no separate server process); it ends the server
///   run instead.
/// - Process.PriorityClass cannot be set on iOS; ignored.
/// - Assembly.GetTypes fails as a whole when one type cannot load; the loadable ones are returned.
/// - TcpListener.Start / AcceptTcpClient: tracked so the port and player connections are closed when a
///   run ends (on a desktop the process exit does that).
/// </summary>
public static class TerrariaCompat
{
    /// <summary>Thrown inside a server thread to end it (what Thread.Abort did on .NET Framework).</summary>
    public sealed class ServerThreadStop : Exception
    {
        public ServerThreadStop() : base("Server thread stopped by PocketHost") { }
    }

    /// <summary>Thrown by the patched Environment.Exit; caught by the bootstrap around the server's Main.</summary>
    public sealed class ServerExit : Exception
    {
        public int Code { get; }
        public ServerExit(int code) : base($"Environment.Exit({code})") { Code = code; }
    }

    private static readonly ConditionalWeakTable<Thread, object> Aborted = new();
    private static readonly object Marker = new();
    private static readonly List<Thread> SessionThreads = new();
    private static readonly List<System.Net.Sockets.TcpListener> SessionListeners = new();
    private static readonly List<System.Net.Sockets.TcpClient> SessionClients = new();
    private static int _generation;
    private static TextReader _input = TextReader.Null;
    private static TextWriter _log = TextWriter.Null;

    [ThreadStatic] private static int _threadGeneration;
    [ThreadStatic] private static bool _isServerThread;

    /// <summary>The generation of the current server run; bumped by <see cref="EndSession"/>.</summary>
    public static int Generation => Volatile.Read(ref _generation);

    /// <summary>Starts a server run: its console input and the writer for the bootstrap's own lines.</summary>
    public static void BeginSession(TextReader input, TextWriter log)
    {
        _input = input;
        _log = log;
        _threadGeneration = Generation;
    }

    /// <summary>
    /// Ends the current run: every thread the server created is told to stop (at its next Sleep or
    /// ReadLine), the way Thread.Abort would have. Waits up to [waitMs] for them and reports any left.
    /// </summary>
    public static bool EndSession(int waitMs = 3000)
    {
        Interlocked.Increment(ref _generation);
        Thread[] threads;
        lock (SessionThreads)
        {
            threads = SessionThreads.ToArray();
            SessionThreads.Clear();
        }
        foreach (var t in threads) MarkAborted(t);
        CloseSockets();
        var deadline = Environment.TickCount64 + waitMs;
        var left = new List<string>();
        foreach (var t in threads)
        {
            var remaining = (int)Math.Max(0, deadline - Environment.TickCount64);
            if ((t.ThreadState & System.Threading.ThreadState.Unstarted) != 0) continue;
            if (!t.Join(remaining)) left.Add(t.Name ?? $"#{t.ManagedThreadId}");
        }
        if (left.Count > 0)
        {
            _log.WriteLine($"[bootstrap] {left.Count} server thread(s) still running after stop (background, will end at their next wait): {string.Join(", ", left)}");
        }
        else if (threads.Length > 0)
        {
            _log.WriteLine($"[bootstrap] All {threads.Length} server thread(s) ended");
        }
        return left.Count == 0;
    }

    private static void MarkAborted(Thread t)
    {
        lock (Aborted)
        {
            Aborted.AddOrUpdate(t, Marker);
        }
    }

    private static bool IsAborted(Thread t)
    {
        lock (Aborted)
        {
            return Aborted.TryGetValue(t, out _);
        }
    }

    private static void ThrowIfStopped()
    {
        if (!_isServerThread) return;
        if (_threadGeneration != Generation || IsAborted(Thread.CurrentThread)) throw new ServerThreadStop();
    }

    // ---- System.Console ------------------------------------------------------------------------

    public static void Console_set_Title(string value)
    {
        // Terraria shows the world name here; the app has its own title.
    }

    public static string Console_get_Title() => "Terraria Server";

    public static void Console_Clear()
    {
    }

    public static ConsoleKeyInfo Console_ReadKey() => new('\r', ConsoleKey.Enter, false, false, false);

    public static ConsoleKeyInfo Console_ReadKey(bool intercept) => Console_ReadKey();

    public static void Console_set_InputEncoding(System.Text.Encoding value)
    {
    }

    public static void Console_set_OutputEncoding(System.Text.Encoding value)
    {
    }

    public static void Console_set_ForegroundColor(ConsoleColor value)
    {
    }

    public static void Console_set_BackgroundColor(ConsoleColor value)
    {
    }

    public static void Console_ResetColor()
    {
    }

    /// <summary>
    /// The server's console input. Returns the next command line. For a thread the server created,
    /// end of input or the end of its run stops the thread (ServerThreadStop, swallowed by the thread
    /// wrapper) instead of returning null, which Main.ReadLineInput would retry in a tight loop forever.
    /// </summary>
    public static string? Console_ReadLine()
    {
        ThrowIfStopped();
        string? line;
        try
        {
            line = _input.ReadLine();
        }
        catch (ObjectDisposedException)
        {
            line = null;
        }
        catch (IOException)
        {
            line = null;
        }
        if (line == null && _isServerThread) throw new ServerThreadStop();
        ThrowIfStopped();
        return line;
    }

    // ---- System.Threading.Thread ---------------------------------------------------------------

    public static Thread Thread_New(ThreadStart start) => Track(new Thread(Wrap(start)));

    public static Thread Thread_New(ThreadStart start, int maxStackSize) => Track(new Thread(Wrap(start), maxStackSize));

    public static Thread Thread_New(ParameterizedThreadStart start) => Track(new Thread(Wrap(start)));

    public static Thread Thread_New(ParameterizedThreadStart start, int maxStackSize) => Track(new Thread(Wrap(start), maxStackSize));

    /// <summary>Thread.Abort: the thread ends at its next Thread.Sleep or console read.</summary>
    public static void Thread_Abort(Thread thread)
    {
        if (thread == null) throw new NullReferenceException();
        MarkAborted(thread);
        thread.IsBackground = true;
        _log.WriteLine($"[bootstrap] Stopping server thread '{thread.Name ?? "#" + thread.ManagedThreadId}' (Thread.Abort replacement)");
    }

    public static void Thread_Abort(Thread thread, object stateInfo) => Thread_Abort(thread);

    public static void Thread_Sleep(int millisecondsTimeout)
    {
        ThrowIfStopped();
        Thread.Sleep(millisecondsTimeout);
        ThrowIfStopped();
    }

    public static void Thread_Sleep(TimeSpan timeout)
    {
        ThrowIfStopped();
        Thread.Sleep(timeout);
        ThrowIfStopped();
    }

    private static Thread Track(Thread t)
    {
        // Server threads must never keep the app alive or outlive a stop; Terraria's own
        // foreground threads (LAN broadcast) would otherwise linger.
        t.IsBackground = true;
        lock (SessionThreads) SessionThreads.Add(t);
        return t;
    }

    private static ThreadStart Wrap(ThreadStart start)
    {
        var generation = Generation;
        return () => RunServerThread(generation, () => start());
    }

    private static ParameterizedThreadStart Wrap(ParameterizedThreadStart start)
    {
        var generation = Generation;
        return state => RunServerThread(generation, () => start(state));
    }

    private static void RunServerThread(int generation, Action body)
    {
        _isServerThread = true;
        _threadGeneration = generation;
        try
        {
            body();
        }
        catch (ServerThreadStop)
        {
            // The managed equivalent of a finished Thread.Abort.
        }
        catch (ServerExit e)
        {
            _log.WriteLine($"[bootstrap] Server thread '{Thread.CurrentThread.Name}' called Environment.Exit({e.Code}); ending the thread");
        }
        catch (Exception e)
        {
            // On .NET an unhandled exception on any thread ends the process: here, the whole app.
            _log.WriteLine($"[bootstrap] Unhandled exception on server thread '{Thread.CurrentThread.Name ?? "#" + Thread.CurrentThread.ManagedThreadId}' (the app keeps running):");
            Program.WriteExceptionChain(e);
        }
    }

    /// <summary>ThreadPool work: an exception escaping a work item would end the app; it is logged instead.</summary>
    public static bool ThreadPool_QueueUserWorkItem(WaitCallback callBack) =>
        ThreadPool.QueueUserWorkItem(GuardWork(callBack));

    public static bool ThreadPool_QueueUserWorkItem(WaitCallback callBack, object? state) =>
        ThreadPool.QueueUserWorkItem(GuardWork(callBack), state);

    private static WaitCallback GuardWork(WaitCallback callBack) => state =>
    {
        try
        {
            callBack(state);
        }
        catch (Exception e)
        {
            _log.WriteLine("[bootstrap] Unhandled exception in server background work (the app keeps running):");
            Program.WriteExceptionChain(e);
        }
    };

    // ---- System.Net.Sockets (the server's port must be free for the next start) ---------------

    /// <summary>
    /// TcpListener.Start. On a desktop the process exit closes the listening socket; here the app keeps
    /// running, and Terraria's listen thread only stops after its next accepted connection, so the port
    /// would stay taken and the next start could not listen. Listeners are closed at the end of a run.
    /// </summary>
    public static void TcpListener_Start(System.Net.Sockets.TcpListener listener)
    {
        if (listener == null) throw new NullReferenceException();
        try
        {
            listener.Server.SetSocketOption(System.Net.Sockets.SocketOptionLevel.Socket, System.Net.Sockets.SocketOptionName.ReuseAddress, true);
        }
        catch (Exception)
        {
            // Best effort: lets a restart bind while old connections are in TIME_WAIT.
        }
        listener.Start();
        lock (SessionListeners) SessionListeners.Add(listener);
    }

    public static System.Net.Sockets.TcpClient TcpListener_AcceptTcpClient(System.Net.Sockets.TcpListener listener)
    {
        ThrowIfStopped();
        System.Net.Sockets.TcpClient client;
        try
        {
            client = listener.AcceptTcpClient();
        }
        catch (Exception) when (_isServerThread && _threadGeneration != Generation)
        {
            throw new ServerThreadStop();
        }
        lock (SessionClients) SessionClients.Add(client);
        return client;
    }

    private static void CloseSockets()
    {
        System.Net.Sockets.TcpListener[] listeners;
        System.Net.Sockets.TcpClient[] clients;
        lock (SessionListeners)
        {
            listeners = SessionListeners.ToArray();
            SessionListeners.Clear();
        }
        lock (SessionClients)
        {
            clients = SessionClients.ToArray();
            SessionClients.Clear();
        }
        foreach (var l in listeners)
        {
            try { l.Stop(); } catch (Exception) { }
        }
        var open = 0;
        foreach (var c in clients)
        {
            try
            {
                if (c.Client is { Connected: true }) open++;
                c.Close();
            }
            catch (Exception) { }
        }
        if (listeners.Length > 0) _log.WriteLine($"[bootstrap] Closed the server's listening socket{(open > 0 ? $" and {open} player connection(s)" : "")}");
    }

    // ---- System.Reflection ----------------------------------------------------------------------

    /// <summary>
    /// Assembly.GetTypes, minus the types that cannot load here (TerrariaServer has a settings class
    /// deriving from .NET Framework's System.Configuration.ApplicationSettingsBase). Mono throws for the
    /// whole assembly when one type fails.
    /// </summary>
    public static Type[] Assembly_GetTypes(System.Reflection.Assembly assembly)
    {
        try
        {
            return assembly.GetTypes();
        }
        catch (System.Reflection.ReflectionTypeLoadException e)
        {
            return Array.FindAll(e.Types, t => t != null)!;
        }
        catch (TypeLoadException)
        {
            return LoadableTypes(assembly).ToArray();
        }
    }

    /// <summary>An assembly's types one by one, skipping any that cannot load.</summary>
    internal static List<Type> LoadableTypes(System.Reflection.Assembly assembly)
    {
        var types = new List<Type>();
        var module = assembly.ManifestModule;
        for (var row = 1; row < 200_000; row++)
        {
            try
            {
                types.Add(module.ResolveType(0x02000000 | row));
            }
            catch (ArgumentException)
            {
                break; // past the last type definition
            }
            catch (Exception)
            {
                // This type cannot load.
            }
        }
        return types;
    }

    // ---- System.Environment / Process ----------------------------------------------------------

    /// <summary>Environment.Exit: ends this server run, not the app.</summary>
    public static void Environment_Exit(int exitCode)
    {
        _log.WriteLine($"[bootstrap] The server called Environment.Exit({exitCode}); ending the server run (the app keeps running)");
        throw new ServerExit(exitCode);
    }

    public static void Process_set_PriorityClass(Process process, ProcessPriorityClass value)
    {
        _log.WriteLine($"[bootstrap] Process priority {value} ignored on iOS");
    }

    // ---- System.Windows.Forms.MessageBox (no Windows Forms on iOS) -----------------------------

    public static int MessageBox_Show(string text)
    {
        WriteBox(text, null);
        return 1; // DialogResult.OK
    }

    public static int MessageBox_Show(string text, string caption)
    {
        WriteBox(text, caption);
        return 1;
    }

    public static int MessageBox_Show(string text, string caption, int buttons)
    {
        WriteBox(text, caption);
        return 1;
    }

    public static int MessageBox_Show(string text, string caption, int buttons, int icon)
    {
        WriteBox(text, caption);
        return 1;
    }

    private static void WriteBox(string? text, string? caption)
    {
        _log.WriteLine($"[bootstrap] Message box{(caption != null ? " '" + caption + "'" : "")}:");
        foreach (var line in (text ?? "").Split('\n')) _log.WriteLine("[bootstrap]   " + line.TrimEnd('\r'));
    }
}
