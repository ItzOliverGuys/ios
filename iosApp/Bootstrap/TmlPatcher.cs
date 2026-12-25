using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Security.Cryptography;
using Mono.Cecil;
using Mono.Cecil.Cil;
using Mono.Cecil.Rocks;

namespace PocketHost.Bootstrap;

/// <summary>
/// Makes the user's own copy of tModLoader runnable without JIT (iOS). Our own implementation.
///
/// tModLoader and its mods hook game methods through MonoMod, which patches machine code at run
/// time. iOS forbids that, so before the first run this rewrites tModLoader.dll, TerrariaHooks.dll and
/// MonoMod.RuntimeDetour.dll (with Mono.Cecil) and caches the result by the sha256 of the originals:
///  - every method an On_ hook event targets gets a managed hook slot (PocketHost.TmlHooks): the
///    original body is kept as <c>{Name}__tph_orig{N}</c>, and the method itself is a copy of that body
///    behind a one-field check that, when mods added hooks, runs them as a delegate chain instead;
///  - On_ events and MonoModHooks.Add go to those slots; IL_ events, MonoModHooks.Modify and ILHook
///    log a warning and do nothing; any other MonoMod detour constructor throws
///    PlatformNotSupportedException, which tModLoader reports as that one mod failing to load;
///  - tModLoader's own detours (LoggingHooks, assembly-name redirects) and client-only SDL/FNA setup
///    are skipped; Environment.Exit ends the server run, not the app;
///  - directly recursive methods continue on a fresh thread when Mono's fixed-size interpreter stack
///    runs low (world generation recurses thousands of calls deep).
/// The originals are never changed; the patched files live in the app's cache.
/// </summary>
public static class TmlPatcher
{
    /// <summary>Bump when the rewrite changes so cached copies are rebuilt.</summary>
    public const int Version = 12;

    private static readonly string[] DetourTypes =
    {
        "MonoMod.RuntimeDetour.Hook", "MonoMod.RuntimeDetour.ILHook", "MonoMod.RuntimeDetour.Detour",
        "MonoMod.RuntimeDetour.NativeHook", "MonoMod.RuntimeDetour.NativeDetour",
    };

    /// <summary>Parameterless void methods replaced by an empty body (client/desktop-only setup).</summary>
    private static readonly (string Type, string Method)[] ServerNoOps =
    {
        ("Terraria.ModLoader.Engine.FNAFixes", "Init"),
        ("Terraria.ModLoader.Engine.FileAssociationSupport", "UpdateFileAssociation"),
        ("Terraria.ModLoader.Engine.FolderShortcutSupport", "UpdateFolderShortcuts"),
    };

    public sealed class Result
    {
        public string Directory = "";
        public Dictionary<string, string> Files = new(StringComparer.OrdinalIgnoreCase);
        public int HookSlots;
        public bool FromCache;
    }

    /// <summary>Finds a library under tModLoader's Libraries folder by file name (newest lib/ build).</summary>
    public static string? FindLibrary(string installDir, string fileName)
    {
        var libs = Path.Combine(installDir, "Libraries");
        if (!System.IO.Directory.Exists(libs)) return null;
        return System.IO.Directory.EnumerateFiles(libs, fileName, SearchOption.AllDirectories)
            .Where(p => !p.Contains(Path.DirectorySeparatorChar + "Native" + Path.DirectorySeparatorChar))
            .Where(p => !p.Contains(Path.DirectorySeparatorChar + "runtimes" + Path.DirectorySeparatorChar))
            .OrderByDescending(p => p.Contains("net8.0") ? 2 : p.Contains("netstandard2.1") ? 1 : 0)
            .ThenByDescending(p => p, StringComparer.Ordinal)
            .FirstOrDefault();
    }

