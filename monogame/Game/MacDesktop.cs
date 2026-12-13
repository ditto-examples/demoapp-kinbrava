using System.Runtime.InteropServices;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;

namespace RuneRaid;

// AppKit supplies the same template images and system preferences the Swift player uses.
internal static partial class MacDesktop
{
    const string ObjC = "/usr/lib/libobjc.A.dylib";
    [LibraryImport(ObjC, EntryPoint = "objc_getClass", StringMarshalling = StringMarshalling.Utf8)]
    private static partial nint Class(string name);
    [LibraryImport(ObjC, EntryPoint = "sel_registerName", StringMarshalling = StringMarshalling.Utf8)]
    private static partial nint Sel(string name);
    [LibraryImport(ObjC, EntryPoint = "objc_msgSend")]
    private static partial nint Send(nint receiver, nint selector);
    [LibraryImport(ObjC, EntryPoint = "objc_msgSend")]
    private static partial nint SendOne(nint receiver, nint selector, nint argument);
    [LibraryImport(ObjC, EntryPoint = "objc_msgSend")]
    private static partial nint SendTwo(nint receiver, nint selector, nint first, nint second);
    [LibraryImport(ObjC, EntryPoint = "objc_msgSend", StringMarshalling = StringMarshalling.Utf8)]
    private static partial nint SendString(nint receiver, nint selector, string text);
    [LibraryImport(ObjC, EntryPoint = "objc_msgSend")]
    private static partial byte Bool(nint receiver, nint selector);

    [StructLayout(LayoutKind.Sequential)]
    internal readonly record struct ViewSize(double Width, double Height);
    [LibraryImport(ObjC, EntryPoint = "objc_msgSend")]
    private static partial void SetBool(nint receiver, nint selector, byte value);
    [LibraryImport(ObjC, EntryPoint = "objc_msgSend")]
    private static partial ViewSize ConvertSize(nint receiver, nint selector, ViewSize size);

    // DesktopGL creates an SDL2 OpenGL window in points. Ask AppKit to allocate the
    // underlying drawable at the screen's backing resolution, including after a display move.
    internal static nint EnableRetina()
    {
        nint context = Send(Class("NSOpenGLContext"), Sel("currentContext"));
        nint view = Send(context, Sel("view"));
        if (view != 0)
        {
            SetBool(view, Sel("setWantsBestResolutionOpenGLSurface:"), 1);
            Send(context, Sel("update"));
        }
        return view;
    }

    internal static nint WindowForView(nint view)
    {
        nint window = Send(view, Sel("window"));
        return window != 0 ? window : throw new InvalidOperationException("SDL has no AppKit window for accessibility.");
    }

    private static readonly Lazy<nint> BackingSelector = new(() => Sel("convertSizeToBacking:"));
    internal static ViewSize BackingSize(nint view, int width, int height) =>
        ConvertSize(view, BackingSelector.Value, new(width, height));

    internal static void SetApplicationIcon()
    {
        nint app = Send(Class("NSApplication"), Sel("sharedApplication"));
        string path = Path.Combine(AppContext.BaseDirectory, "KinbravaMesh.icns");
        // Finder, the CLI launcher and dotnet run use the same Retina representations.
        nint filename = SendString(Class("NSString"), Sel("stringWithUTF8String:"), path);
        nint image = SendOne(Send(Class("NSImage"), Sel("alloc")), Sel("initWithContentsOfFile:"), filename);
        if (image == 0) return;
        SendOne(app, Sel("setApplicationIconImage:"), image);
        Send(image, Sel("release"));
    }

    static nint ProcessInfo => Send(Class("NSProcessInfo"), Sel("processInfo"));
    internal static bool ReduceMotion => Bool(Send(Class("NSWorkspace"), Sel("sharedWorkspace")), Sel("accessibilityDisplayShouldReduceMotion")) != 0;
    internal static bool LowPower => Bool(ProcessInfo, Sel("isLowPowerModeEnabled")) != 0;
    internal static int ThermalState => (int)Send(ProcessInfo, Sel("thermalState"));

    internal static Texture2D? Symbol(GraphicsDevice device, string symbol)
    {
        nint name = SendString(Class("NSString"), Sel("stringWithUTF8String:"), symbol);
        nint image = SendTwo(Class("NSImage"), Sel("imageWithSystemSymbolName:accessibilityDescription:"), name, 0);
        if (image == 0) return null;
        nint bitmap = SendOne(Class("NSBitmapImageRep"), Sel("imageRepWithData:"), Send(image, Sel("TIFFRepresentation")));
        nint png = SendTwo(bitmap, Sel("representationUsingType:properties:"), 4, Send(Class("NSDictionary"), Sel("dictionary")));
        if (png == 0) return null;
        byte[] data = new byte[(int)Send(png, Sel("length"))];
        Marshal.Copy(Send(png, Sel("bytes")), data, 0, data.Length);
        using var stream = new MemoryStream(data);
        var texture = Texture2D.FromStream(device, stream);
        var pixels = new Color[texture.Width * texture.Height];
        texture.GetData(pixels);
        for (int i = 0; i < pixels.Length; i++) pixels[i] = Color.White * (pixels[i].A / 255f);
        texture.SetData(pixels);
        return texture;
    }
}
