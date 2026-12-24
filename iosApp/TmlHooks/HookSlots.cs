using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Reflection;
using System.Runtime.ExceptionServices;
using System.Threading;

namespace PocketHost.TmlHooks;

/// <summary>
/// Put on a method TmlPatcher made hookable. <see cref="Index"/> names its companions in the same type:
/// static field <c>__tph_slot{Index}</c> (null while nothing hooks it), the original body
/// <c>{Name}__tph_orig{Index}</c> and the trampoline <c>{Name}__tph_next{Index}</c> that lets a hook call "orig".
/// </summary>
[AttributeUsage(AttributeTargets.Method, Inherited = false)]
public sealed class HookSlotAttribute : Attribute
{
    public HookSlotAttribute(int index) => Index = index;
    public int Index { get; }
}

/// <summary>
/// The hooks on one method. The patched method reads its static slot field; when it is not null the
/// call goes through <see cref="Invoke"/>, which runs the newest hook first, each one getting an
/// "orig" delegate for the next, down to the original body. All of it is reflection and ordinary
/// delegates, so it works under Mono's interpreter with no generated code.
/// </summary>
public sealed class HookSlot
{
    private readonly MethodInfo _orig;
    private readonly MethodInfo _next;
    private readonly FieldInfo _field;
    private readonly bool _static;
    internal readonly object Gate = new();
    internal Delegate[] Hooks = Array.Empty<Delegate>();

    internal HookSlot(MethodBase target, MethodInfo orig, MethodInfo next, FieldInfo field)
    {
        Target = target;
        _orig = orig;
        _next = next;
        _field = field;
        _static = orig.IsStatic;
    }

    public MethodBase Target { get; }

    /// <summary>Called by the patched method. [args] holds `this` first for an instance method, then the parameters; by-ref values are written back into it.</summary>
    public object? Invoke(object?[] args)
    {
        var hooks = Volatile.Read(ref Hooks);
        return InvokeLevel(hooks, hooks.Length, args);
    }

    internal object? InvokeLevel(Delegate[] hooks, int level, object?[] args)
    {
        try
        {
            if (level == 0)
            {
                if (_static) return _orig.Invoke(null, args);
                var rest = new object?[args.Length - 1];
                Array.Copy(args, 1, rest, 0, rest.Length);
                var result = _orig.Invoke(args[0], rest);
                Array.Copy(rest, 0, args, 1, rest.Length);
                return result;
            }
            var hook = hooks[level - 1];
            var origType = hook.GetType().GetMethod("Invoke")!.GetParameters()[0].ParameterType;
            var orig = Delegate.CreateDelegate(origType, new HookLevel(this, hooks, level - 1), _next);
            var hookArgs = new object?[args.Length + 1];
            hookArgs[0] = orig;
            Array.Copy(args, 0, hookArgs, 1, args.Length);
            var value = hook.DynamicInvoke(hookArgs);
            Array.Copy(hookArgs, 1, args, 0, args.Length);
            return value;
        }
        catch (TargetInvocationException e) when (e.InnerException != null)
        {
            ExceptionDispatchInfo.Capture(e.InnerException).Throw();
            throw;
        }
    }

    internal void Publish() => _field.SetValue(null, Hooks.Length == 0 ? null : this);
}

/// <summary>One step down a hook chain; the trampoline generated for each method closes over it.</summary>
public sealed class HookLevel
{
    private readonly HookSlot _slot;
    private readonly Delegate[] _hooks;
    private readonly int _level;

    internal HookLevel(HookSlot slot, Delegate[] hooks, int level)
    {
        _slot = slot;
        _hooks = hooks;
        _level = level;
    }

    public object? Invoke(object?[] args) => _slot.InvokeLevel(_hooks, _level, args);
}

/// <summary>
/// What the patched tModLoader, TerrariaHooks (On_/IL_ events) and MonoMod.RuntimeDetour call instead of
/// creating native detours.
/// </summary>
public static class HookSlots
{
    private static readonly Dictionary<IntPtr, HookSlot> Slots = new();
    private static readonly HashSet<string> Warned = new();