    public static Result EnsurePatched(string installDir, string cacheRoot, string hooksAssemblyPath, TextWriter log)
    {
        var tml = Path.Combine(installDir, "tModLoader.dll");
        if (!File.Exists(tml)) throw new FileNotFoundException("tModLoader.dll not found", tml);
        var hooks = FindLibrary(installDir, "TerrariaHooks.dll") ?? throw new FileNotFoundException("TerrariaHooks.dll not found under Libraries", "TerrariaHooks.dll");
        var detour = FindLibrary(installDir, "MonoMod.RuntimeDetour.dll") ?? throw new FileNotFoundException("MonoMod.RuntimeDetour.dll not found under Libraries", "MonoMod.RuntimeDetour.dll");

        string key;
        using (var sha = SHA256.Create())
        {
            foreach (var f in new[] { tml, hooks, detour })
            {
                var bytes = File.ReadAllBytes(f);
                sha.TransformBlock(bytes, 0, bytes.Length, null, 0);
            }
            var v = BitConverter.GetBytes(Version);
            sha.TransformFinalBlock(v, 0, v.Length);
            key = Convert.ToHexString(sha.Hash!).Substring(0, 24).ToLowerInvariant();
        }
        var dir = Path.Combine(cacheRoot, "tml-patched", key);
        var result = new Result { Directory = dir };
        foreach (var name in new[] { "tModLoader.dll", "TerrariaHooks.dll", "MonoMod.RuntimeDetour.dll" })
            result.Files[Path.GetFileNameWithoutExtension(name)] = Path.Combine(dir, name);
        var marker = Path.Combine(dir, "ok");
        if (File.Exists(marker))
        {
            result.FromCache = true;
            int.TryParse(File.ReadAllText(marker).Trim(), out result.HookSlots);
            log.WriteLine($"[tml-ios] Using the JIT-less copy of tModLoader from the cache ({result.HookSlots} hook slots, {key})");
            return result;
        }

        log.WriteLine("[tml-ios] Preparing tModLoader for iOS (first launch of this version; this takes a few minutes in interpreter mode)...");
        var started = DateTime.UtcNow;
        var tmp = dir + ".tmp";
        if (System.IO.Directory.Exists(tmp)) System.IO.Directory.Delete(tmp, true);
        System.IO.Directory.CreateDirectory(tmp);

        var resolver = new PinnedResolver();
        resolver.AddSearchDirectory(installDir);
        resolver.AddSearchDirectory(Path.GetDirectoryName(hooksAssemblyPath)!);
        // The base class library (Mono.Cecil must resolve System.Runtime types to tell value types and ref structs apart).
        var bcl = Path.GetDirectoryName(typeof(object).Assembly.Location);
        if (!string.IsNullOrEmpty(bcl)) resolver.AddSearchDirectory(bcl);
        var libs = Path.Combine(installDir, "Libraries");
        if (System.IO.Directory.Exists(libs))
            foreach (var d in System.IO.Directory.EnumerateFiles(libs, "*.dll", SearchOption.AllDirectories).Select(Path.GetDirectoryName).Distinct())
                if (d != null && !d.Contains(Path.DirectorySeparatorChar + "Native")) resolver.AddSearchDirectory(d);
        var rp = new ReaderParameters { AssemblyResolver = resolver, InMemory = true, ReadSymbols = false };

        var tmlAsm = AssemblyDefinition.ReadAssembly(tml, rp);
        var hooksAsm = AssemblyDefinition.ReadAssembly(hooks, rp);
        var detourAsm = AssemblyDefinition.ReadAssembly(detour, rp);
        var slotsAsm = AssemblyDefinition.ReadAssembly(hooksAssemblyPath, rp);
        resolver.Pin(tmlAsm); resolver.Pin(hooksAsm); resolver.Pin(detourAsm); resolver.Pin(slotsAsm);

        var api = new HooksApi(slotsAsm);
        var slots = MakeHookable(tmlAsm, hooksAsm, api, log);
        GuardRecursion(tmlAsm.MainModule, api, log);
        RouteHookEndpoints(hooksAsm.MainModule, api, log);
        PatchTModLoader(tmlAsm.MainModule, api, log);
        PatchRuntimeDetour(detourAsm.MainModule, api, log);

        tmlAsm.Write(Path.Combine(tmp, "tModLoader.dll"));
        hooksAsm.Write(Path.Combine(tmp, "TerrariaHooks.dll"));
        detourAsm.Write(Path.Combine(tmp, "MonoMod.RuntimeDetour.dll"));
        File.WriteAllText(Path.Combine(tmp, "ok"), slots.ToString());
        if (System.IO.Directory.Exists(dir)) System.IO.Directory.Delete(dir, true);
        System.IO.Directory.Move(tmp, dir);
        result.HookSlots = slots;
        log.WriteLine($"[tml-ios] tModLoader prepared in {(DateTime.UtcNow - started).TotalSeconds:0}s: {slots} hook slots ({key})");
        return result;
    }

    /// <summary>References into PocketHost.TmlHooks.</summary>
    private sealed class HooksApi
    {
        public readonly TypeDefinition HookSlots, HookSlot, HookLevel, Attribute, StackSpill;
        public HooksApi(AssemblyDefinition asm)
        {
            var m = asm.MainModule;
            HookSlots = m.GetType("PocketHost.TmlHooks.HookSlots");
            HookSlot = m.GetType("PocketHost.TmlHooks.HookSlot");
            HookLevel = m.GetType("PocketHost.TmlHooks.HookLevel");
            Attribute = m.GetType("PocketHost.TmlHooks.HookSlotAttribute");
            StackSpill = m.GetType("PocketHost.TmlHooks.StackSpill");
        }
        public MethodReference Static(ModuleDefinition into, string name, int args) =>
            into.ImportReference(HookSlots.Methods.Single(x => x.Name == name && x.Parameters.Count == args));
    }

    // ---------------------------------------------------------------- hook slots

