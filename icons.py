"""Resolve desktop app names using the user's icon theme in a short-lived GTK process."""
import base64
import json
import os
import sys
import gi
gi.require_version('Gtk','3.0')
from gi.repository import Gio, Gtk, GdkPixbuf, GLib


def icons(names):
    theme = Gtk.IconTheme.get_default()
    apps = {}
    for entry in Gio.AppInfo.get_all():
        key = (entry.get_id() or '').removesuffix('.desktop').split('.')[-1]
        for alias in (entry.get_name(),key,os.path.basename(entry.get_executable() or '')):
            if alias and entry.get_icon():
                apps.setdefault(alias.casefold(),[]).append(entry.get_icon())
    result = {}
    for name in names:
        if not name or '/' in name:
            continue
        candidates = apps.get(name.casefold(),[]) + [Gio.ThemedIcon.new(name.casefold()),
                                                     Gio.ThemedIcon.new('application-x-executable')]
        for icon in candidates:
            try:
                if isinstance(icon,Gio.FileIcon):
                    pix = GdkPixbuf.Pixbuf.new_from_file_at_scale(icon.get_file().get_path(),64,64,True)
                else:
                    found = theme.lookup_by_gicon(icon,64,Gtk.IconLookupFlags.FORCE_SIZE)
                    if not found:
                        continue
                    pix = found.load_icon()
                result[name] = base64.b64encode(pix.save_to_bufferv('png',[],[])[1]).decode()
                break
            except GLib.Error:
                continue
    return result


if __name__=='__main__':
    print(json.dumps(icons(json.load(sys.stdin))))