    /// <summary>Where warnings go (the app's console). Set by the bootstrap.</summary>
    public static TextWriter Log { get; set; } = TextWriter.Null;

    public static int ActiveHookCount
    {
        get { lock (Slots) return Slots.Values.Sum(s => s.Hooks.Length); }
    }

    public static string Unsupported(string what) =>
        $"{what} needs runtime code generation (native detours), which iOS does not allow without JIT. " +
        "tModLoader on iOS supports On_ / MonoModHooks.Add hooks on tModLoader methods; mods that need IL edits or native detours are disabled.";

    /// <summary>On_X.Y += hook and MonoModHooks.Add(method, hook).</summary>
    public static void Add(MethodBase method, Delegate hook)
    {
        if (method == null) throw new ArgumentNullException(nameof(method));
        if (hook == null) throw new ArgumentNullException(nameof(hook));
        var slot = SlotFor(method) ?? throw new PlatformNotSupportedException(Unsupported($"Hooking {Describe(method)}"));
        lock (slot.Gate)
        {
            if (slot.Hooks.Contains(hook)) throw new ArgumentException("Delegate has already been applied to this method as a hook!");
            slot.Hooks = slot.Hooks.Append(hook).ToArray();
            slot.Publish();
        }
    }

    /// <summary>On_X.Y -= hook.</summary>
    public static void Remove(MethodBase method, Delegate hook)
    {
        if (method == null || hook == null) return;
        var slot = SlotFor(method);
        if (slot == null) return;
        lock (slot.Gate)
        {
            var list = slot.Hooks.ToList();
            var at = list.LastIndexOf(hook);
            if (at < 0) return;
            list.RemoveAt(at);
            slot.Hooks = list.ToArray();
            slot.Publish();
        }
    }

    /// <summary>IL_X.Y += manipulator and MonoModHooks.Modify: IL edits cannot be applied without JIT; warn and skip.</summary>
    public static void Modify(MethodBase method, Delegate manipulator)
    {
        var owner = manipulator?.Method?.DeclaringType?.Assembly.GetName().Name ?? "unknown";
        var target = method == null ? "?" : Describe(method);
        lock (Warned)
        {
            if (!Warned.Add(owner + "|" + target)) return;
        }
        Log.WriteLine($"[tml-ios] Warning: {owner} asked for an IL edit of {target}; skipped (IL edits need JIT, not available on iOS). The mod may behave differently.");
    }

    public static void Unmodify(MethodBase method, Delegate manipulator) { }

    /// <summary>Removes every hook whose method lives in one of [assemblies] (a mod being unloaded).</summary>
    public static void RemoveOwnedBy(IEnumerable<Assembly> assemblies)
    {
        var set = new HashSet<Assembly>(assemblies);
        if (set.Count == 0) return;
        HookSlot[] all;
        lock (Slots) all = Slots.Values.ToArray();
        foreach (var slot in all)
        {
            lock (slot.Gate)
            {
                var kept = slot.Hooks.Where(h => !set.Contains(h.Method.Module.Assembly)).ToArray();
                if (kept.Length == slot.Hooks.Length) continue;
                slot.Hooks = kept;
                slot.Publish();
            }
        }
    }

    /// <summary>MonoModHooks.Clear / HookEndpointManager.Clear.</summary>
    public static void Clear()
    {
        HookSlot[] all;
        lock (Slots) all = Slots.Values.ToArray();
        foreach (var slot in all)
        {
            lock (slot.Gate)
            {
                slot.Hooks = Array.Empty<Delegate>();
                slot.Publish();
            }
        }
    }

    /// <summary>Replaces `new Hook(...)` / `new ILHook(...)` that tModLoader makes for itself (logging, assembly redirects): logged and skipped.</summary>
    public static object? SkipInternalDetour(string where)
    {
        Log.WriteLine($"[tml-ios] Skipped tModLoader's own runtime detour in {where} (not possible without JIT)");
        return null;
    }

    /// <summary>tModLoader's calls to Environment.Exit: ending the process would close the whole app, so the run ends instead.</summary>
    public static void Exit(int exitCode) => throw new TmlServerExit(exitCode);

