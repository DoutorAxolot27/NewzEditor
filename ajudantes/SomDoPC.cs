// Ajudante do NewzEditor: abaixa o som dos OUTROS programas do computador enquanto o video toca e devolve depois.
// E' o mesmo volume por programa do "Misturador de volume" do Windows; o som do editor e os avisos do Windows ficam como estao.
//
//   SomDoPC.exe <pid do editor> <arquivo de seguranca> [so este pid, para teste]
//   SomDoPC.exe calma <pid>     poe um ffmpeg de fundo do editor em prioridade baixa e termina
//
// Pela entrada chegam as ordens, uma por linha: "baixa 20" (deixa em 20%), "volta" e "lista" (teste).
// Quando a entrada fecha (o editor saiu ou caiu), devolve tudo e termina. Enquanto algo esta baixo, os volumes de antes
// ficam no arquivo de seguranca: se ate este ajudante for fechado a forca, a proxima vez devolve.
// Compilado pelo build.gradle (tarefa somDoPC) com o csc que vem no Windows (C# 5).
using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;
using System.Threading;

static class SomDoPC {
    [ComImport, Guid("BCDE0395-E52F-467C-8E3D-C4579291692E")] class DeviceEnumerator { }

    [ComImport, Guid("A95664D2-9614-4F35-A746-DE8DB63617E6"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IMMDeviceEnumerator { [PreserveSig] int EnumAudioEndpoints(int flow, int stateMask, out IMMDeviceCollection devices); }

    [ComImport, Guid("0BD7A1BE-7A1A-44DB-8397-CC5392387B5E"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IMMDeviceCollection { [PreserveSig] int GetCount(out int count); [PreserveSig] int Item(int i, out IMMDevice device); }

    [ComImport, Guid("D666063F-1587-4E43-81F1-B948E807363F"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IMMDevice { [PreserveSig] int Activate(ref Guid iid, int context, IntPtr args, [MarshalAs(UnmanagedType.IUnknown)] out object result); }

    [ComImport, Guid("77AA99A0-1BD6-484F-8BC7-2C654C9A9B6F"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IAudioSessionManager2 {
        [PreserveSig] int GetAudioSessionControl(IntPtr id, int flags, out IntPtr control);
        [PreserveSig] int GetSimpleAudioVolume(IntPtr id, int flags, out IntPtr volume);
        [PreserveSig] int GetSessionEnumerator(out IAudioSessionEnumerator sessions);
    }

    [ComImport, Guid("E2F5BB11-0570-40CA-ACDD-3AA01277DEE8"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IAudioSessionEnumerator { [PreserveSig] int GetCount(out int count); [PreserveSig] int GetSession(int i, [MarshalAs(UnmanagedType.IUnknown)] out object session); }

    [ComImport, Guid("BFB7FF88-7239-4FC9-8FA2-07C950BE9C6D"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface IAudioSessionControl2 {
        [PreserveSig] int GetState(out int state);
        [PreserveSig] int GetDisplayName(out IntPtr name);
        [PreserveSig] int SetDisplayName(IntPtr name, IntPtr context);
        [PreserveSig] int GetIconPath(out IntPtr path);
        [PreserveSig] int SetIconPath(IntPtr path, IntPtr context);
        [PreserveSig] int GetGroupingParam(out Guid group);
        [PreserveSig] int SetGroupingParam(ref Guid group, IntPtr context);
        [PreserveSig] int RegisterAudioSessionNotification(IntPtr events);
        [PreserveSig] int UnregisterAudioSessionNotification(IntPtr events);
        [PreserveSig] int GetSessionIdentifier([MarshalAs(UnmanagedType.LPWStr)] out string id);
        [PreserveSig] int GetSessionInstanceIdentifier([MarshalAs(UnmanagedType.LPWStr)] out string id);
        [PreserveSig] int GetProcessId(out int pid);
        [PreserveSig] int IsSystemSoundsSession();
    }

    [ComImport, Guid("87CE5498-68D6-44E5-9215-6DA47EF883D8"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    interface ISimpleAudioVolume {
        [PreserveSig] int SetMasterVolume(float level, IntPtr context);
        [PreserveSig] int GetMasterVolume(out float level);
    }

    /// <summary>O som de um programa que foi baixado.</summary>
    class Voice { public string Id; public ISimpleAudioVolume Volume; public float Original; public float Last; public bool Hands; }

    static readonly Dictionary<string, Voice> voices = new Dictionary<string, Voice>();   // pelo numero da sessao
    static readonly Dictionary<string, float> owed = new Dictionary<string, float>();     // programa -> volume de antes
    static readonly AutoResetEvent wake = new AutoResetEvent(false);
    static int editor, only;
    static string safety;
    static volatile bool quit;
    static float goal = 1, factor = 1;
    static bool list;

    [MTAThread]
    static int Main(string[] args) {
        if (args.Length < 2) return 2;
        if (args[0] == "calma") {
            try { System.Diagnostics.Process.GetProcessById(int.Parse(args[1])).PriorityClass = System.Diagnostics.ProcessPriorityClass.BelowNormal; return 0; }
            catch (Exception) { return 1; } // ja terminou
        }
        editor = int.Parse(args[0]);
        safety = args[1];
        only = args.Length > 2 ? int.Parse(args[2]) : 0;
        Console.OutputEncoding = new UTF8Encoding(false);
        ReadSafety();
        if (owed.Count > 0) PayBack();
        Thread input = new Thread(Listen);
        input.IsBackground = true;
        input.Start();
        int sinceScan = 0;
        while (true) {
            bool ramping = Math.Abs(goal - factor) > 0.001f;
            if (!ramping && quit) break;
            // parado e com tudo no lugar: dorme ate chegar uma ordem (nao gasta nada)
            wake.WaitOne(ramping ? 20 : factor < 1 ? 700 : Timeout.Infinite);
            if (list) { list = false; Print(); }
            float g = goal;
            sinceScan += 20;
            if (g < 1 && (voices.Count == 0 || !ramping || sinceScan > 700)) { sinceScan = 0; Scan(); }
            if (g < factor) factor = Math.Max(g, factor - 0.08f);        // abaixa em uns 0,2 s
            else if (g > factor) factor = Math.Min(g, factor + (quit ? 1f : 0.03f)); // volta em uns 0,6 s
            Apply();
            if (factor >= 1 && voices.Count > 0) {
                foreach (Voice v in voices.Values) owed.Remove(v.Id);
                voices.Clear();
                WriteSafety();
                GC.Collect();
            }
        }
        return 0;
    }

    static void Listen() {
        for (string line; (line = Console.In.ReadLine()) != null; ) {
            string[] p = line.Trim().Split(' ');
            int percent;
            if (p[0] == "baixa" && p.Length > 1 && int.TryParse(p[1], out percent)) goal = Math.Max(0, Math.Min(100, percent)) / 100f;
            else if (p[0] == "volta") goal = 1;
            else if (p[0] == "lista") list = true;
            wake.Set();
        }
        goal = 1;
        quit = true;
        wake.Set();
    }

    delegate void Each(string id, string instance, int pid, bool sounding, ISimpleAudioVolume volume);

    /// <summary>Todo programa com som, em todas as saidas (caixa de som, fone...), menos o editor e os avisos do Windows.</summary>
    static void Sessions(Each each) {
        try {
            IMMDeviceCollection devices;
            int count;
            if (((IMMDeviceEnumerator) new DeviceEnumerator()).EnumAudioEndpoints(0, 1, out devices) != 0 || devices.GetCount(out count) != 0) return;
            for (int d = 0; d < count; d++) {
                IMMDevice device;
                object manager;
                IAudioSessionEnumerator sessions;
                int n;
                Guid iid = typeof(IAudioSessionManager2).GUID;
                if (devices.Item(d, out device) != 0 || device.Activate(ref iid, 23, IntPtr.Zero, out manager) != 0) continue;
                if (((IAudioSessionManager2) manager).GetSessionEnumerator(out sessions) != 0 || sessions.GetCount(out n) != 0) continue;
                for (int i = 0; i < n; i++) {
                    object s;
                    int pid, state;
                    string id, instance;
                    if (sessions.GetSession(i, out s) != 0) continue;
                    IAudioSessionControl2 c = s as IAudioSessionControl2;
                    ISimpleAudioVolume v = s as ISimpleAudioVolume;
                    if (c == null || v == null || c.IsSystemSoundsSession() == 0) continue;
                    c.GetProcessId(out pid);
                    if (pid == 0 || pid == editor || (only != 0 && pid != only)) continue;
                    if (c.GetSessionIdentifier(out id) != 0 || c.GetSessionInstanceIdentifier(out instance) != 0) continue;
                    each(id, instance, pid, c.GetState(out state) == 0 && state == 1, v);
                }
            }
        } catch (Exception) { /* saida de som trocada no meio: a proxima volta ve de novo */ }
    }

    /// <summary>Acha quem comecou a tocar agora e guarda o volume de antes.</summary>
    static void Scan() {
        bool fresh = false;
        Sessions((id, instance, pid, sounding, v) => {
            if (!sounding || voices.ContainsKey(instance)) return;
            float now;
            if (v.GetMasterVolume(out now) != 0) return;
            float before;
            // o mesmo programa abriu o som de novo ja baixo (o Windows lembra): vale o volume que ele tinha antes de nos
            if (!owed.TryGetValue(id, out before)) { before = now; owed[id] = now; fresh = true; }
            voices[instance] = new Voice { Id = id, Volume = v, Original = before, Last = now };
        });
        if (fresh) WriteSafety();
    }

    static void Apply() {
        foreach (Voice v in voices.Values) {
            float now;
            if (v.Hands || v.Volume.GetMasterVolume(out now) != 0) continue;
            if (Math.Abs(now - v.Last) > 0.02f) { v.Hands = true; continue; } // alguem mexeu no volume dele: fica como a pessoa pos
            float want = v.Original * factor;
            if (Math.Abs(want - now) < 0.0005f) continue;
            if (v.Volume.SetMasterVolume(want, IntPtr.Zero) == 0) v.Last = want;
        }
    }

    static void ReadSafety() {
        try {
            if (!File.Exists(safety)) return;
            foreach (string line in File.ReadAllLines(safety, Encoding.UTF8)) {
                int tab = line.IndexOf('\t');
                float v;
                if (tab > 0 && float.TryParse(line.Substring(0, tab), NumberStyles.Float, CultureInfo.InvariantCulture, out v)) owed[line.Substring(tab + 1)] = v;
            }
        } catch (IOException) { }
    }

    /// <summary>Da outra vez ficou algo baixo (ajudante fechado a forca): devolve quem esta aberto; os outros, quando aparecerem.</summary>
    static void PayBack() {
        List<string> paid = new List<string>();
        Sessions((id, instance, pid, sounding, v) => {
            float before;
            if (owed.TryGetValue(id, out before) && v.SetMasterVolume(before, IntPtr.Zero) == 0) paid.Add(id);
        });
        foreach (string id in paid) owed.Remove(id);
        WriteSafety();
    }

    static void WriteSafety() {
        try {
            if (owed.Count == 0) { File.Delete(safety); return; }
            StringBuilder b = new StringBuilder();
            foreach (KeyValuePair<string, float> e in owed) b.Append(e.Value.ToString("R", CultureInfo.InvariantCulture)).Append('\t').Append(e.Key).Append('\n');
            Directory.CreateDirectory(Path.GetDirectoryName(Path.GetFullPath(safety)));
            File.WriteAllText(safety, b.ToString(), new UTF8Encoding(false));
        } catch (Exception) { }
    }

    static void Print() {
        StringBuilder b = new StringBuilder("volumes");
        Sessions((id, instance, pid, sounding, v) => {
            float now;
            if (v.GetMasterVolume(out now) == 0) b.Append(' ').Append(pid).Append('=').Append(now.ToString("0.00", CultureInfo.InvariantCulture));
        });
        Console.Out.WriteLine(b.ToString());
        Console.Out.Flush();
    }
}