    private static int MakeHookable(AssemblyDefinition tmlAsm, AssemblyDefinition hooksAsm, HooksApi api, TextWriter log)
    {
        var module = tmlAsm.MainModule;
        var targets = new List<MethodDefinition>();
        var seen = new HashSet<MethodDefinition>();
        var skipped = 0;
        foreach (var type in hooksAsm.MainModule.GetTypes())
        {
            if (!type.Name.StartsWith("On_", StringComparison.Ordinal)) continue;
            foreach (var add in type.Methods)
            {
                if (!add.Name.StartsWith("add_", StringComparison.Ordinal) || !add.HasBody) continue;
                var token = add.Body.Instructions.FirstOrDefault(i => i.OpCode == OpCodes.Ldtoken)?.Operand as MethodReference;
                if (token == null) continue;
                MethodDefinition? def;
                try { def = token.Resolve(); } catch { def = null; }
                if (def == null || def.Module != module) continue;
                if (!seen.Add(def)) continue;
                if (Eligible(def)) targets.Add(def); else skipped++;
            }
        }

        var slotType = module.ImportReference(api.HookSlot);
        var levelType = module.ImportReference(api.HookLevel);
        var objType = module.TypeSystem.Object;
        var invoke = module.ImportReference(api.HookSlot.Methods.Single(m => m.Name == "Invoke"));
        var levelInvoke = module.ImportReference(api.HookLevel.Methods.Single(m => m.Name == "Invoke"));
        var attrCtor = module.ImportReference(api.Attribute.Methods.Single(m => m.IsConstructor));

        var renamed = new Dictionary<MethodDefinition, MethodDefinition>(); // original body -> public face
        var index = 0;
        foreach (var orig in targets)
        {
            var k = index++;
            var type = orig.DeclaringType;
            var face = new MethodDefinition(orig.Name, orig.Attributes, orig.ReturnType)
            {
                ImplAttributes = orig.ImplAttributes & ~MethodImplAttributes.AggressiveInlining,
                HasThis = orig.HasThis, ExplicitThis = orig.ExplicitThis, CallingConvention = orig.CallingConvention,
            };
            foreach (var p in orig.Parameters)
            {
                var np = new ParameterDefinition(p.Name, p.Attributes, p.ParameterType) { Constant = p.Constant, HasConstant = p.HasConstant };
                foreach (var ca in p.CustomAttributes) np.CustomAttributes.Add(ca);
                face.Parameters.Add(np);
            }
            foreach (var ca in orig.CustomAttributes) face.CustomAttributes.Add(ca);
            face.CustomAttributes.Add(new CustomAttribute(attrCtor) { ConstructorArguments = { new CustomAttributeArgument(module.TypeSystem.Int32, k) } });
            foreach (var o in orig.Overrides) face.Overrides.Add(o);
            orig.Overrides.Clear();
            orig.CustomAttributes.Clear();
            orig.Name = orig.Name + "__tph_orig" + k;
            orig.Attributes = (orig.Attributes & ~(MethodAttributes.Virtual | MethodAttributes.Abstract | MethodAttributes.NewSlot | MethodAttributes.Final |
                MethodAttributes.MemberAccessMask | MethodAttributes.SpecialName | MethodAttributes.RTSpecialName)) | MethodAttributes.Private | MethodAttributes.HideBySig;
            type.Methods.Add(face);

            foreach (var prop in type.Properties)
            {
                if (prop.GetMethod == orig) prop.GetMethod = face;
                if (prop.SetMethod == orig) prop.SetMethod = face;
            }
            foreach (var ev in type.Events)
            {
                if (ev.AddMethod == orig) ev.AddMethod = face;
                if (ev.RemoveMethod == orig) ev.RemoveMethod = face;
                if (ev.InvokeMethod == orig) ev.InvokeMethod = face;
            }

            var field = new FieldDefinition("__tph_slot" + k, FieldAttributes.Public | FieldAttributes.Static, slotType);
            type.Fields.Add(field);

            // Trampoline: static R Name__tph_next{k}(HookLevel level, [T self,] params...) => level.Invoke(...)
            var next = new MethodDefinition(orig.Name.Replace("__tph_orig", "__tph_next"), MethodAttributes.Public | MethodAttributes.Static | MethodAttributes.HideBySig, orig.ReturnType);
            next.Parameters.Add(new ParameterDefinition("level", ParameterAttributes.None, levelType));
            if (orig.HasThis) next.Parameters.Add(new ParameterDefinition("self", ParameterAttributes.None, type));
            foreach (var p in orig.Parameters) next.Parameters.Add(new ParameterDefinition(p.Name, ParameterAttributes.None, p.ParameterType));
            type.Methods.Add(next);
            {
                var il = next.Body.GetILProcessor();
                var arr = new VariableDefinition(new ArrayType(objType));
                next.Body.Variables.Add(arr);
                var argTypes = next.Parameters.Skip(1).Select(p => p.ParameterType).ToList();
                var output = new List<Instruction>();
                var e = new PrologueEmitter(il, output, argOffset: 1);
                e.Pack(arr, argTypes, objType);
                e.Emit(OpCodes.Ldarg, next.Parameters[0]);
                e.Emit(OpCodes.Ldloc, arr);
                e.Emit(OpCodes.Callvirt, levelInvoke);
                e.UnpackAndReturn(arr, argTypes, orig.ReturnType);
                foreach (var ins in output) il.Append(ins);
            }

            // Public face: a copy of the original body behind a one-field check, so an unhooked call costs no
            // extra frame (deep recursion such as WorldGen.nextCount must not double its stack use):
            //   var s = __tph_slot{k}; if (s != null) return s.Invoke(args); <original body>
            CloneBody(orig, face);
            {
                var body = face.Body;
                body.SimplifyMacros();
                var il = body.GetILProcessor();
                var slotLocal = new VariableDefinition(slotType);
                var arr = new VariableDefinition(new ArrayType(objType));
                body.Variables.Add(slotLocal);
                body.Variables.Add(arr);
                var firstOriginal = body.Instructions[0];
                var prologue = new List<Instruction>();
                var e = new PrologueEmitter(il, prologue);
                e.Emit(OpCodes.Ldsfld, field);
                e.Emit(OpCodes.Stloc, slotLocal);
                e.Emit(OpCodes.Ldloc, slotLocal);
                e.Emit(OpCodes.Brfalse, firstOriginal);
                var argTypes = new List<TypeReference>();
                if (face.HasThis) argTypes.Add(type);
                argTypes.AddRange(face.Parameters.Select(p => p.ParameterType));
                e.Pack(arr, argTypes, objType);
                e.Emit(OpCodes.Ldloc, slotLocal);
                e.Emit(OpCodes.Ldloc, arr);
                e.Emit(OpCodes.Callvirt, invoke);
                e.UnpackAndReturn(arr, argTypes, face.ReturnType);
                foreach (var ins in prologue) il.InsertBefore(firstOriginal, ins);
                body.OptimizeMacros();
            }
            renamed[orig] = face;
            if (module.EntryPoint == orig) module.EntryPoint = face;
        }

        // Every call inside tModLoader to a hookable method goes through its public face (original bodies included,
        // so recursion and calls between hooked methods see the hooks).
        var retargeted = 0;
        foreach (var type in module.GetTypes())
        foreach (var m in type.Methods)
        {
            if (!m.HasBody || m.Name.Contains("__tph_next")) continue;
            foreach (var ins in m.Body.Instructions)
            {
                if (ins.Operand is MethodDefinition md && renamed.TryGetValue(md, out var face))
                {
                    ins.Operand = face;
                    retargeted++;
                }
            }
        }
        log.WriteLine($"[tml-ios] Hook slots: {targets.Count} methods made hookable, {skipped} On_ targets left without a slot (constructors, struct methods, generics), {retargeted} call sites routed");
        return targets.Count;
    }

