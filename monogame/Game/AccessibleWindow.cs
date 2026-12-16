using System.Collections.Concurrent;
using System.Runtime.InteropServices;
using Microsoft.Xna.Framework;

namespace RuneRaid;

// AccessKit exposes this snapshot to AppKit, Windows UI Automation and Linux AT-SPI.
// Native callbacks may arrive on other threads. Only Update invokes game actions.
internal sealed unsafe partial class AccessibleWindow : IDisposable
{
    internal sealed record Item(ulong Id, string Text, Rectangle Box, int Button, bool Live = false);
    sealed record Frame(string Screen, Item[] Items, ulong Focus);
    internal readonly ConcurrentQueue<(ulong Id, bool Click)> Actions = new();
    Frame frame = new("Kinbrava Mesh", [], 1);
    nint adapter;
    GCHandle handle;
    bool? previousFocus;
    static bool macFocusForwarderInstalled;
    [StructLayout(LayoutKind.Sequential)]
    readonly record struct Rect(double X0, double Y0, double X1, double Y1);
    // Prefix of accesskit_action_request from accesskit-c 0.24.0, on 64-bit desktop targets.
    [StructLayout(LayoutKind.Explicit)]
    struct Request { [FieldOffset(0)] public byte Action; [FieldOffset(24)] public ulong Target; }

    public AccessibleWindow(nint nativeWindow)
    {
        if (!OperatingSystem.IsMacOS() && !OperatingSystem.IsWindows() && !OperatingSystem.IsLinux()) return;
        handle = GCHandle.Alloc(this); var context = GCHandle.ToIntPtr(handle);
        try
        {
            if (OperatingSystem.IsLinux()) adapter = accesskit_unix_adapter_new(&Build, context, &Act, context, &Deactivate, context);
            else if (OperatingSystem.IsMacOS())
            {
                // The pinned SDL2 backend focuses its SDLWindow, while AccessKit owns the content view.
                // AccessKit adds this Objective-C method once for the lifetime of the process.
                if (!macFocusForwarderInstalled)
                {
                    accesskit_macos_add_focus_forwarder_to_window_class("SDLWindow");
                    macFocusForwarderInstalled = true;
                }
                adapter = accesskit_macos_subclassing_adapter_for_window(nativeWindow, &Build, context, &Act, context);
            }
            else adapter = accesskit_windows_subclassing_adapter_new(nativeWindow, &Build, context, &Act, context);
        }
        catch { handle.Free(); throw; }
    }
    public int FindButton(ulong id) => Volatile.Read(ref frame).Items.FirstOrDefault(x => x.Id == id)?.Button ?? -1;
    public void Publish(string screen, Item[] items, int focus, bool active, Rectangle bounds)
    {
        if (adapter == 0) return;
        var previous = Volatile.Read(ref frame);
        var next = new Frame(screen, items, items.FirstOrDefault(x => x.Button == focus && focus >= 0)?.Id ?? 1);
        if (OperatingSystem.IsLinux())
        {
            if (previousFocus != active) { accesskit_unix_adapter_update_window_focus_state(adapter, active); previousFocus = active; }
            var r = new Rect(bounds.Left, bounds.Top, bounds.Right, bounds.Bottom);
            accesskit_unix_adapter_set_root_window_bounds(adapter, r, r);
        }
        else if (OperatingSystem.IsMacOS() && previousFocus != active)
        {
            RaiseMacEvents(accesskit_macos_subclassing_adapter_update_view_focus_state(adapter, active));
            previousFocus = active;
        }
        if (next.Screen == previous.Screen && next.Focus == previous.Focus && next.Items.SequenceEqual(previous.Items)) return;
        Volatile.Write(ref frame, next);
        var context = GCHandle.ToIntPtr(handle);
        if (OperatingSystem.IsLinux()) accesskit_unix_adapter_update_if_active(adapter, &Build, context);
        else if (OperatingSystem.IsMacOS()) RaiseMacEvents(accesskit_macos_subclassing_adapter_update_if_active(adapter, &Build, context));
        else accesskit_windows_subclassing_adapter_update_if_active(adapter, &Build, context);
    }
    [UnmanagedCallersOnly] static void Deactivate(nint context) { }
    [UnmanagedCallersOnly]
    static void Act(nint request, nint context)
    {
        var r = *(Request*)request;
        if (r.Action <= 1 && GCHandle.FromIntPtr(context).Target is AccessibleWindow self) self.Actions.Enqueue((r.Target, r.Action == 0));
        accesskit_action_request_free(request);
    }
    [UnmanagedCallersOnly]
    static nint Build(nint context)
    {
        var self = (AccessibleWindow)GCHandle.FromIntPtr(context).Target!;
        var snapshot = Volatile.Read(ref self.frame);
        var update = accesskit_tree_update_with_focus(snapshot.Focus);
        var root = accesskit_node_new(133); // WINDOW
        accesskit_node_set_label(root, "Kinbrava Mesh · " + snapshot.Screen);
        foreach (var item in snapshot.Items)
        {
            bool button = item.Button >= 0;
            var node = accesskit_node_new(button ? (byte)18 : (byte)3); // BUTTON / LABEL
            if (button)
            {
                accesskit_node_set_label(node, item.Text);
                accesskit_node_add_action(node, 0); accesskit_node_add_action(node, 1);
            }
            else accesskit_node_set_value(node, item.Text);
            if (item.Live) accesskit_node_set_live(node, 1);
            accesskit_node_set_bounds(node, new(item.Box.Left, item.Box.Top, item.Box.Right, item.Box.Bottom));
            accesskit_node_push_child(root, item.Id);
            accesskit_tree_update_push_node(update, item.Id, node);
        }
        accesskit_tree_update_push_node(update, 1, root);
        accesskit_tree_update_set_tree_info(update, accesskit_tree_info_new(1));
        return update;
    }
    public void Dispose()
    {
        if (adapter == 0) return;
        if (OperatingSystem.IsLinux()) accesskit_unix_adapter_free(adapter);
        else if (OperatingSystem.IsMacOS()) accesskit_macos_subclassing_adapter_free(adapter);
        else accesskit_windows_subclassing_adapter_free(adapter);
        adapter = 0; handle.Free();
    }

