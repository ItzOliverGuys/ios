Console.WriteLine($"Directory.Exists(/data)={Directory.Exists("/data")} File.Exists(/system/build.prop)={File.Exists("/system/build.prop")}");
Console.WriteLine($"MonoMod PlatformDetection.OS={MonoMod.Utils.PlatformDetection.OS} Arch={MonoMod.Utils.PlatformDetection.Architecture} Runtime={MonoMod.Utils.PlatformDetection.Runtime}");