    /// <summary>Copies [from]'s body (locals, instructions, exception handlers) into [to], which has the same parameters.</summary>
    private static void CloneBody(MethodDefinition from, MethodDefinition to)
    {
        var src = from.Body;
        var dst = to.Body;
        dst.InitLocals = src.InitLocals;
        dst.MaxStackSize = src.MaxStackSize;
        var vars = new Dictionary<VariableDefinition, VariableDefinition>();
        foreach (var v in src.Variables)
        {
            var nv = new VariableDefinition(v.VariableType);
            dst.Variables.Add(nv);
            vars[v] = nv;
        }
        var pars = new Dictionary<ParameterDefinition, ParameterDefinition>();
        for (var i = 0; i < from.Parameters.Count; i++) pars[from.Parameters[i]] = to.Parameters[i];
        if (from.HasThis) pars[src.ThisParameter] = dst.ThisParameter;
        var il = dst.GetILProcessor();
        var map = new Dictionary<Instruction, Instruction>();
        foreach (var ins in src.Instructions)
        {
            var copy = il.Create(OpCodes.Nop);
            copy.OpCode = ins.OpCode;
            copy.Operand = ins.Operand;
            map[ins] = copy;
            dst.Instructions.Add(copy);
        }
        foreach (var copy in dst.Instructions)
        {
            switch (copy.Operand)
            {
                case Instruction target: copy.Operand = map[target]; break;
                case Instruction[] targets: copy.Operand = targets.Select(t => map[t]).ToArray(); break;
                case VariableDefinition v: copy.Operand = vars[v]; break;
                case ParameterDefinition p: copy.Operand = pars.TryGetValue(p, out var np) ? np : p; break;
            }
        }
        Instruction? M(Instruction? i) => i == null ? null : map[i];
        foreach (var h in src.ExceptionHandlers)
        {
            dst.ExceptionHandlers.Add(new ExceptionHandler(h.HandlerType)
            {
                CatchType = h.CatchType,
                TryStart = M(h.TryStart), TryEnd = M(h.TryEnd),
                HandlerStart = M(h.HandlerStart), HandlerEnd = M(h.HandlerEnd),
                FilterStart = M(h.FilterStart),
            });
        }
    }

    /// <summary>Collects instructions (inserted or appended afterwards) that pack arguments into object[] and back.</summary>
    private sealed class PrologueEmitter
    {
        private readonly ILProcessor _il;
        private readonly List<Instruction> _out;
        private readonly int _argOffset;

        public PrologueEmitter(ILProcessor il, List<Instruction> output, int argOffset = 0)
        {
            _il = il;
            _out = output;
            _argOffset = argOffset;
        }

        public void Emit(OpCode op) => _out.Add(_il.Create(op));
        public void Emit(OpCode op, int v) => _out.Add(_il.Create(op, v));
        public void Emit(OpCode op, FieldReference f) => _out.Add(_il.Create(op, f));
        public void Emit(OpCode op, MethodReference m) => _out.Add(_il.Create(op, m));
        public void Emit(OpCode op, TypeReference t) => _out.Add(_il.Create(op, t));
        public void Emit(OpCode op, VariableDefinition v) => _out.Add(_il.Create(op, v));
        public void Emit(OpCode op, ParameterDefinition p) => _out.Add(_il.Create(op, p));
        public void Emit(OpCode op, Instruction target) => _out.Add(_il.Create(op, target));

        /// <summary>ldarg for the [index]th packed value (`this` is index 0 of an instance method).</summary>
        private void Arg(int index)
        {
            var method = _il.Body.Method;
            var i = index + _argOffset;
            var p = method.HasThis ? (i == 0 ? _il.Body.ThisParameter : method.Parameters[i - 1]) : method.Parameters[i];
            _out.Add(_il.Create(OpCodes.Ldarg, p));
        }

        public void Pack(VariableDefinition arr, List<TypeReference> types, TypeReference obj)
        {
            Emit(OpCodes.Ldc_I4, types.Count);
            Emit(OpCodes.Newarr, obj);
            Emit(OpCodes.Stloc, arr);
            for (var i = 0; i < types.Count; i++)
            {
                Emit(OpCodes.Ldloc, arr);
                Emit(OpCodes.Ldc_I4, i);
                Arg(i);
                var t = types[i];
                if (t is ByReferenceType br)
                {
                    Emit(OpCodes.Ldobj, br.ElementType);
                    t = br.ElementType;
                }
                if (IsValue(t)) Emit(OpCodes.Box, t);
                Emit(OpCodes.Stelem_Ref);
            }
        }

        public void UnpackAndReturn(VariableDefinition arr, List<TypeReference> types, TypeReference ret)
        {
            for (var i = 0; i < types.Count; i++)
            {
                if (types[i] is not ByReferenceType br) continue;
                Arg(i);
                Emit(OpCodes.Ldloc, arr);
                Emit(OpCodes.Ldc_I4, i);
                Emit(OpCodes.Ldelem_Ref);
                Emit(OpCodes.Unbox_Any, br.ElementType);
                Emit(OpCodes.Stobj, br.ElementType);
            }
            if (ret.MetadataType == MetadataType.Void) Emit(OpCodes.Pop);
            else Emit(OpCodes.Unbox_Any, ret);
            Emit(OpCodes.Ret);
        }
    }

    private static bool Eligible(MethodDefinition m)
    {
        if (!m.HasBody || m.IsAbstract || m.IsConstructor || m.HasGenericParameters || m.IsPInvokeImpl) return false;
        if (m.DeclaringType.IsValueType || m.DeclaringType.IsInterface) return false;
        for (var t = m.DeclaringType; t != null; t = t.DeclaringType) if (t.HasGenericParameters) return false;
        if (m.ReturnType.IsByReference || m.ReturnType.IsPointer || IsByRefLike(m.ReturnType)) return false;
        if (m.CallingConvention == MethodCallingConvention.VarArg) return false;
        foreach (var p in m.Parameters)
        {
            var t = p.ParameterType is ByReferenceType br ? br.ElementType : p.ParameterType;
            if (t.IsPointer || t.IsFunctionPointer || t.IsPinned || t is GenericParameter || IsByRefLike(t) || t.FullName == "System.TypedReference") return false;
        }
        return true;
    }

    private static bool IsByRefLike(TypeReference t)
    {
        if (t is ByReferenceType br) t = br.ElementType;
        if (t.MetadataType == MetadataType.Void) return false;
        TypeDefinition? d;
        try { d = t.Resolve(); } catch { return true; }
        if (d == null) return true;
        return d.CustomAttributes.Any(a => a.AttributeType.FullName == "System.Runtime.CompilerServices.IsByRefLikeAttribute");
    }

