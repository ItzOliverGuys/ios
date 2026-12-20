using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Reflection;
using System.Security.Cryptography;
using System.Text;
using Mono.Cecil;
using Mono.Cecil.Cil;

namespace PocketHost.Bootstrap;

/// <summary>
/// Makes the app's own copy of the downloaded TerrariaServer.exe runnable inside an iOS app: call sites
/// of APIs that do not work there are pointed at <see cref="TerrariaCompat"/> (see that class for why
/// each one). The original download is left untouched; the patched copy is written next to it as
/// TerrariaServer.pockethost.exe and reused while the original and this patch version are unchanged.
/// Uses Mono.Cecil (MIT), pure managed code, so it runs in the interpreter.
/// </summary>
public static class TerrariaPatcher
{
    /// <summary>Bump when the rules change, so cached patched copies are rebuilt.</summary>
    private const int PatchVersion = 3;

    private sealed record Rule(string CompatMethod, Type[] Parameters, string? OnlyInMethod = null);

    private static readonly Dictionary<string, Rule> Rules = new()
    {
        ["System.Console::set_Title(System.String)"] = new("Console_set_Title", new[] { typeof(string) }),
        ["System.Console::get_Title()"] = new("Console_get_Title", Type.EmptyTypes),
        ["System.Console::Clear()"] = new("Console_Clear", Type.EmptyTypes),
        ["System.Console::ReadKey()"] = new("Console_ReadKey", Type.EmptyTypes),
        ["System.Console::ReadKey(System.Boolean)"] = new("Console_ReadKey", new[] { typeof(bool) }),
        ["System.Console::set_InputEncoding(System.Text.Encoding)"] = new("Console_set_InputEncoding", new[] { typeof(Encoding) }),
        ["System.Console::set_OutputEncoding(System.Text.Encoding)"] = new("Console_set_OutputEncoding", new[] { typeof(Encoding) }),
        ["System.Console::set_ForegroundColor(System.ConsoleColor)"] = new("Console_set_ForegroundColor", new[] { typeof(ConsoleColor) }),
        ["System.Console::set_BackgroundColor(System.ConsoleColor)"] = new("Console_set_BackgroundColor", new[] { typeof(ConsoleColor) }),
        ["System.Console::ResetColor()"] = new("Console_ResetColor", Type.EmptyTypes),
        ["System.Console::ReadLine()"] = new("Console_ReadLine", Type.EmptyTypes),
        ["System.Threading.Thread::.ctor(System.Threading.ThreadStart)"] = new("Thread_New", new[] { typeof(System.Threading.ThreadStart) }),
        ["System.Threading.Thread::.ctor(System.Threading.ThreadStart,System.Int32)"] = new("Thread_New", new[] { typeof(System.Threading.ThreadStart), typeof(int) }),
        ["System.Threading.Thread::.ctor(System.Threading.ParameterizedThreadStart)"] = new("Thread_New", new[] { typeof(System.Threading.ParameterizedThreadStart) }),
        ["System.Threading.Thread::.ctor(System.Threading.ParameterizedThreadStart,System.Int32)"] = new("Thread_New", new[] { typeof(System.Threading.ParameterizedThreadStart), typeof(int) }),
        ["System.Threading.Thread::Abort()"] = new("Thread_Abort", new[] { typeof(System.Threading.Thread) }),
        ["System.Threading.Thread::Abort(System.Object)"] = new("Thread_Abort", new[] { typeof(System.Threading.Thread), typeof(object) }),
        ["System.Threading.Thread::Sleep(System.Int32)"] = new("Thread_Sleep", new[] { typeof(int) }),
        ["System.Threading.Thread::Sleep(System.TimeSpan)"] = new("Thread_Sleep", new[] { typeof(TimeSpan) }),
        ["System.Threading.ThreadPool::QueueUserWorkItem(System.Threading.WaitCallback)"] = new("ThreadPool_QueueUserWorkItem", new[] { typeof(System.Threading.WaitCallback) }),
        ["System.Threading.ThreadPool::QueueUserWorkItem(System.Threading.WaitCallback,System.Object)"] = new("ThreadPool_QueueUserWorkItem", new[] { typeof(System.Threading.WaitCallback), typeof(object) }),
        ["System.Reflection.Assembly::GetTypes()"] = new("Assembly_GetTypes", new[] { typeof(Assembly) }),
        ["System.Net.Sockets.TcpListener::Start()"] = new("TcpListener_Start", new[] { typeof(System.Net.Sockets.TcpListener) }),
        ["System.Net.Sockets.TcpListener::AcceptTcpClient()"] = new("TcpListener_AcceptTcpClient", new[] { typeof(System.Net.Sockets.TcpListener) }),
        ["System.Environment::Exit(System.Int32)"] = new("Environment_Exit", new[] { typeof(int) }),
        ["System.Diagnostics.Process::set_PriorityClass(System.Diagnostics.ProcessPriorityClass)"] = new("Process_set_PriorityClass", new[] { typeof(System.Diagnostics.Process), typeof(System.Diagnostics.ProcessPriorityClass) }),
        ["System.Windows.Forms.MessageBox::Show(System.String)"] = new("MessageBox_Show", new[] { typeof(string) }),
        ["System.Windows.Forms.MessageBox::Show(System.String,System.String)"] = new("MessageBox_Show", new[] { typeof(string), typeof(string) }),
        ["System.Windows.Forms.MessageBox::Show(System.String,System.String,System.Windows.Forms.MessageBoxButtons)"] = new("MessageBox_Show", new[] { typeof(string), typeof(string), typeof(int) }),
        ["System.Windows.Forms.MessageBox::Show(System.String,System.String,System.Windows.Forms.MessageBoxButtons,System.Windows.Forms.MessageBoxIcon)"] = new("MessageBox_Show", new[] { typeof(string), typeof(string), typeof(int), typeof(int) }),
    };

