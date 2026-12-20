using System;
using System.IO;
using System.Reflection;
using System.Runtime.CompilerServices;
using System.Runtime.InteropServices;
using System.Text;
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
        Console.SetOut(writer);
        Console.SetError(writer);
        Console.SetIn(TextReader.Synchronized(new StreamReader(inStream, utf8)));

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
            Console.Out.WriteLine($"[bootstrap] {e.GetType().FullName}: {e.Message}");
            Console.Out.WriteLine(e.StackTrace ?? "");
            return 70;
        }
    }

    private static int SelfTest()
    {
        Console.WriteLine("PocketHost self-test: managed code is running");
        Console.WriteLine($"Runtime: {RuntimeInformation.FrameworkDescription} on {RuntimeInformation.OSDescription} ({RuntimeInformation.ProcessArchitecture})");
        Console.WriteLine($"RuntimeFeature.IsDynamicCodeSupported={RuntimeFeature.IsDynamicCodeSupported} IsDynamicCodeCompiled={RuntimeFeature.IsDynamicCodeCompiled}");
        Console.WriteLine($"fib(24)={Fib(24)}");
        var line = Console.ReadLine();
        Console.WriteLine($"stdin echo: {line}");
        Console.WriteLine("PocketHost self-test OK");
        return 0;
    }

    private static int Fib(int n) => n < 2 ? n : Fib(n - 1) + Fib(n - 2);

    private static int Run(string exePath, string[] serverArgs)
    {
        var fullPath = Path.GetFullPath(exePath);
        var dir = Path.GetDirectoryName(fullPath) ?? ".";
        AppDomain.CurrentDomain.AssemblyResolve += (_, e) =>
        {
            var name = new AssemblyName(e.Name).Name;
            if (string.IsNullOrEmpty(name)) return null;
            foreach (var ext in new[] { ".dll", ".exe" })
            {
                var candidate = Path.Combine(dir, name + ext);
                if (File.Exists(candidate)) return Assembly.LoadFrom(candidate);
            }
            return null;
        };
        Directory.SetCurrentDirectory(dir);

        var assembly = Assembly.LoadFrom(fullPath);
        var entry = assembly.EntryPoint ?? throw new InvalidOperationException($"{Path.GetFileName(fullPath)} has no entry point");
        Console.WriteLine($"[bootstrap] Running {assembly.GetName().Name} {assembly.GetName().Version} on {RuntimeInformation.FrameworkDescription}");
        try
        {
            var result = entry.Invoke(null, entry.GetParameters().Length == 0 ? null : new object[] { serverArgs });
            return result is int code ? code : 0;
        }
        catch (TargetInvocationException e) when (e.InnerException != null)
        {
            Console.WriteLine($"[bootstrap] The server stopped with {e.InnerException.GetType().FullName}: {e.InnerException.Message}");
            Console.WriteLine(e.InnerException.StackTrace ?? "");
            return 1;
        }
    }
}