    private static bool IsValue(TypeReference t)
    {
        if (t is GenericInstanceType git) t = git.ElementType;
        if (t.IsValueType) return true;
        try { return t.Resolve()?.IsValueType ?? false; } catch { return false; }
    }

    // ---------------------------------------------------------------- deep recursion

    /// <summary>
    /// Directly recursive methods get a prologue: if the interpreter's stack is nearly full, continue the
    /// call on a fresh thread (PocketHost.TmlHooks.StackSpill). Without it world generation overflows
    /// Mono's fixed 1 MB interpreter stack in WorldGen.nextCount.
    /// </summary>
    private static void GuardRecursion(ModuleDefinition module, HooksApi api, TextWriter log)
    {
        var sufficient = module.ImportReference(typeof(System.Runtime.CompilerServices.RuntimeHelpers).GetMethod("TryEnsureSufficientExecutionStack", Type.EmptyTypes));
        var fromHandle = module.ImportReference(typeof(System.Reflection.MethodBase).GetMethod("GetMethodFromHandle", new[] { typeof(RuntimeMethodHandle) }));
        var spill = module.ImportReference(api.StackSpill.Methods.Single(m => m.Name == "Run"));
        var objType = module.TypeSystem.Object;
        var guarded = 0;
        foreach (var type in module.GetTypes().ToList())
        foreach (var m in type.Methods.ToList())
        {
            if (!m.HasBody || m.Name.Contains("__tph_orig") || m.Name.Contains("__tph_next") || !Eligible(m)) continue;
            if (!m.Body.Instructions.Any(i => (i.OpCode == OpCodes.Call || i.OpCode == OpCodes.Callvirt) && i.Operand == m)) continue;
            var body = m.Body;
            body.SimplifyMacros();
            var il = body.GetILProcessor();
            var arr = new VariableDefinition(new ArrayType(objType));
            body.Variables.Add(arr);
            var first = body.Instructions[0];
            var prologue = new List<Instruction>();
            var e = new PrologueEmitter(il, prologue);
            e.Emit(OpCodes.Call, sufficient);
            e.Emit(OpCodes.Brtrue, first);
            var argTypes = new List<TypeReference>();
            if (m.HasThis) argTypes.Add(type);
            argTypes.AddRange(m.Parameters.Select(p => p.ParameterType));
            e.Pack(arr, argTypes, objType);
            e.Emit(OpCodes.Ldtoken, m);
            e.Emit(OpCodes.Call, fromHandle);
            e.Emit(OpCodes.Ldloc, arr);
            e.Emit(OpCodes.Call, spill);
            e.UnpackAndReturn(arr, argTypes, m.ReturnType);
            foreach (var ins in prologue) il.InsertBefore(first, ins);
            body.OptimizeMacros();
            guarded++;
        }
        log.WriteLine($"[tml-ios] Deep recursion: {guarded} directly recursive methods continue on a fresh thread when the interpreter stack runs low");
    }

    // ---------------------------------------------------------------- MonoMod entry points

    /// <summary>TerrariaHooks: On_X.Y +=/-= and IL_X.Y +=/-= call HookEndpointManager; send them to HookSlots.</summary>
    private static void RouteHookEndpoints(ModuleDefinition module, HooksApi api, TextWriter log)
    {
        var map = new Dictionary<string, MethodReference>
        {
            ["Add"] = api.Static(module, "Add", 2),
            ["Remove"] = api.Static(module, "Remove", 2),
            ["Modify"] = api.Static(module, "Modify", 2),
            ["Unmodify"] = api.Static(module, "Unmodify", 2),
        };
        var count = 0;
        foreach (var type in module.GetTypes())
        foreach (var m in type.Methods)
        {
            if (!m.HasBody) continue;
            foreach (var ins in m.Body.Instructions)
            {
                if (ins.Operand is MethodReference mr && mr.DeclaringType.FullName == "MonoMod.RuntimeDetour.HookGen.HookEndpointManager"
                    && map.TryGetValue(mr.Name, out var to) && mr.Parameters.Count == 2)
                {
                    ins.OpCode = OpCodes.Call;
                    ins.Operand = to;
                    count++;
                }
            }
        }
        log.WriteLine($"[tml-ios] TerrariaHooks: {count} On_/IL_ event accessors routed to managed hook slots");
    }

