using System;
using System.Globalization;
using System.Runtime.InteropServices;

// Prints key=value lines the app parses (DotnetProbe.parseRuntimeCheck). Exit code 0 only when
// ICU is in use (not invariant mode), so a missing libicu is reported as a failure.
internal static class Program
{
    private static int Main()
    {
        Console.WriteLine("framework=" + RuntimeInformation.FrameworkDescription);
        Console.WriteLine("version=" + Environment.Version);
        Console.WriteLine("os_arch=" + RuntimeInformation.OSArchitecture);
        Console.WriteLine("process_arch=" + RuntimeInformation.ProcessArchitecture);
        Console.WriteLine("os=" + RuntimeInformation.OSDescription);
        var gc = GC.GetGCMemoryInfo();
        Console.WriteLine("gc_total_available=" + gc.TotalAvailableMemoryBytes);
        Console.WriteLine("gc_server=" + System.Runtime.GCSettings.IsServerGC);

        bool invariant = AppContext.TryGetSwitch("System.Globalization.Invariant", out bool on) && on;
        // With ICU, Turkish upper-casing of "i" gives a dotted capital I; invariant mode gives "I".
        string upper = CultureInfo.GetCultureInfo("tr-TR").TextInfo.ToUpper("i");
        bool icu = !invariant && upper == "\u0130";
        Console.WriteLine("globalization_invariant=" + invariant);
        Console.WriteLine("icu=" + icu);
        Console.WriteLine("result=" + (icu ? "ok" : "no-icu"));
        return icu ? 0 : 3;
    }
}