    /// <summary>
    /// tModLoader picks per-OS paths (Libraries/Native/&lt;OS&gt;, Steamworks) and throws "Unknown OS." for
    /// anything but Windows, Linux and macOS. On iOS it is told it runs on macOS, the nearest desktop OS
    /// (the launcher already loads the osx builds of per-OS managed libraries).
    /// </summary>
    public static bool IsOSPlatform(System.Runtime.InteropServices.OSPlatform platform) =>
        System.Runtime.InteropServices.RuntimeInformation.IsOSPlatform(platform) ||
        (platform == System.Runtime.InteropServices.OSPlatform.OSX && (OperatingSystem.IsIOS() || OperatingSystem.IsMacCatalyst()));

    /// <summary>See <see cref="IsOSPlatform"/>: true on macOS and on iOS.</summary>
    public static bool IsMacOS() => OperatingSystem.IsMacOS() || OperatingSystem.IsIOS() || OperatingSystem.IsMacCatalyst();

    public static string Describe(MethodBase m) => $"{m.DeclaringType?.FullName}.{m.Name}";

    private static HookSlot? SlotFor(MethodBase method)
    {
        lock (Slots)
        {
            var key = method.MethodHandle.Value;
            if (Slots.TryGetValue(key, out var known)) return known;
            var attr = method.GetCustomAttribute<HookSlotAttribute>();
            var type = method.DeclaringType;
            if (attr == null || type == null) return null;
            const BindingFlags all = BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Static | BindingFlags.Instance | BindingFlags.DeclaredOnly;
            var field = type.GetField("__tph_slot" + attr.Index, all);
            var orig = type.GetMethod(method.Name + "__tph_orig" + attr.Index, all);
            var next = type.GetMethod(method.Name + "__tph_next" + attr.Index, all);
            if (field == null || orig == null || next == null) return null;
            var slot = new HookSlot(method, orig, next, field);
            Slots[key] = slot;
            return slot;
        }
    }
}

/// <summary>Thrown instead of Environment.Exit inside tModLoader; the launcher turns it into the run's exit code.</summary>
public sealed class TmlServerExit : Exception
{
    public TmlServerExit(int code) : base($"tModLoader exited with code {code}") => Code = code;
    public int Code { get; }
}

/// <summary>
/// Mono's interpreter gives each thread a fixed 1 MB stack for interpreted frames, about a thousand
/// calls of Terraria's recursive flood fills (WorldGen.nextCount recurses up to ~3500 deep), whatever
/// the native thread stack. TmlPatcher guards directly recursive methods: when
/// RuntimeHelpers.TryEnsureSufficientExecutionStack says the interpreter stack is nearly full, the call
/// continues on a fresh thread (a fresh interpreter stack) and the caller waits for it.
/// </summary>
public static class StackSpill
{
    private const int ThreadStackBytes = 64 * 1024 * 1024;
    private static int _spills;

    public static int Count => Volatile.Read(ref _spills);

    /// <summary>[args] holds `this` first for an instance method; by-ref values are written back into it.</summary>
    public static object? Run(MethodBase method, object?[] args)
    {
        Interlocked.Increment(ref _spills);
        object? result = null;
        Exception? failure = null;
        var thread = new Thread(() =>
        {
            try
            {
                if (method.IsStatic)
                {
                    result = method.Invoke(null, args);
                }
                else
                {
                    var rest = new object?[args.Length - 1];
                    Array.Copy(args, 1, rest, 0, rest.Length);
                    result = method.Invoke(args[0], rest);
                    Array.Copy(rest, 0, args, 1, rest.Length);
                }
            }
            catch (TargetInvocationException e) when (e.InnerException != null)
            {
                failure = e.InnerException;
            }
            catch (Exception e)
            {
                failure = e;
            }
        }, ThreadStackBytes) { IsBackground = true, Name = "deep recursion" };
        thread.Start();
        thread.Join();
        if (failure != null) ExceptionDispatchInfo.Capture(failure).Throw();
        return result;
    }
}