    private static void PatchTModLoader(ModuleDefinition module, HooksApi api, TextWriter log)
    {
        var mmh = module.GetType("Terraria.ModLoader.MonoModHooks");
        if (mmh != null)
        {
            ReplaceBody(mmh.Methods.FirstOrDefault(m => m.Name == "Add" && m.Parameters.Count == 2), il =>
            {
                il.Emit(OpCodes.Ldarg_0); il.Emit(OpCodes.Ldarg_1); il.Emit(OpCodes.Call, api.Static(module, "Add", 2)); il.Emit(OpCodes.Ret);
            });
            ReplaceBody(mmh.Methods.FirstOrDefault(m => m.Name == "Modify" && m.Parameters.Count == 2), il =>
            {
                il.Emit(OpCodes.Ldarg_0); il.Emit(OpCodes.Ldarg_1); il.Emit(OpCodes.Call, api.Static(module, "Modify", 2)); il.Emit(OpCodes.Ret);
            });
            var flag = mmh.Fields.FirstOrDefault(f => f.Name == "isInitialized");
            ReplaceBody(mmh.Methods.FirstOrDefault(m => m.Name == "Initialize" && m.Parameters.Count == 0), il =>
            {
                if (flag != null) { il.Emit(OpCodes.Ldc_I4_1); il.Emit(OpCodes.Stsfld, flag); }
                il.Emit(OpCodes.Ret);
            });
            var clear = mmh.Methods.FirstOrDefault(m => m.Name == "Clear" && m.HasBody);
            if (clear != null)
                foreach (var ins in clear.Body.Instructions)
                    if (ins.Operand is MethodReference mr && mr.DeclaringType.FullName == "MonoMod.RuntimeDetour.HookGen.HookEndpointManager" && mr.Name == "Clear")
                        ins.Operand = api.Static(module, "Clear", 0);
            var removeAll = mmh.Methods.FirstOrDefault(m => m.Name == "RemoveAll" && m.Parameters.Count == 1 && m.HasBody);
            var getModAssemblies = module.GetType("Terraria.ModLoader.Core.AssemblyManager")?.Methods.FirstOrDefault(m => m.Name == "GetModAssemblies" && m.Parameters.Count == 1);
            var modName = module.GetType("Terraria.ModLoader.Mod")?.Properties.FirstOrDefault(p => p.Name == "Name")?.GetMethod;
            if (removeAll != null && getModAssemblies != null && modName != null)
            {
                var il = removeAll.Body.GetILProcessor();
                var first = removeAll.Body.Instructions[0];
                il.InsertBefore(first, il.Create(OpCodes.Ldarg_0));
                il.InsertBefore(first, il.Create(OpCodes.Callvirt, modName));
                il.InsertBefore(first, il.Create(OpCodes.Call, getModAssemblies));
                il.InsertBefore(first, il.Create(OpCodes.Call, api.Static(module, "RemoveOwnedBy", 1)));
            }
        }

        // tModLoader's own detours: logging prettifiers, Process.Start logging, web request logging.
        var logging = module.GetType("Terraria.ModLoader.Engine.LoggingHooks");
        ReplaceBody(logging?.Methods.FirstOrDefault(m => m.Name == "Init" && m.Parameters.Count == 0), il =>
        {
            il.Emit(OpCodes.Ldstr, "LoggingHooks.Init");
            il.Emit(OpCodes.Call, api.Static(module, "SkipInternalDetour", 1));
            il.Emit(OpCodes.Pop);
            il.Emit(OpCodes.Ret);
        });

        // Client-only engine setup a dedicated server on iOS has nothing for (no SDL/FNA natives there).
        foreach (var (typeName, method) in ServerNoOps)
        {
            ReplaceBody(module.GetType(typeName)?.Methods.FirstOrDefault(m => m.Name == method && m.Parameters.Count == 0 && m.ReturnType.MetadataType == MetadataType.Void),
                il => il.Emit(OpCodes.Ret));
        }

        // Environment.Exit would end the app's process (the server runs inside the app): end the run instead.
        var exits = 0;
        var exitRef = api.Static(module, "Exit", 1);
        foreach (var type in module.GetTypes())
        foreach (var m in type.Methods)
        {
            if (!m.HasBody) continue;
            foreach (var ins in m.Body.Instructions)
            {
                if (ins.Operand is MethodReference mr && mr.Name == "Exit" && mr.DeclaringType.FullName == "System.Environment" && mr.Parameters.Count == 1)
                {
                    ins.OpCode = OpCodes.Call;
                    ins.Operand = exitRef;
                    exits++;
                }
            }
        }

        // OS checks: iOS is none of Windows/Linux/macOS, and MonoLaunch's static constructor throws
        // "Unknown OS." (NativePlatformDir). Report macOS on iOS, like the launcher's library choice.
        var osChecks = 0;
        var isOsPlatform = api.Static(module, "IsOSPlatform", 1);
        var isMacOs = api.Static(module, "IsMacOS", 0);
        foreach (var type in module.GetTypes())
        foreach (var m in type.Methods)
        {
            if (!m.HasBody) continue;
            foreach (var ins in m.Body.Instructions)
            {
                if (ins.Operand is not MethodReference mr) continue;
                var owner = mr.DeclaringType.FullName;
                if (owner == "System.Runtime.InteropServices.RuntimeInformation" && mr.Name == "IsOSPlatform" && mr.Parameters.Count == 1)
                {
                    ins.OpCode = OpCodes.Call; ins.Operand = isOsPlatform; osChecks++;
                }
                else if (owner == "System.OperatingSystem" && mr.Name == "IsMacOS" && mr.Parameters.Count == 0)
                {
                    ins.OpCode = OpCodes.Call; ins.Operand = isMacOs; osChecks++;
                }
            }
        }

        // SDL2: a dedicated server needs none of it, and iOS has no SDL2 library, yet tModLoader calls it on
        // the server path too (FNA logging, DPI setup, and the fatal-error message box, whose SDL_GetError
        // failing hides the real error). Every SDL2.SDL call becomes "pop the arguments, push a default".
        var sdlCalls = StubCalls(module, mr => mr.DeclaringType.FullName == "SDL2.SDL");
        // System.Console on iOS has no terminal: title, colors, cursor and window size throw
        // PlatformNotSupportedException (tModLoader's server sets the title and colors at startup and in its
        // first-chance exception logger). Those calls become no-ops; reading and writing lines still work.
        var consoleCalls = StubCalls(module, mr => mr.DeclaringType.FullName == "System.Console" && ConsoleNoOps.Contains(mr.Name));

        // Process info (memory, CPU time) and Console.ReadKey throw PlatformNotSupportedException on iOS;
        // tModLoader reads memory at the end of every load. Those calls go to HookSlots fallbacks.
        var processCalls = 0;
        foreach (var type in module.GetTypes())
        foreach (var m in type.Methods)
        {
            if (!m.HasBody) continue;
            foreach (var ins in m.Body.Instructions)
            {
                if ((ins.OpCode != OpCodes.Call && ins.OpCode != OpCodes.Callvirt) || ins.Operand is not MethodReference mr) continue;
                var owner = mr.DeclaringType.FullName;
                string? helper = null;
                if (owner == "System.Diagnostics.Process" && ProcessFallbacks.Contains(mr.Name)) helper = "Process_" + mr.Name;
                else if (owner == "System.Console" && !mr.HasThis && mr.Name == "ReadKey") helper = "Console_ReadKey";
                else if (owner == "System.Runtime.InteropServices.PosixSignalRegistration" && mr.Name == "Create") helper = "PosixSignalRegistration_Create";
                else if (owner == "System.Net.Sockets.UdpClient" && mr.Name == "Send" && mr.Parameters.Count == 3
                         && m.DeclaringType.FullName == "Terraria.Netplay" && m.Name == "BroadcastThread") helper = "UdpClient_Send";
                if (helper == null) continue;
                var args = mr.Parameters.Count + (mr.HasThis ? 1 : 0);
                var target = api.HookSlots.Methods.SingleOrDefault(x => x.Name == helper && x.Parameters.Count == args);
                if (target == null) continue;
                ins.OpCode = OpCodes.Call;
                ins.Operand = module.ImportReference(target);
                processCalls++;
            }
        }

        // Any other `new Hook(...)` / `new ILHook(...)` tModLoader makes for itself becomes null with a log line.
        var skipped = 0;
        foreach (var type in module.GetTypes())
        foreach (var m in type.Methods)
        {
            if (!m.HasBody || type == mmh) continue;
            var il = m.Body.GetILProcessor();
            foreach (var ins in m.Body.Instructions.ToList())
            {
                if (ins.OpCode != OpCodes.Newobj || ins.Operand is not MethodReference ctor || !DetourTypes.Contains(ctor.DeclaringType.FullName)) continue;
                var replacement = new List<Instruction>();
                for (var i = 0; i < ctor.Parameters.Count; i++) replacement.Add(il.Create(OpCodes.Pop));
                replacement.Add(il.Create(OpCodes.Ldstr, $"{type.FullName}.{m.Name}"));
                replacement.Add(il.Create(OpCodes.Call, api.Static(module, "SkipInternalDetour", 1)));
                foreach (var r in replacement) il.InsertBefore(ins, r);
                // The newobj instruction itself becomes the castclass; anything that pointed at it now points at the first pop.
                ins.OpCode = OpCodes.Castclass;
                ins.Operand = ctor.DeclaringType;
                foreach (var other in m.Body.Instructions)
                {
                    if (other.Operand == ins && !replacement.Contains(other)) other.Operand = replacement[0];
                    if (other.Operand is Instruction[] targets) for (var t = 0; t < targets.Length; t++) if (targets[t] == ins) targets[t] = replacement[0];
                }
                foreach (var h in m.Body.ExceptionHandlers)
                {
                    if (h.TryStart == ins) h.TryStart = replacement[0];
                    if (h.HandlerStart == ins) h.HandlerStart = replacement[0];
                    if (h.TryEnd == ins) h.TryEnd = replacement[0];
                    if (h.HandlerEnd == ins) h.HandlerEnd = replacement[0];
                    if (h.FilterStart == ins) h.FilterStart = replacement[0];
                }
                skipped++;
            }
        }
        log.WriteLine($"[tml-ios] tModLoader: MonoModHooks routed to hook slots; {skipped} internal detour(s) skipped; {exits} Environment.Exit call(s) end only the server run; {osChecks} OS check(s) report macOS on iOS; {sdlCalls} SDL2 call(s) stubbed (no SDL on a dedicated server); {consoleCalls} console title/color call(s) made no-ops; {processCalls} process-info/ReadKey/signal/LAN-broadcast call(s) given iOS fallbacks");
    }