    /// <summary>
    /// Returns the path of the patched copy of [originalPath], building it if it is missing or stale.
    /// [log] gets one line per kind of rewritten call.
    /// </summary>
    public static string EnsurePatched(string originalPath, TextWriter log)
    {
        var dir = Path.GetDirectoryName(Path.GetFullPath(originalPath)) ?? ".";
        var baseName = Path.GetFileNameWithoutExtension(originalPath);
        var patched = Path.Combine(dir, baseName + ".pockethost.exe");
        var stampPath = Path.Combine(dir, baseName + ".pockethost.stamp");
        var stamp = $"v{PatchVersion} {Sha256(originalPath)} {typeof(TerrariaCompat).Assembly.ManifestModule.ModuleVersionId}";
        if (File.Exists(patched) && File.Exists(stampPath) && File.ReadAllText(stampPath).Trim() == stamp)
        {
            log.WriteLine($"[bootstrap] Using the patched copy {Path.GetFileName(patched)} (patch v{PatchVersion})");
            return patched;
        }
        log.WriteLine($"[bootstrap] Patching {Path.GetFileName(originalPath)} for iOS (patch v{PatchVersion}); this takes a moment the first time");
        var started = Environment.TickCount64;
        var temp = patched + ".tmp";
        var counts = Patch(originalPath, temp);
        File.Move(temp, patched, overwrite: true);
        File.WriteAllText(stampPath, stamp);
        foreach (var (key, n) in counts.OrderBy(k => k.Key)) log.WriteLine($"[bootstrap]   {n} x {key}");
        log.WriteLine($"[bootstrap] Patched {counts.Values.Sum()} call sites in {(Environment.TickCount64 - started) / 1000.0:0.0}s");
        return patched;
    }

    /// <summary>Rewrites [inputPath] into [outputPath]; returns how many call sites each rule changed.</summary>
    public static Dictionary<string, int> Patch(string inputPath, string outputPath)
    {
        var counts = new Dictionary<string, int>();
        var bytes = File.ReadAllBytes(inputPath);
        using var input = new MemoryStream(bytes, writable: false);
        using var resolver = new ServerAssemblyResolver(Path.GetDirectoryName(Path.GetFullPath(inputPath)) ?? ".");
        // Deferred: only the method bodies are read and rewritten; everything else (custom attributes
        // whose enums live in ReLogic, resources) is written back as it was.
        var readerParameters = new ReaderParameters(ReadingMode.Deferred) { ReadSymbols = false, AssemblyResolver = resolver };
        using var assembly = AssemblyDefinition.ReadAssembly(input, readerParameters);
        resolver.Server = assembly;
        var module = assembly.MainModule;
        var imported = new Dictionary<string, MethodReference>();
        var verbose = Environment.GetEnvironmentVariable("TPH_PATCH_VERBOSE") == "1";

        foreach (var type in AllTypes(module.Types))
        {
            foreach (var method in type.Methods)
            {
                if (!method.HasBody) continue;
                var methodKey = type.FullName + "::" + method.Name;
                foreach (var instruction in method.Body.Instructions)
                {
                    if (instruction.OpCode != OpCodes.Call && instruction.OpCode != OpCodes.Callvirt && instruction.OpCode != OpCodes.Newobj) continue;
                    if (instruction.Operand is not MethodReference target) continue;
                    var key = Key(target);
                    if (verbose && Rules.ContainsKey(key)) Console.Error.WriteLine($"[patch] {methodKey}: {instruction.OpCode} {key}");
                    if (!Rules.TryGetValue(key, out var rule)) continue;
                    if (rule.OnlyInMethod != null && rule.OnlyInMethod != methodKey) continue;
                    // A constructor is only replaced where it is used to create an object (newobj).
                    if (target.Name == ".ctor" && instruction.OpCode != OpCodes.Newobj) continue;
                    if (!imported.TryGetValue(key, out var replacement))
                    {
                        var info = typeof(TerrariaCompat).GetMethod(rule.CompatMethod, BindingFlags.Public | BindingFlags.Static, rule.Parameters)
                            ?? throw new MissingMethodException(nameof(TerrariaCompat), rule.CompatMethod);
                        replacement = module.ImportReference(info);
                        imported[key] = replacement;
                    }
                    instruction.OpCode = OpCodes.Call;
                    instruction.Operand = replacement;
                    counts[key] = counts.GetValueOrDefault(key) + 1;
                }
            }
        }
        SkipJitWarmUp(module, counts);
        assembly.Write(outputPath);
        return counts;
    }

