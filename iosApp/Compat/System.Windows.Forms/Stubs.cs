// Inert stand-ins for the System.Windows.Forms types and members TerrariaServer.exe 1.4.4.9 references
// (Form, Control, Screen, MessageBox, Application and their enums). A dedicated server never reaches
// them; they exist so the methods that mention them can be loaded.
using System;
using System.Drawing;

namespace System.Windows.Forms
{
    public enum DialogResult { None = 0, OK = 1, Cancel = 2, Abort = 3, Retry = 4, Ignore = 5, Yes = 6, No = 7 }
    public enum FormBorderStyle { None = 0, FixedSingle = 1, Fixed3D = 2, FixedDialog = 3, Sizable = 4, FixedToolWindow = 5, SizableToolWindow = 6 }
    public enum FormWindowState { Normal = 0, Minimized = 1, Maximized = 2 }
    public enum MessageBoxButtons { OK = 0, OKCancel = 1, AbortRetryIgnore = 2, YesNoCancel = 3, YesNo = 4, RetryCancel = 5 }
    public enum MessageBoxIcon { None = 0, Hand = 16, Stop = 16, Error = 16, Question = 32, Exclamation = 48, Warning = 48, Asterisk = 64, Information = 64 }

    public class Control
    {
        public int Width { get; set; }
        public int Height { get; set; }
        public Size MinimumSize { get; set; }
        public Rectangle Bounds => new Rectangle(0, 0, Width, Height);
        public static Control FromHandle(IntPtr handle) => null;
        public void BringToFront() { }
        public void SendToBack() { }
    }

    public class Form : Control
    {
        public static Form ActiveForm => null;
        public FormBorderStyle FormBorderStyle { get; set; } = FormBorderStyle.Sizable;
        public FormWindowState WindowState { get; set; }
        public Point Location { get; set; }
        public Size ClientSize => new Size(Width, Height);
    }

    public class Screen
    {
        private static readonly Screen Only = new Screen();
        public static Screen[] AllScreens => new[] { Only };
        public static Screen FromPoint(Point point) => Only;
        public Rectangle Bounds => Rectangle.Empty;
        public Rectangle WorkingArea => Rectangle.Empty;
        public string DeviceName => "PocketHoster";
    }

    public static class MessageBox
    {
        public static DialogResult Show(string text) => Show(text, null);
        public static DialogResult Show(string text, string caption)
        {
            Console.Error.WriteLine("[message box] " + (caption != null ? caption + ": " : "") + text);
            return DialogResult.OK;
        }
        public static DialogResult Show(string text, string caption, MessageBoxButtons buttons) => Show(text, caption);
        public static DialogResult Show(string text, string caption, MessageBoxButtons buttons, MessageBoxIcon icon) => Show(text, caption);
    }

    public static class Application
    {
        public static event EventHandler ApplicationExit { add { } remove { } }
    }
}