    /// <summary>MonoMod.RuntimeDetour: HookEndpointManager goes to HookSlots; detour constructors throw PlatformNotSupportedException.</summary>
    private static void PatchRuntimeDetour(ModuleDefinition module, HooksApi api, TextWriter log)
    {
        var hem = module.GetType("MonoMod.RuntimeDetour.HookGen.HookEndpointManager");
        if (hem != null)
        {
            foreach (var m in hem.Methods.Where(m => m.HasBody && m.Parameters.Count == 2 && (m.Name is "Add" or "Remove" or "Modify" or "Unmodify")).ToList())
            {
                var name = m.Name;
                ReplaceBody(m, il => { il.Emit(OpCodes.Ldarg_0); il.Emit(OpCodes.Ldarg_1); il.Emit(OpCodes.Call, api.Static(module, name, 2)); il.Emit(OpCodes.Ret); });
            }
            ReplaceBody(hem.Methods.FirstOrDefault(m => m.Name == "Clear" && m.Parameters.Count == 0), il => { il.Emit(OpCodes.Call, api.Static(module, "Clear", 0)); il.Emit(OpCodes.Ret); });
        }
        var pnse = module.ImportReference(typeof(PlatformNotSupportedException).GetConstructor(new[] { typeof(string) }));
        var unsupported = api.Static(module, "Unsupported", 1);
        var ctors = 0;
        foreach (var name in DetourTypes)
        {
            var t = module.GetType(name);
            if (t == null) continue;
            foreach (var ctor in t.Methods.Where(m => m.IsConstructor && !m.IsStatic && m.HasBody))
            {
                var il = ctor.Body.GetILProcessor();
                var first = ctor.Body.Instructions[0];
                il.InsertBefore(first, il.Create(OpCodes.Ldstr, "new " + t.Name + "(...)"));
                il.InsertBefore(first, il.Create(OpCodes.Call, unsupported));
                il.InsertBefore(first, il.Create(OpCodes.Newobj, pnse));
                il.InsertBefore(first, il.Create(OpCodes.Throw));
                ctors++;
            }
        }
        log.WriteLine($"[tml-ios] MonoMod.RuntimeDetour: hook endpoints routed, {ctors} detour constructors now throw PlatformNotSupportedException");
    }

    private static readonly HashSet<string> ProcessFallbacks = new()
    {
        "get_WorkingSet64", "get_PrivateMemorySize64", "get_PeakWorkingSet64", "get_VirtualMemorySize64", "get_PagedMemorySize64",
        "get_TotalProcessorTime", "get_UserProcessorTime", "get_PrivilegedProcessorTime", "get_StartTime", "get_ProcessName",
        "get_PriorityClass", "set_PriorityClass", "Refresh", "GetProcesses", "GetProcessesByName",
    };