    /// <summary>
    /// Finds what Cecil may ask for: the server's folder, the bundled base class library, and the
    /// libraries TerrariaServer.exe embeds as resources (ReLogic, Newtonsoft.Json, ...).
    /// </summary>
    private sealed class ServerAssemblyResolver : DefaultAssemblyResolver
    {
        private readonly Dictionary<string, AssemblyDefinition> _embedded = new(StringComparer.OrdinalIgnoreCase);
        public AssemblyDefinition? Server { get; set; }

        public ServerAssemblyResolver(string serverDir)
        {
            AddSearchDirectory(serverDir);
            var bcl = Path.GetDirectoryName(typeof(object).Assembly.Location);
            if (!string.IsNullOrEmpty(bcl)) AddSearchDirectory(bcl);
            var own = Path.GetDirectoryName(typeof(TerrariaPatcher).Assembly.Location);
            if (!string.IsNullOrEmpty(own)) AddSearchDirectory(own);
        }

        public override AssemblyDefinition Resolve(AssemblyNameReference name)
        {
            try
            {
                return base.Resolve(name);
            }
            catch (AssemblyResolutionException)
            {
                if (_embedded.TryGetValue(name.Name, out var cached)) return cached;
                var resource = Server?.MainModule.Resources.OfType<EmbeddedResource>()
                    .FirstOrDefault(r => r.Name.EndsWith("." + name.Name + ".dll", StringComparison.OrdinalIgnoreCase));
                if (resource == null) throw;
                var definition = AssemblyDefinition.ReadAssembly(new MemoryStream(resource.GetResourceData()), new ReaderParameters { AssemblyResolver = this });
                _embedded[name.Name] = definition;
                return definition;
            }
        }

        protected override void Dispose(bool disposing)
        {
            foreach (var a in _embedded.Values) a.Dispose();
            _embedded.Clear();
            base.Dispose(disposing);
        }
    }

    /// <summary>
    /// Program.ForceLoadThread walks every method and type of the server to warm up a JIT (and runs every
    /// static constructor, the desktop game's included). There is no JIT here: in the interpreter it only
    /// costs time and trips over client-only types. Its body becomes "LoadedEverything = true; return".
    /// </summary>
    private static void SkipJitWarmUp(ModuleDefinition module, Dictionary<string, int> counts)
    {
        var program = module.GetType("Terraria.Program");
        var method = program?.Methods.FirstOrDefault(m => m.Name == "ForceLoadThread" && m.HasBody);
        if (program == null || method == null) return;
        var loaded = program.Fields.FirstOrDefault(f => f.Name == "LoadedEverything" && f.IsStatic && f.FieldType.MetadataType == MetadataType.Boolean);
        var body = method.Body;
        body.Instructions.Clear();
        body.ExceptionHandlers.Clear();
        body.Variables.Clear();
        var il = body.GetILProcessor();
        if (loaded != null)
        {
            il.Emit(OpCodes.Ldc_I4_1);
            il.Emit(OpCodes.Stsfld, loaded);
        }
        il.Emit(OpCodes.Ret);
        counts["Terraria.Program::ForceLoadThread (JIT warm-up skipped)"] = 1;
    }

    private static string Key(MethodReference m) =>
        m.DeclaringType.FullName + "::" + m.Name + "(" + string.Join(",", m.Parameters.Select(p => p.ParameterType.FullName)) + ")";

    private static IEnumerable<TypeDefinition> AllTypes(IEnumerable<TypeDefinition> types)
    {
        foreach (var t in types)
        {
            yield return t;
            foreach (var nested in AllTypes(t.NestedTypes)) yield return nested;
        }
    }

    private static string Sha256(string path)
    {
        using var stream = File.OpenRead(path);
        return Convert.ToHexString(SHA256.HashData(stream));
    }
}
