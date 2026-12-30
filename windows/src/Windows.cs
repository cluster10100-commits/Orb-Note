using System;
using System.Drawing;
using System.Runtime.InteropServices;

namespace OrNoteToBe
{
    /// <summary>Appels directs à Windows.</summary>
    static class Windows
    {
        [DllImport("dwmapi.dll")] static extern int DwmSetWindowAttribute(IntPtr h, int attr, ref int v, int taille);
        [DllImport("user32.dll", SetLastError = true)] static extern uint SendInput(uint n, INPUT[] p, int taille);
        [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr h);
        [DllImport("user32.dll", CharSet = CharSet.Unicode)] public static extern int RegisterWindowMessage(string nom);
        [DllImport("user32.dll")] public static extern bool PostMessage(IntPtr h, int msg, IntPtr w, IntPtr l);
        [DllImport("user32.dll")] public static extern bool AllowSetForegroundWindow(int pid);

        [StructLayout(LayoutKind.Sequential)]
        struct KEYBDINPUT { public ushort vk; public ushort scan; public uint flags; public uint time; public IntPtr extra; }
        [StructLayout(LayoutKind.Sequential)]
        struct MOUSEINPUT { public int dx, dy; public uint data, flags, time; public IntPtr extra; }
        [StructLayout(LayoutKind.Explicit)]
        struct UNION { [FieldOffset(0)] public MOUSEINPUT mi; [FieldOffset(0)] public KEYBDINPUT ki; }
        [StructLayout(LayoutKind.Sequential)]
        struct INPUT { public uint type; public UNION u; }

        /// <summary>Barre de titre assortie à l'appli (Windows 11), ou sombre (Windows 10).</summary>
        public static void ColorerTitre(IntPtr h, Color fond, Color texte)
        {
            int sombre = 1, f = ColorTranslator.ToWin32(fond), t = ColorTranslator.ToWin32(texte);
            DwmSetWindowAttribute(h, 20, ref sombre, 4);
            DwmSetWindowAttribute(h, 35, ref f, 4);
            DwmSetWindowAttribute(h, 36, ref t, 4);
        }

        /// <summary>Ouvre la dictée de Windows (touches Windows + H) dans le champ actif.</summary>
        public static bool OuvrirDictee()
        {
            const ushort WIN = 0x5B, H = 0x48;
            var t = new[] { Touche(WIN, false), Touche(H, false), Touche(H, true), Touche(WIN, true) };
            return SendInput((uint)t.Length, t, Marshal.SizeOf(typeof(INPUT))) == t.Length;
        }

        static INPUT Touche(ushort vk, bool lever)
        {
            var i = new INPUT { type = 1 };
            i.u.ki = new KEYBDINPUT { vk = vk, flags = lever ? 2u : 0u };
            return i;
        }
    }
}