    private static readonly HashSet<string> ConsoleNoOps = new()
    {
        "set_Title", "get_Title", "Clear", "Beep", "ResetColor",
        "set_ForegroundColor", "get_ForegroundColor", "set_BackgroundColor", "get_BackgroundColor",
        "set_InputEncoding", "set_OutputEncoding", "set_CursorVisible", "get_CursorVisible", "SetCursorPosition",
        "get_CursorLeft", "set_CursorLeft", "get_CursorTop", "set_CursorTop", "get_CursorSize", "set_CursorSize",
        "get_WindowWidth", "set_WindowWidth", "get_WindowHeight", "set_WindowHeight", "get_BufferWidth",
        "set_BufferWidth", "get_BufferHeight", "set_BufferHeight", "SetWindowSize", "SetBufferSize",
        "get_KeyAvailable", "set_TreatControlCAsInput", "get_TreatControlCAsInput", "add_CancelKeyPress", "remove_CancelKeyPress",
    };

    /// <summary>Replaces each static call matching <paramref name="match"/> with pops of its arguments and the return type's default.</summary>
    private static int StubCalls(ModuleDefinition module, Func<MethodReference, bool> match)
    {
        var count = 0;
        foreach (var type in module.GetTypes())
        foreach (var m in type.Methods)
        {
            if (!m.HasBody || type.FullName == "SDL2.SDL") continue;
            var il = m.Body.GetILProcessor();
            foreach (var ins in m.Body.Instructions.ToList())
            {
                if ((ins.OpCode != OpCodes.Call && ins.OpCode != OpCodes.Callvirt) || ins.Operand is not MethodReference mr) continue;
                if (mr.HasThis || !match(mr)) continue;
                var replacement = new List<Instruction>();
                for (var i = 0; i < mr.Parameters.Count; i++) replacement.Add(il.Create(OpCodes.Pop));
                var ret = mr.ReturnType;
                var last = DefaultValue(m, il, ret);
                replacement.AddRange(last);
                // The call instruction itself becomes the last instruction, so branches to it stay valid.
                var tail = replacement.Count > 0 ? replacement[^1] : il.Create(OpCodes.Nop);
                if (replacement.Count > 0) replacement.RemoveAt(replacement.Count - 1);
                foreach (var r in replacement) il.InsertBefore(ins, r);
                ins.OpCode = tail.OpCode;
                ins.Operand = tail.Operand;
                if (replacement.Count > 0)
                {
                    foreach (var other in m.Body.Instructions)
                    {
                        if (other.Operand == ins && !replacement.Contains(other)) other.Operand = replacement[0];
                        if (other.Operand is Instruction[] targets) for (var t = 0; t < targets.Length; t++) if (targets[t] == ins) targets[t] = replacement[0];
                    }
                    foreach (var h in m.Body.ExceptionHandlers)
                    {
                        if (h.TryStart == ins) h.TryStart = replacement[0];
                        if (h.HandlerStart == ins) h.HandlerStart = replacement[0];
                        if (h.TryEnd == ins) h.TryEnd = replacement[0];
                        if (h.HandlerEnd == ins) h.HandlerEnd = replacement[0];
                        if (h.FilterStart == ins) h.FilterStart = replacement[0];
                    }
                }
                count++;
            }
        }
        return count;
    }

    /// <summary>Instructions that push default(<paramref name="t"/>) (none for void).</summary>
    private static List<Instruction> DefaultValue(MethodDefinition m, ILProcessor il, TypeReference t)
    {
        var list = new List<Instruction>();
        switch (t.MetadataType)
        {
            case MetadataType.Void: break;
            case MetadataType.Boolean: case MetadataType.Char: case MetadataType.SByte: case MetadataType.Byte:
            case MetadataType.Int16: case MetadataType.UInt16: case MetadataType.Int32: case MetadataType.UInt32:
                list.Add(il.Create(OpCodes.Ldc_I4_0)); break;
            case MetadataType.Int64: case MetadataType.UInt64:
                list.Add(il.Create(OpCodes.Ldc_I8, 0L)); break;
            case MetadataType.Single: list.Add(il.Create(OpCodes.Ldc_R4, 0f)); break;
            case MetadataType.Double: list.Add(il.Create(OpCodes.Ldc_R8, 0d)); break;
            case MetadataType.IntPtr: case MetadataType.UIntPtr: case MetadataType.Pointer: case MetadataType.FunctionPointer:
                list.Add(il.Create(OpCodes.Ldc_I4_0)); list.Add(il.Create(OpCodes.Conv_U)); break;
            default:
                if (t.IsValueType || (t.Resolve()?.IsValueType ?? false))
                {
                    var local = new VariableDefinition(m.Module.ImportReference(t));
                    m.Body.Variables.Add(local);
                    m.Body.InitLocals = true;
                    list.Add(il.Create(OpCodes.Ldloca, local));
                    list.Add(il.Create(OpCodes.Initobj, m.Module.ImportReference(t)));
                    list.Add(il.Create(OpCodes.Ldloc, local));
                }
                else if (t.FullName == "System.String")
                {
                    list.Add(il.Create(OpCodes.Ldstr, ""));
                }
                else
                {
                    list.Add(il.Create(OpCodes.Ldnull));
                }
                break;
        }
        return list;
    }

    private static void ReplaceBody(MethodDefinition? m, Action<ILProcessor> emit)
    {
        if (m == null || !m.HasBody) return;
        m.Body = new MethodBody(m);
        emit(m.Body.GetILProcessor());
    }

    /// <summary>Resolves the assemblies being patched to the in-memory copies so cross-references stay consistent.</summary>
    private sealed class PinnedResolver : DefaultAssemblyResolver
    {
        private readonly Dictionary<string, AssemblyDefinition> _pinned = new(StringComparer.OrdinalIgnoreCase);
        public void Pin(AssemblyDefinition a) => _pinned[a.Name.Name] = a;
        public override AssemblyDefinition Resolve(AssemblyNameReference name) =>
            _pinned.TryGetValue(name.Name, out var a) ? a : base.Resolve(name);
    }
}