    static void RaiseMacEvents(nint events)
    {
        if (events != 0) accesskit_macos_queued_events_raise(events);
    }

    [LibraryImport("accesskit", StringMarshalling = StringMarshalling.Utf8)] private static partial void accesskit_macos_add_focus_forwarder_to_window_class(string className);
    [LibraryImport("accesskit")] private static partial nint accesskit_macos_subclassing_adapter_for_window(nint window, delegate* unmanaged<nint, nint> activate, nint ctx, delegate* unmanaged<nint, nint, void> action, nint actCtx);
    [LibraryImport("accesskit")] private static partial nint accesskit_macos_subclassing_adapter_update_if_active(nint adapter, delegate* unmanaged<nint, nint> update, nint ctx);
    [LibraryImport("accesskit")] private static partial nint accesskit_macos_subclassing_adapter_update_view_focus_state(nint adapter, [MarshalAs(UnmanagedType.I1)] bool focus);
    [LibraryImport("accesskit")] private static partial void accesskit_macos_subclassing_adapter_free(nint adapter);
    [LibraryImport("accesskit")] private static partial void accesskit_macos_queued_events_raise(nint events);
    [LibraryImport("accesskit")] private static partial nint accesskit_unix_adapter_new(delegate* unmanaged<nint, nint> activate, nint ctx, delegate* unmanaged<nint, nint, void> action, nint actCtx, delegate* unmanaged<nint, void> deactivate, nint deactCtx);
    [LibraryImport("accesskit")] private static partial nint accesskit_windows_subclassing_adapter_new(nint hwnd, delegate* unmanaged<nint, nint> activate, nint ctx, delegate* unmanaged<nint, nint, void> action, nint actCtx);
    [LibraryImport("accesskit")] private static partial void accesskit_unix_adapter_update_if_active(nint adapter, delegate* unmanaged<nint, nint> update, nint ctx);
    [LibraryImport("accesskit")] private static partial void accesskit_windows_subclassing_adapter_update_if_active(nint adapter, delegate* unmanaged<nint, nint> update, nint ctx);
    [LibraryImport("accesskit")] private static partial void accesskit_unix_adapter_set_root_window_bounds(nint adapter, Rect outer, Rect inner);
    [LibraryImport("accesskit")] private static partial void accesskit_unix_adapter_update_window_focus_state(nint adapter, [MarshalAs(UnmanagedType.I1)] bool focus);
    [LibraryImport("accesskit")] private static partial void accesskit_unix_adapter_free(nint adapter);
    [LibraryImport("accesskit")] private static partial void accesskit_windows_subclassing_adapter_free(nint adapter);
    [LibraryImport("accesskit")] private static partial void accesskit_action_request_free(nint req);
    [LibraryImport("accesskit")] private static partial nint accesskit_tree_info_new(ulong id);
    [LibraryImport("accesskit")] private static partial nint accesskit_tree_update_with_focus(ulong id);
    [LibraryImport("accesskit")] private static partial void accesskit_tree_update_set_tree_info(nint tree, nint info);
    [LibraryImport("accesskit")] private static partial void accesskit_tree_update_push_node(nint tree, ulong id, nint node);
    [LibraryImport("accesskit")] private static partial nint accesskit_node_new(byte role);
    [LibraryImport("accesskit", StringMarshalling = StringMarshalling.Utf8)] private static partial void accesskit_node_set_label(nint node, string label);
    [LibraryImport("accesskit", StringMarshalling = StringMarshalling.Utf8)] private static partial void accesskit_node_set_value(nint node, string text);
    [LibraryImport("accesskit")] private static partial void accesskit_node_set_bounds(nint node, Rect bounds);
    [LibraryImport("accesskit")] private static partial void accesskit_node_push_child(nint node, ulong child);
    [LibraryImport("accesskit")] private static partial void accesskit_node_add_action(nint node, byte action);
    [LibraryImport("accesskit")] private static partial void accesskit_node_set_live(nint node, byte live);
}
